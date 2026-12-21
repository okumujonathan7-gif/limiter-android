package com.limiter.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Watches what is on screen:
 *  - counts time spent in the six social apps (and their websites in a browser),
 *  - sends you home when today's limit for that site is used up,
 *  - blocks adult websites in browsers,
 *  - blocks YouTube Shorts and Instagram/Facebook Reels if those filters are on,
 *  - in strict mode, stops Limiter itself from being switched off in Settings.
 */
class LimiterAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())

    private var currentPkg: String = ""
    private var currentSite: Site? = null
    private var lastTick = SystemClock.elapsedRealtime()
    private var lastContentCheck = 0L
    private val warned = mutableSetOf<String>()

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        handler.postDelayed(imageScan, IMAGE_SCAN_MS)
        handler.postDelayed(updateCheck, 60_000)
        prefs = Prefs(this)
        prefs.pruneOldUsage()
        AdultFilter.load(this)
        handler.post(ticker)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(imageScan)
        handler.removeCallbacks(updateCheck)
        scanExecutor.shutdownNow()
        try { classifier?.close() } catch (_: Exception) {}
        covers.keys.toList().forEach(::hideOverlay)
        dismissPrompt()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        // Our own feed cover is not a real screen change.
        if (pkg == packageName && covers.isNotEmpty() && event.className?.toString() == "android.widget.TextView") return
        if (pkg == packageName && prompt != null) return // our own question window
        if (pkg in IGNORED_PACKAGES || pkg.contains("inputmethod") || pkg.contains("keyboard")) return

        if (pkg != currentPkg && (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {
            // Picture-in-picture players, pop-ups and background apps also send events.
            // Only switch when this app is really the one in front, so its rules never run
            // on another app's screen (that closed apps like Claude by mistake).
            val front = frontPackage()
            if (pkg != packageName && front != pkg) return
            tick() // book the time spent so far on the previous app
            currentPkg = pkg
            currentSite = if (pkg == packageName) null else Sites.byPackage(pkg)
            if (pkg != IG_PACKAGE) { hideCover(); hideOverlay(COVER_IG_POSTS) }
            if (pkg !in SCAN_PACKAGES) { hideOverlay(COVER_ADULT); hideOverlay(COVER_IMAGE); imageCovered = false }
            if (pkg != packageName && pkg != "com.android.systemui") { dismissPrompt(); imageMutedSince = 0L }
            lastContentCheck = 0
        }
        if (pkg != currentPkg) return

        if (imageMutedSince != 0L && SystemClock.elapsedRealtime() - imageMutedSince > 3000 &&
            (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            imageMutedSince = 0L
        }

        // Picture scanner (Android 11-13): the cover is in the screenshot, so once the
        // person scrolls or swipes, lift it and check the new screen.
        if (imageCovered && Build.VERSION.SDK_INT < 34 &&
            (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)) {
            imageCovered = false
            hideOverlay(COVER_IMAGE)
            handler.removeCallbacks(imageScan)
            handler.postDelayed(imageScan, 400)
        }

        val now = SystemClock.elapsedRealtime()
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            now - lastContentCheck < CONTENT_CHECK_MS) return
        lastContentCheck = now

        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return // another app's window is in front
        try {
            inspectScreen(pkg, root)
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
    }

    private fun inspectScreen(pkg: String, root: AccessibilityNodeInfo) {
        // 0. Focus mode: every social app is locked (WhatsApp stays open).
        val focusUntil = prefs.focusActiveUntil()
        if (focusUntil != null && Focus.locksPackage(pkg)) {
            blockFocus(focusUntil)
            return
        }

        // 1. Browsers: work out which website is open.
        Browsers.URL_BAR_IDS[pkg]?.let { ids ->
            val url = readUrl(root, ids)
            if (url != null) {
                if (AdultFilter.isAdultUrl(url)) {
                    block(BlockActivity.REASON_ADULT, null, goBack = true)
                    return
                }
                val lower = url.lowercase()
                if ("snapchat.com/spotlight" in lower) {
                    block(BlockActivity.REASON_SPOTLIGHT, null, goBack = true)
                    return
                }
                val urlFeed = when {
                    "youtube.com/shorts/" in lower -> ShortFeed.YT_SHORTS to "youtube.com/shorts/"
                    "instagram.com/reel" in lower -> ShortFeed.IG_REELS to "/reel"
                    "facebook.com/reel" in lower -> ShortFeed.FB_REELS to "/reel"
                    "tiktok.com/" in lower && "/video/" in lower -> ShortFeed.TIKTOK to "/video/"
                    else -> null
                }
                if (urlFeed != null) {
                    val id = lower.substringAfter(urlFeed.second).substringBefore('?')
                    if (!watchFeedItem(urlFeed.first, setOf("url:$id"))) return
                }
                val host = AdultFilter.hostOf(url)
                if (focusUntil != null && host.contains('.') && Focus.locksHost(host)) {
                    blockFocus(focusUntil, goBack = true)
                    return
                }
                if (host.contains('.')) {
                    val site = Sites.byHost(host)
                    if (site != currentSite) {
                        tick()
                        currentSite = site
                    }
                }
            }
        }

        // 1a. Remember chats, so a reel opened from one can be watched.
        val tiktokStory = pkg in Sites.byKey("tiktok")!!.packages && isTikTokStory(root)
        if ((pkg == IG_PACKAGE || pkg in Sites.byKey("tiktok")!!.packages) && !tiktokStory && isDmChat(root, pkg)) {
            dmSeenAt[pkg] = SystemClock.elapsedRealtime()
            sharedReel = null
        }

        // 1b. Social apps: hide adult posts and ads (text on screen).
        val igStory = pkg == IG_PACKAGE && isIgStory(root)
        inIgStory = igStory
        if (pkg in SCAN_PACKAGES && filterAdultOnScreen(root, gentle = igStory)) return

        // 2a. YouTube app after its daily time is used up: the app stays open for browsing,
        //     livestreams and videos of 20 minutes or more. Shorts and shorter videos step back.
        if (pkg == YT_PACKAGE && youtubeTimeUsedUp()) {
            youtubeAfterLimit(root)
            return
        }

        // 2. YouTube app: per-video limits (Shorts, under 7 min, 7-20 min; 20 min+ and live are free).
        if (pkg == YT_PACKAGE) {
            if (!checkYouTube(root)) return
        } else {
            ytFreeVideo = false
        }

        // 3. Time limit for the site that is open.
        if (inInstagramEssentials(pkg)) {
            if (igStory) { hideCover(); hideOverlay(COVER_IG_POSTS); return } // stories stay open
            limitInstagramToEssentials(root)
            return
        }
        val tt = Sites.byKey("tiktok")!!
        if (pkg in TIKTOK_PACKAGES && prefs.limitMinutes(tt) > 0 && prefs.isOverLimit(tt)) {
            tiktokAfterLimit(root, tiktokStory)
            return
        }
        currentSite?.let { site ->
            if (prefs.isOverLimit(site) && !(site.key == "youtube" && ytFreeVideo)) {
                block(BlockActivity.REASON_TIME, site, goBack = false)
                return
            }
        }

        // 3a. Instagram home feed: a set number of posts per hour.
        if (pkg == IG_PACKAGE) {
            if (igStory) { hideOverlay(COVER_IG_POSTS); return } // stories: nothing is counted or closed
            if (!checkInstagramHome(root)) return
        }

        // 3b. Snapchat Spotlight is blocked completely (chats, stories, camera stay open).
        if ((pkg == SNAP_PACKAGE && isSnapSpotlight(root))) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBlockAt > 1500 && safeToAct()) {
                lastBlockAt = now
                performGlobalAction(GLOBAL_ACTION_BACK)
                toast("👻 Spotlight is blocked. Chats, stories and the camera still work.")
            }
            return
        }

        // 4. Short-video feeds inside the apps: Reels and TikToks per hour.
        val feed: Pair<ShortFeed, AccessibilityNodeInfo>? = when (pkg) {
            IG_PACKAGE -> firstVisible(root, IG_REELS_IDS)?.let { ShortFeed.IG_REELS to it }
            "com.facebook.katana", "com.facebook.lite" ->
                (firstVisible(root, FB_REELS_IDS) ?: videoPager(root, label = "reels"))
                    ?.let { ShortFeed.FB_REELS to it }
            // TikTok stories are free: only videos count towards the hourly TikToks.
            in Sites.byKey("tiktok")!!.packages ->
                if (tiktokStory) null else videoPager(root, label = null)?.let { ShortFeed.TIKTOK to it }
            else -> null
        }
        if (tiktokStory) {
            // Leave the last video remembered, so going back to it isn't counted again.
        } else if (feed == null) {
            ShortFeed.values().filter { it != ShortFeed.YT_SHORTS }.forEach { lastFeedTexts.remove(it) }
            sharedReel = null
        } else {
            val texts = collectTexts(feed.second, 250)
            if (feed.first in SHAREABLE && isSharedReel(feed.first, texts)) {
                lastFeedTexts[feed.first] = texts // the sent reel: free, not counted
            } else {
                val last = lastFeedTexts[feed.first]
                if (texts.isNotEmpty() && (last == null || YouTubeRules.similarity(last, texts) < 0.5)) {
                    if (!watchFeedItem(feed.first, texts)) return
                }
            }
        }

        // 5. Uninstall guard: switching Limiter off or uninstalling it takes a 60 second
        //    pause and a typed sentence (or the PIN in strict mode). Not impossible, just slower.
        if (pkg in SETTINGS_PACKAGES && !prefs.uninstallUnlocked() && isLimiterSettingsScreen(root)) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastBlockAt > 1500) {
                lastBlockAt = now
                performGlobalAction(GLOBAL_ACTION_BACK)
                performGlobalAction(GLOBAL_ACTION_HOME)
                startActivity(Intent(this, UninstallGuardActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            }
        }
    }

    /** Adds the time since the last tick to the site that is on screen. */
    private fun tick() {
        prefs.focusActiveUntil()?.let { until ->
            if (Focus.locksPackage(currentPkg)) { lastTick = SystemClock.elapsedRealtime(); blockFocus(until); return }
        }
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastTick
        lastTick = now
        val site = currentSite ?: return
        // Only count time while that app is really in front.
        val front = frontPackage()
        if (front != null && front != currentPkg) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        // Livestreams and videos of 20 minutes or more have no limit and don't use up YouTube time.
        if (site.key == "youtube" && ytFreeVideo) return
        // Ignore big gaps (e.g. the service was asleep), count at most two ticks.
        prefs.addUsage(site, elapsed.coerceAtMost(TICK_MS * 2))

        val remaining = prefs.remainingMillis(site)
        if (remaining <= 0) {
            if (inInstagramEssentials(currentPkg)) return
            if (currentPkg == YT_PACKAGE) return // the app stays open; youtubeAfterLimit handles it
            if (currentPkg in TIKTOK_PACKAGES && prefs.limitMinutes(site) > 0) return // messages stay open; tiktokAfterLimit handles it
            if (site.key == "youtube" && ytFreeVideo) return // handled on screen, app stays open
            block(BlockActivity.REASON_TIME, site, goBack = false)
        } else if (remaining <= 5 * 60_000L && warned.add(site.key + java.time.LocalDate.now())) {
            toast("${site.name}: 5 minutes left today")
        }
    }

    private var lastBlockAt = 0L

    private fun frontPackage(): String? = try {
        rootInActiveWindow?.packageName?.toString()
    } catch (_: Exception) { null }

    /**
     * Last check before Limiter sends the person Home or Back: the app it means must
     * really be the one in front. If anything else is (Claude, Substack, the launcher…),
     * nothing happens.
     */
    private fun safeToAct(): Boolean {
        val front = frontPackage() ?: return false
        if (front != currentPkg) { currentPkg = front; currentSite = Sites.byPackage(front); return false }
        return true
    }

    private fun blockFocus(until: Long, goBack: Boolean = false) {
        if (!safeToAct() || !Focus.locksPackage(currentPkg)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt < 1500) return
        lastBlockAt = now
        hideCover()
        performGlobalAction(if (goBack) GLOBAL_ACTION_BACK else GLOBAL_ACTION_HOME)
        startActivity(Intent(this, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(BlockActivity.EXTRA_REASON, BlockActivity.REASON_FOCUS)
            .putExtra(BlockActivity.EXTRA_UNTIL, until))
        currentSite = null
    }

    private fun block(reason: String, site: Site?, goBack: Boolean) {
        if (!safeToAct()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt < 1500) return // avoid launching the block screen twice
        lastBlockAt = now
        if (goBack) performGlobalAction(GLOBAL_ACTION_BACK) else performGlobalAction(GLOBAL_ACTION_HOME)
        val i = Intent(this, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(BlockActivity.EXTRA_REASON, reason)
            .putExtra(BlockActivity.EXTRA_SITE, site?.key)
        startActivity(i)
        if (reason == BlockActivity.REASON_TIME) {
            prefs.markLimitHitToday()
            tick()
            currentSite = null
        }
    }

    // ---- YouTube: limits per kind of video ------------------------------------

    /** True while a livestream or a video of 20 minutes or more is on screen. */
    private var ytFreeVideo = false
    /** What the current Short/Reel/TikTok showed, to notice when the next one starts. */
    private val lastFeedTexts = mutableMapOf<ShortFeed, Set<String>>()

    private fun youtubeTimeUsedUp(): Boolean {
        val yt = Sites.byKey("youtube") ?: return false
        return prefs.limitMinutes(yt) > 0 && prefs.isOverLimit(yt)
    }

    /**
     * After YouTube's time is used up: Home, Search, channels and subscriptions still
     * open, and livestreams and videos of 20 minutes or more play as normal (and don't
     * use time). Shorts and videos under 20 minutes step back out with a note.
     */
    private fun youtubeAfterLimit(root: AccessibilityNodeInfo) {
        val shorts = YT_SHORTS_IDS.any { id -> root.findAccessibilityNodeInfosByViewId(id).any { it.isVisibleToUser } }
        val video = if (shorts) null else readYouTubeVideo(root)
        ytFreeVideo = video?.second == YouTubeRules.Kind.LONG_OR_LIVE
        val notAllowed = shorts || (video != null && !ytFreeVideo)
        if (!notAllowed) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt > 1500 && safeToAct()) {
            lastBlockAt = now
            performGlobalAction(GLOBAL_ACTION_BACK)
            val yt = Sites.byKey("youtube")!!
            val until = java.time.Instant.ofEpochMilli(maxOf(prefs.lockedUntil(yt), System.currentTimeMillis()))
                .atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
            toast("⏳ YouTube time is used up until $until. " +
                (if (shorts) "Shorts are off" else "Videos under 20 minutes are off") +
                ". Livestreams and videos of 20 minutes or more still play.")
        }
    }

    /** Returns false if it blocked something (so nothing else should run this time). */
    private fun checkYouTube(root: AccessibilityNodeInfo): Boolean {
        val reel = YT_SHORTS_IDS.firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }
        }
        if (reel != null) {
            ytFreeVideo = false
            val texts = collectTexts(reel, 250)
            val last = lastFeedTexts[ShortFeed.YT_SHORTS]
            if (texts.isNotEmpty() && (last == null || YouTubeRules.similarity(last, texts) < 0.5)) {
                return watchFeedItem(ShortFeed.YT_SHORTS, texts)
            }
            return true
        }
        lastFeedTexts.remove(ShortFeed.YT_SHORTS)

        val video = readYouTubeVideo(root)
        if (video == null) { ytFreeVideo = false; return true }
        val (id, kind) = video
        ytFreeVideo = kind == YouTubeRules.Kind.LONG_OR_LIVE
        if (kind == YouTubeRules.Kind.LONG_OR_LIVE || prefs.ytSeenToday(id)) return true

        val now = System.currentTimeMillis()
        when (kind) {
            YouTubeRules.Kind.UNDER_7 -> {
                val times = prefs.ytTimes("under7")
                if (YouTubeRules.countInLastHour(times, now) >= prefs.ytUnder7PerHour) {
                    blockYouTube("You've watched ${prefs.ytUnder7PerHour} videos under 7 minutes this hour." +
                        nextFreeText(times, now) + "\n\nLivestreams and videos of 20 minutes or more have no limit.")
                    return false
                }
                prefs.ytAddTime("under7", now)
            }
            YouTubeRules.Kind.FROM_7_TO_20 -> {
                if (prefs.yt7to30Today() >= prefs.yt7to30PerDay) {
                    blockYouTube("You've watched ${prefs.yt7to30PerDay} videos of 7 to 20 minutes today. " +
                        "More tomorrow.\n\nLivestreams and videos of 20 minutes or more have no limit.")
                    return false
                }
                prefs.yt7to30Add()
            }
            else -> {}
        }
        prefs.ytMarkSeen(id)
        return true
    }

    /**
     * Counts one Short / Reel / TikTok. Returns false (and steps out of the feed) if
     * this hour's allowance is used up.
     */
    private fun watchFeedItem(feed: ShortFeed, texts: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        val times = prefs.ytTimes(feed.key)
        val limit = prefs.perHour(feed)
        if (YouTubeRules.countInLastHour(times, now) >= limit) {
            lastFeedTexts.remove(feed)
            val msg = if (limit == 0) "${feed.site.name} ${feed.itemName} are turned off."
                else "You've watched $limit ${feed.itemName} this hour." + nextFreeText(times, now)
            if (feed.fullBlock) blockQuota(msg, feed.siteKey)
            else {
                val t = SystemClock.elapsedRealtime()
                if (t - lastBlockAt > 1500 && safeToAct()) {
                    lastBlockAt = t
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    toast("⏳ $msg The rest of ${feed.site.name} still works.")
                }
            }
            return false
        }
        prefs.ytAddTime(feed.key, now)
        lastFeedTexts[feed] = texts
        val left = limit - YouTubeRules.countInLastHour(times, now) - 1
        if (left <= 1) toast(if (left == 1) "1 ${feed.itemName.removeSuffix("s")} left this hour"
            else "That was your last ${feed.itemName.removeSuffix("s")} this hour")
        return true
    }

    /** Spotlight tab open: its tab is selected, or a full-screen video feed headed "Spotlight". */
    private fun isSnapSpotlight(root: AccessibilityNodeInfo): Boolean {
        val screen = Rect().also(root::getBoundsInScreen)
        fun onScreenCentre(n: AccessibilityNodeInfo): Boolean {
            val r = Rect().also(n::getBoundsInScreen)
            return r.contains(screen.centerX(), screen.centerY())
        }
        if (SNAP_SPOTLIGHT_IDS.any { id ->
                root.findAccessibilityNodeInfosByViewId(id).any {
                    it.isVisibleToUser && (if (id.endsWith("_page")) onScreenCentre(it) else it.isSelected)
                }
            }) return true
        // The "Spotlight" tab in the bottom bar, selected. Other text that merely mentions
        // Spotlight doesn't count.
        val tabSelected = root.findAccessibilityNodeInfosByText("Spotlight").any { n ->
            val label = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            val r = Rect().also(n::getBoundsInScreen)
            n.isVisibleToUser && label.equals("Spotlight", true) &&
                r.top > screen.top + screen.height() * 3 / 4 &&
                (n.isSelected || n.parent?.isSelected == true)
        }
        return tabSelected || videoPager(root, label = "spotlight") != null
    }

    // ---- Instagram home feed: posts per hour ------------------------------------------

    /** Posts already counted (author + header line), with when they were first seen. */
    private val igSeenPosts = LinkedHashMap<String, Long>()

    /**
     * Counts each new post that scrolls into view on the Instagram home feed. Ads
     * ("Sponsored") and suggested-account cards don't count. When this hour's posts are
     * used up, new posts are covered; stories, DMs and posting stay usable.
     * Returns false when it covered the feed.
     */
    private fun checkInstagramHome(root: AccessibilityNodeInfo): Boolean {
        val homeTab = root.findAccessibilityNodeInfosByViewId(IG_FEED_TAB).firstOrNull()
        val onHome = homeTab?.isSelected == true ||
            (homeTab == null && visibleBounds(root, IG_STORY_TRAY_IDS).isNotEmpty())
        if (!onHome || firstVisible(root, IG_REELS_IDS) != null) { hideOverlay(COVER_IG_POSTS); return true }

        val now = System.currentTimeMillis()
        igSeenPosts.entries.removeIf { now - it.value > YouTubeRules.HOUR_MS }
        val limit = prefs.igPostsPerHour
        var blocked = false
        for (h in root.findAccessibilityNodeInfosByViewId(IG_POST_AUTHOR)) {
            if (!h.isVisibleToUser) continue
            val author = h.text?.toString()?.trim().orEmpty()
            if (author.isEmpty()) continue
            val header = h.parent?.parent ?: h.parent
            val headerTexts = header?.let { collectAllTexts(it, 40) } ?: emptyList()
            if (headerTexts.any { it.equals("Sponsored", true) || it.startsWith("Sponsored", true) ||
                    it.equals("Ad", true) }) continue // ads don't count
            val key = author + "|" + headerTexts.filter { it != author }.take(2).joinToString("|")
            if (key in igSeenPosts) continue
            if (YouTubeRules.countInLastHour(prefs.ytTimes("ig_posts"), now) >= limit) { blocked = true; break }
            prefs.ytAddTime("ig_posts", now)
            igSeenPosts[key] = now
        }
        if (!blocked) { hideOverlay(COVER_IG_POSTS); return true }

        val screen = Rect().also(root::getBoundsInScreen)
        val tabBarTop = visibleBounds(root, IG_TAB_BAR_IDS).minOfOrNull { it.top } ?: screen.bottom
        val top = maxOf(visibleBounds(root, IG_STORY_TRAY_IDS).maxOfOrNull { it.bottom } ?: 0,
            visibleBounds(root, IG_ACTION_BAR_IDS).filter { it.top < screen.top + screen.height() / 3 }
                .maxOfOrNull { it.bottom } ?: screen.top)
        if (tabBarTop - top < 50) return true
        val times = prefs.ytTimes("ig_posts")
        showOverlay(COVER_IG_POSTS, Rect(screen.left, top, screen.right, tabBarTop),
            "📸\n\nYou've seen $limit posts this hour.${nextFreeText(times, now).replace("watch", "see")}\n\n" +
                "Stories, messages and posting still work.", touchable = true)
        if (warned.add("igposts" + (now / YouTubeRules.HOUR_MS))) toast("📸 $limit posts this hour, feed paused")
        return false
    }

    private fun collectAllTexts(node: AccessibilityNodeInfo, max: Int): List<String> {
        val out = mutableListOf<String>()
        walk(node, max) { n -> n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add) }
        return out
    }

    // ---- Instagram stories ----------------------------------------------------------

    /** True while an Instagram story is on screen (kept up to date by inspectScreen). */
    @Volatile private var inIgStory = false

    /**
     * Instagram's story viewer. Instagram calls stories "reels" inside the app, so this
     * looks for the story viewer's own views, and as a fallback the "Send message" reply
     * box shown under a story with no tab bar and no Reels player on screen.
     */
    private fun isIgStory(root: AccessibilityNodeInfo): Boolean {
        if (firstVisible(root, IG_STORY_VIEWER_IDS) != null) return true
        if (firstVisible(root, IG_REELS_IDS) != null) return false
        if (visibleBounds(root, IG_TAB_BAR_IDS).isNotEmpty()) return false
        var reply = false
        walk(root, 600) { n ->
            if (reply || !n.isVisibleToUser) return@walk
            for (cs in listOf(n.hintText, n.text)) {
                val t = cs?.toString()?.trim() ?: continue
                if (t.equals("Send message", true) || t.startsWith("Reply to ", true) ||
                    t.startsWith("Send message", true)) reply = true
            }
        }
        return reply
    }

    /**
     * TikTok's story viewer. Stories have a "story" label at the top (or say "story" in
     * their descriptions) and a reply box under them; videos have neither (their box,
     * when there is one, says "Add comment").
     */
    private fun isTikTokStory(root: AccessibilityNodeInfo): Boolean {
        val screen = Rect().also(root::getBoundsInScreen)
        var story = false
        walk(root, 900) { n ->
            if (story || !n.isVisibleToUser) return@walk
            val words = listOfNotNull(n.text, n.contentDescription, n.hintText, n.viewIdResourceName)
                .joinToString(" ") { it.toString().lowercase() }
            if (words.isBlank() || "comment" in words) return@walk
            if (n.isEditable && ("reply" in words || "message" in words)) {
                val r = Rect().also(n::getBoundsInScreen)
                if (r.top > screen.top + screen.height() / 2) story = true
            }
            val id = n.viewIdResourceName?.lowercase() ?: ""
            if ("story_" in id || "_story" in id) story = true
            // A "story" label near the top. Captions (at the bottom) saying "story" don't count.
            val label = listOfNotNull(n.text, n.contentDescription).joinToString(" ").lowercase()
            if (TIKTOK_STORY_WORD.containsMatchIn(label)) {
                val r = Rect().also(n::getBoundsInScreen)
                if (r.bottom < screen.top + screen.height() / 4) story = true
            }
        }
        return story
    }

    // ---- Reels someone sent you ------------------------------------------------------

    /** When a chat (Instagram DMs, TikTok messages) was last on screen, per app. */
    private val dmSeenAt = mutableMapOf<String, Long>()
    /** The reel opened from a chat: its feed, its on-screen text, and when it opened. */
    private var sharedReel: Triple<ShortFeed, Set<String>, Long>? = null

    /** A chat screen: Instagram's DM composer, or a message box ("Message…", "Send a message…"). */
    private fun isDmChat(root: AccessibilityNodeInfo, pkg: String): Boolean {
        if (pkg == IG_PACKAGE && firstVisible(root, IG_DM_IDS) != null) return true
        var found = false
        walk(root, 700) { n ->
            if (found || !n.isVisibleToUser || !n.isEditable) return@walk
            val hint = (n.hintText ?: n.text ?: n.contentDescription)?.toString()?.lowercase() ?: ""
            if ("message" in hint) found = true
        }
        return found
    }

    /**
     * A reel opened straight from a chat may always be watched, even when the hourly
     * Reels allowance or the time limit is used up, and it isn't counted. Swiping on to
     * another reel ends that, and the normal limits apply again.
     */
    private fun isSharedReel(feed: ShortFeed, texts: Set<String>): Boolean {
        val now = SystemClock.elapsedRealtime()
        val shared = sharedReel
        if (shared != null && shared.first == feed) {
            // The first few seconds the reel is still loading its captions: keep up with it.
            if (now - shared.third < 3000) { sharedReel = Triple(feed, shared.second + texts, shared.third); return true }
            if (texts.isEmpty() || YouTubeRules.similarity(shared.second, texts) >= 0.4 ||
                shared.second.containsAll(texts)) return true
            sharedReel = null
            toast("Only the reel you were sent is free. This one counts as normal.")
            return false
        }
        if (now - (dmSeenAt[currentPkg] ?: 0L) < 8000) {
            dmSeenAt.remove(currentPkg)
            sharedReel = Triple(feed, texts, now)
            toast("📩 Watching the reel you were sent")
            return true
        }
        return false
    }

    private fun firstVisible(root: AccessibilityNodeInfo, ids: List<String>): AccessibilityNodeInfo? =
        ids.firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }
        }

    /**
     * Finds a full-screen swipe-through video feed by how it looks to accessibility:
     * Like and Share buttons on screen plus a list that fills the screen. Used for
     * TikTok (whose screen names are scrambled) and as a fallback for Facebook Reels.
     */
    private fun videoPager(root: AccessibilityNodeInfo, label: String?): AccessibilityNodeInfo? {
        val screen = Rect().also(root::getBoundsInScreen)
        var like = false
        var share = false
        var labelSeen = label == null
        var pager: AccessibilityNodeInfo? = null
        walk(root, 900) { n ->
            if (!n.isVisibleToUser) return@walk
            val d = (n.contentDescription ?: n.text)?.toString()?.lowercase()?.trim() ?: ""
            if (d.startsWith("like") || d.contains(" like")) like = true
            if (d.startsWith("share")) share = true
            if (!labelSeen && d == label) {
                val r = Rect().also(n::getBoundsInScreen)
                if (r.top < screen.top + screen.height() / 4) labelSeen = true
            }
            if (pager == null && n.isScrollable) {
                val r = Rect().also(n::getBoundsInScreen)
                if (r.height() >= screen.height() * 0.7 && r.width() >= screen.width() * 0.9) pager = n
            }
        }
        if (!(like && share && labelSeen)) return null
        return pager ?: if (label == null) root else null
    }

    private fun nextFreeText(times: List<Long>, now: Long): String {
        val at = YouTubeRules.nextFreeAt(times, now) ?: return ""
        val t = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        return " You can watch another at " +
            t.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a")) + "."
    }

    private fun blockYouTube(message: String) = blockQuota(message, "youtube")

    private fun blockQuota(message: String, siteKey: String) {
        if (!safeToAct()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt < 1500) return
        lastBlockAt = now
        // Step out of just that video and stay in the app; the rest of it still works.
        if (currentPkg in TIKTOK_PACKAGES) tiktokToInbox() else performGlobalAction(GLOBAL_ACTION_BACK)
        val rest = if (siteKey == "youtube") "Livestreams and videos of 20 minutes or more still play."
            else "The rest of the app still works."
        toast("⏳ " + message.substringBefore("\n\n") + " " + rest)
    }

    /**
     * Leaves a TikTok video without leaving TikTok: taps the Inbox tab (messages still
     * work). Back would close the app from the For You feed, so it is only a fallback.
     */
    private fun tiktokToInbox() {
        val root = rootInActiveWindow ?: return
        val screen = Rect().also(root::getBoundsInScreen)
        val tab = (root.findAccessibilityNodeInfosByText("Inbox") + root.findAccessibilityNodeInfosByText("Messages"))
            .firstOrNull { n ->
                val r = Rect().also(n::getBoundsInScreen)
                n.isVisibleToUser && r.top > screen.top + screen.height() * 4 / 5
            }
        var target = tab
        var depth = 0
        while (target != null && !target.isClickable && depth < 5) { target = target.parent; depth++ }
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /**
     * TikTok after its daily time is used up: messages, chats and your profile stay
     * open, and a video someone sent you can be watched. Every other video, story or
     * live moves you to the Inbox.
     */
    private fun tiktokAfterLimit(root: AccessibilityNodeInfo, story: Boolean) {
        val video = if (story) root else videoPager(root, label = null)
        if (video == null) { sharedReel = null; return }
        if (!story && isSharedReel(ShortFeed.TIKTOK, collectTexts(video, 250))) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt < 1500 || !safeToAct()) return
        lastBlockAt = now
        tiktokToInbox()
        val tt = Sites.byKey("tiktok")!!
        val until = java.time.Instant.ofEpochMilli(maxOf(prefs.lockedUntil(tt), System.currentTimeMillis()))
            .atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
        toast("⏳ TikTok time is used up until $until. Messages and videos sent to you still work.")
    }

    /**
     * Finds the open video in the full-size player: an id (title + length) and its kind.
     * Returns null when no video is open, or when its length can't be read yet.
     */
    private fun readYouTubeVideo(root: AccessibilityNodeInfo): Pair<String, YouTubeRules.Kind>? {
        val player = YT_PLAYER_IDS.firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }
        } ?: return null
        val pb = Rect().also(player::getBoundsInScreen)
        val screen = Rect().also(root::getBoundsInScreen)
        if (pb.width() < screen.width() / 2) return null // mini player, not a video page
        // A video page has its player at the top. Previews that play by themselves while
        // scrolling Home, Search or Subscriptions are not a watched video: the bottom tab
        // bar is still showing there.
        if (pb.top > screen.top + screen.height() / 3) return null
        if (YT_TAB_BAR_IDS.any { id -> root.findAccessibilityNodeInfosByViewId(id).any { it.isVisibleToUser } }) return null

        var live = false
        var duration: Int? = null
        // Labelled controls first.
        for (id in YT_TOTAL_TIME_IDS) {
            for (n in root.findAccessibilityNodeInfosByViewId(id)) {
                val t = (n.text ?: n.contentDescription)?.toString() ?: continue
                if (t.contains("live", ignoreCase = true)) live = true
                duration = duration ?: YouTubeRules.parseDurationSeconds(t)
            }
        }
        // Then anything in the player that reads like a time or a LIVE badge.
        if (duration == null || !live) {
            walk(player, 300) { n ->
                for (cs in listOf(n.text, n.contentDescription)) {
                    val t = cs?.toString() ?: continue
                    if (t.equals("LIVE", true) || t.startsWith("Live ", true) ||
                        n.viewIdResourceName?.contains("live") == true) live = true
                    if (duration == null && (" of " in t || '/' in t || t.contains(':')))
                        duration = YouTubeRules.parseDurationSeconds(t)
                }
            }
        }
        val kind = YouTubeRules.classify(duration, live) ?: return null
        val title = YT_TITLE_IDS.firstNotNullOfOrNull { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstNotNullOfOrNull { it.text?.toString()?.takeIf(String::isNotBlank) }
        } ?: ""
        return "$title|${duration ?: "live"}" to kind
    }

    private fun walk(node: AccessibilityNodeInfo, max: Int, visit: (AccessibilityNodeInfo) -> Unit) {
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(node) }
        var seen = 0
        while (queue.isNotEmpty() && seen < max) {
            val n = queue.removeFirst()
            seen++
            visit(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo, max: Int): Set<String> {
        val out = mutableSetOf<String>()
        walk(node, max) { n ->
            listOf(n.text, n.contentDescription).forEach { cs ->
                val t = cs?.toString()?.trim()
                // Skip counters and timers that change while the same Short plays.
                if (!t.isNullOrEmpty() && t.length > 3 && !t.any { it.isDigit() }) out.add(t)
            }
        }
        return out
    }

    // ---- Instagram after the limit: messages, stories and posting only -------

    /**
     * True when the Instagram app is open, today's limit is used up, and the person chose
     * to keep messages, stories and posting after the limit (a limit of 0 blocks the whole app).
     */
    private fun inInstagramEssentials(pkg: String): Boolean {
        if (pkg != IG_PACKAGE || !prefs.igEssentialsAfterLimit) return false
        val ig = Sites.byKey("instagram") ?: return false
        return prefs.limitMinutes(ig) > 0 && prefs.isOverLimit(ig)
    }

    /**
     * Reels: closed. Feed posts, posts opened anywhere, and Explore/Search: covered.
     * Messages, the stories tray and story viewer, the camera and the "new post"
     * screens have none of those views, so they keep working.
     */
    private fun limitInstagramToEssentials(root: AccessibilityNodeInfo) {
        if (warned.add("ig-essentials" + java.time.LocalDate.now())) {
            toast("Instagram limit reached. Messages, stories and posting still work.")
        }
        val reel = firstVisible(root, IG_REELS_IDS)
        if (reel == null) sharedReel = null
        if (reel != null && isSharedReel(ShortFeed.IG_REELS, collectTexts(reel, 250))) {
            hideCover() // a reel someone sent: watch it
            return
        }
        if (reel != null) {
            hideCover()
            // Just step back out of Reels and stay in Instagram (messages etc. still work).
            val now = SystemClock.elapsedRealtime()
            if (now - lastBlockAt > 1500 && safeToAct()) {
                lastBlockAt = now
                performGlobalAction(GLOBAL_ACTION_BACK)
                toast("Reels are off for today. Messages, stories and posting still work.")
            }
            return
        }

        val screen = Rect().also { root.getBoundsInScreen(it) }
        val tabBarTop = visibleBounds(root, IG_TAB_BAR_IDS).minOfOrNull { it.top } ?: screen.bottom
        val actionBarBottom = visibleBounds(root, IG_ACTION_BAR_IDS)
            .filter { it.top < screen.top + screen.height() / 3 }.maxOfOrNull { it.bottom }
        val trayBottom = visibleBounds(root, IG_STORY_TRAY_IDS).maxOfOrNull { it.bottom }
        val posts = visibleBounds(root, IG_POST_IDS)
        val searchOpen = root.findAccessibilityNodeInfosByViewId(IG_SEARCH_TAB)
            .any { it.isSelected } || visibleBounds(root, IG_EXPLORE_IDS).isNotEmpty()

        if (posts.isEmpty() && !searchOpen) { hideCover(); return }

        // Leave the top bar (messages button, + to post) and the stories tray uncovered.
        val top = maxOf(
            trayBottom ?: 0,
            actionBarBottom ?: 0,
            if (trayBottom == null && actionBarBottom == null) posts.minOfOrNull { it.top } ?: screen.top else 0,
        )
        val bottom = tabBarTop
        if (bottom - top < 50) { hideCover(); return }
        showCover(Rect(screen.left, top, screen.right, bottom),
            "Instagram limit reached for today.\n\nPosts, Explore and Reels are hidden.\n" +
                "Messages, stories and posting still work.")
    }

    private fun visibleBounds(root: AccessibilityNodeInfo, ids: List<String>): List<Rect> =
        ids.flatMap { root.findAccessibilityNodeInfosByViewId(it) }
            .filter { it.isVisibleToUser }
            .map { Rect().also(it::getBoundsInScreen) }
            .filter { !it.isEmpty }

    /** On-screen panels we put over parts of an app, by purpose. */
    private val covers = mutableMapOf<String, TextView>()
    private val cover: TextView? get() = covers[COVER_IG]

    private fun showCover(area: Rect, message: String) = showOverlay(COVER_IG, area, message, touchable = true)
    private fun hideCover() = hideOverlay(COVER_IG)

    /**
     * Puts a solid panel over [area]. A touchable panel swallows taps and swipes; a
     * non-touchable one lets swipes through, so the person can scroll past what's hidden.
     */
    private fun showOverlay(key: String, area: Rect, message: String, touchable: Boolean) {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            area.width(), area.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.OPAQUE,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = area.left
            y = area.top
        }
        val v = covers[key]
        if (v == null) {
            val tv = TextView(this).apply {
                text = message
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = gradient(Palette.BG_TOP, Palette.BG_BOTTOM, 0f)
                setPadding(48, 48, 48, 48)
                if (touchable) {
                    isClickable = true
                    setOnTouchListener { _, _ -> true }
                }
            }
            try { wm.addView(tv, lp); covers[key] = tv } catch (_: Exception) {}
        } else {
            v.text = message
            try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
        }
    }

    private fun hideOverlay(key: String) {
        val v = covers.remove(key) ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) {}
    }

    private val updateCheck = object : Runnable {
        override fun run() {
            val before = Updater.ready(this@LimiterAccessibilityService)
            Updater.checkAsync(this@LimiterAccessibilityService) { u ->
                if (u != null && before?.versionCode != u.versionCode) {
                    toast("✨ A Limiter update is ready. Open Limiter to install it.")
                }
            }
            handler.postDelayed(this, 3 * 3_600_000L)
        }
    }

    // ---- Picture scanner: adult images and video frames in social apps ------------

    private var classifier: NsfwClassifier? = null
    private val scanExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var scanning = false
    private var imageCovered = false
    private var lastImageSkipAt = 0L
    private var clearHits = 0

    private val imageScan = object : Runnable {
        override fun run() {
            try { scanScreenForImages() } catch (_: Throwable) {}
            handler.postDelayed(this, IMAGE_SCAN_MS)
        }
    }

    private fun scanScreenForImages() {
        if (Build.VERSION.SDK_INT < 30 || !prefs.imageScanner || scanning) return
        val pkg = currentPkg
        if (pkg !in SCAN_PACKAGES) return
        if (!(getSystemService(POWER_SERVICE) as PowerManager).isInteractive) return
        if (imageCovered && Build.VERSION.SDK_INT < 34) return // waiting for a scroll
        if (prompt != null) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return // a pop-up or another app is in front
        // Snapchat opens on the camera, which the picture model misreads (a person on
        // camera isn't adult content). Snapchat keeps the text check and the Spotlight block.
        if (pkg == SNAP_PACKAGE) return
        // Instagram stories are full-screen photos of people, which the picture model
        // misreads too often. Stories are left to the text check and the DNS filter.
        if (pkg == IG_PACKAGE && (inIgStory || isIgStory(root))) return
        val windowId = root.windowId
        val area = Rect().also(root::getBoundsInScreen)
        scanning = true
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                scanExecutor.execute { classifyShot(pkg, result, area) }
            }
            override fun onFailure(errorCode: Int) { scanning = false }
        }
        try {
            if (Build.VERSION.SDK_INT >= 34 && windowId >= 0) {
                // Just the app's own window, so our cover isn't in the picture.
                takeScreenshotOfWindow(windowId, scanExecutor, callback)
            } else {
                takeScreenshot(android.view.Display.DEFAULT_DISPLAY, scanExecutor, callback)
            }
        } catch (e: Throwable) { scanning = false }
    }

    private fun classifyShot(pkg: String, shot: ScreenshotResult, appArea: Rect) {
        try {
            val hw = Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)
            shot.hardwareBuffer.close()
            val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
            hw?.recycle()
            if (bmp == null) return
            val model = classifier ?: NsfwClassifier(this).also { classifier = it }
            val hit = model.findAdult(bmp)
            val windowShot = Build.VERSION.SDK_INT >= 34
            val sx = bmp.width
            bmp.recycle()
            handler.post {
                if (currentPkg != pkg) return@post
                when (hit) {
                    NsfwClassifier.Verdict.NONE -> {
                        clearHits = 0
                        if (windowShot) { hideOverlay(COVER_IMAGE); imageCovered = false }
                    }
                    NsfwClassifier.Verdict.CLEAR -> {
                        // One frame isn't enough to close an app: it has to be seen on two
                        // scans in a row. A single hit just asks.
                        clearHits++
                        if (inIgStory) {}
                        else if (clearHits >= 2) closeAppForAdult("the picture scanner")
                        else if (imageMutedSince == 0L) askAboutContent("image")
                    }
                    NsfwClassifier.Verdict.UNSURE -> {
                        clearHits = 0
                        if (imageMutedSince == 0L) askAboutContent("image")
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            scanning = false
        }
    }

    // ---- Adult posts and ads inside social apps --------------------------------

    private var lastSkipAt = 0L

    /**
     * Reads the text on screen (captions, ads, advertiser names, hashtags, NSFW and
     * "sensitive content" labels). If it looks adult, skips ahead in the feed and hides
     * that part of the screen until it has scrolled away.
     * Returns true if something adult is on screen.
     */
    private fun filterAdultOnScreen(root: AccessibilityNodeInfo, gentle: Boolean = false): Boolean {
        if (prompt != null) return true
        val texts = mutableListOf<String>()
        val hits = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 1500) { n ->
            if (!n.isVisibleToUser || n.isEditable) return@walk // not what the person is typing
            for (cs in listOf(n.text, n.contentDescription)) {
                val t = cs?.toString() ?: continue
                if (t.isBlank()) continue
                texts += t
                if (ScreenTextFilter.nodeHasTerm(t)) hits += n
            }
        }
        // Each caption/title is judged on its own, so mild words in different videos or
        // posts don't add up to "adult".
        val result = ScreenTextFilter.scoreScreen(texts)
        if (!result.isAdult || hits.isEmpty()) {
            hideOverlay(COVER_ADULT)
            return false
        }
        // In Instagram stories only clearly adult text counts, and even then we ask first.
        if (gentle && !result.isClear) { hideOverlay(COVER_ADULT); return false }
        if (result.isClear && !gentle) { closeAppForAdult("the words \"" + result.terms.take(3).joinToString("\", \"") + "\""); return true }

        // Not sure: ask, unless the person already said this exact text is fine.
        val key = "text:" + hits.mapNotNull { (it.text ?: it.contentDescription)?.toString() }
            .sorted().joinToString("|").hashCode()
        if (key in allowedContent) return false
        askAboutContent(key)
        return true
    }

    // ---- "Was this adult content?" -------------------------------------------------

    /** Things the person said were fine (text) for this session. */
    private val allowedContent = LinkedHashSet<String>()
    /** After "No" for a picture, don't ask again until the screen changes. */
    private var imageMutedSince = 0L
    private var prompt: View? = null

    private fun askAboutContent(key: String) {
        if (prompt != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val pkg = currentPkg
        val app = Sites.byPackage(pkg)?.name ?: "this app"
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            background = gradient(Palette.BG_TOP, Palette.BG_BOTTOM, 0f,
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM)
            isClickable = true
        }
        box.addView(label("🤔", 56f).apply { gravity = Gravity.CENTER })
        box.addView(label("Was this adult content?", 24f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(6))
        })
        box.addView(label("Limiter wasn't sure, so it paused $app. Your answer decides.",
            15f, Palette.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(22)) })
        fun full(v: View) = v.apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        box.addView(full(pillButton("Yes, close $app", Palette.PINK, Palette.SUN) {
            dismissPrompt()
            closeAppForAdult()
        }))
        box.addView(full(pillButton("No, keep watching", Palette.MINT, Palette.SKY) {
            dismissPrompt()
            if (key.startsWith("text:")) {
                allowedContent.add(key)
                if (allowedContent.size > 300) allowedContent.remove(allowedContent.first())
            } else {
                imageMutedSince = SystemClock.elapsedRealtime()
            }
        }))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE)
        try { wm.addView(box, lp); prompt = box; box.popIn(0) } catch (_: Exception) {}
    }

    private fun dismissPrompt() {
        val v = prompt ?: return
        prompt = null
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) {}
    }

    /** Adult post, ad or picture found: close the app and say why. */
    private fun closeAppForAdult(why: String = "") {
        if (!safeToAct() || currentPkg !in SCAN_PACKAGES) { dismissPrompt(); return }
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockAt < 1500) return
        lastBlockAt = now
        hideOverlay(COVER_ADULT)
        hideOverlay(COVER_IMAGE)
        dismissPrompt()
        imageCovered = false
        val site = Sites.byPackage(currentPkg)
        performGlobalAction(GLOBAL_ACTION_HOME)
        startActivity(Intent(this, BlockActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(BlockActivity.EXTRA_REASON, BlockActivity.REASON_ADULT_IN_APP)
            .putExtra(BlockActivity.EXTRA_MESSAGE, if (why.isEmpty()) null else "Found by $why.")
            .putExtra(BlockActivity.EXTRA_SITE, site?.key))
        tick()
        currentSite = null
    }

    private fun scrollableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 40) {
            if (n.isScrollable) return n
            n = n.parent
            depth++
        }
        return null
    }

    private fun readUrl(root: AccessibilityNodeInfo, ids: List<String>): String? {
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            val text = nodes.firstOrNull()?.text?.toString()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    private fun hasAnyId(root: AccessibilityNodeInfo, ids: List<String>): Boolean =
        ids.any { id ->
            root.findAccessibilityNodeInfosByViewId(id).any { it.isVisibleToUser }
        }

    private fun isLimiterSettingsScreen(root: AccessibilityNodeInfo): Boolean {
        val label = getString(R.string.app_name)
        val hits = root.findAccessibilityNodeInfosByText(label)
        // Only react to screens that are about Limiter itself (its app info page,
        // its accessibility switch, or the VPN page), not to long lists that mention it.
        if (hits.isEmpty()) return false
        val danger = listOf("Uninstall", "Force stop", "Use Limiter", "Disconnect", "Forget VPN",
            "Turn off", "Stop Limiter", "Deactivate", "uninstall this app", "Clear storage", "Clear data",
            "Disable")
        return danger.any { root.findAccessibilityNodeInfosByText(it).isNotEmpty() }
    }

    private fun toast(msg: String) =
        handler.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    companion object {
        private const val TICK_MS = 5_000L
        private const val CONTENT_CHECK_MS = 700L

        private val IGNORED_PACKAGES = setOf(
            "com.android.systemui", "android", "com.google.android.inputmethod.latin",
            "com.samsung.android.honeyboard",
        )
        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings", "com.samsung.android.settings",
            "com.google.android.packageinstaller", "com.android.packageinstaller",
            "com.samsung.accessibility", "com.google.android.permissioncontroller",
            "com.samsung.android.packageinstaller", "com.miui.securitycenter", "com.android.vending",
            "com.coloros.safecenter", "com.oplus.securitypermission", "com.huawei.systemmanager",
        )

        // View ids seen in the apps. Apps change these in updates, so they are best-effort.
        private const val COVER_IG = "ig"
        private const val COVER_ADULT = "adult"
        private const val COVER_IMAGE = "image"
        private const val IMAGE_SCAN_MS = 2_000L

        /** Apps whose screen text is checked for adult posts and ads. */
        private val SCAN_PACKAGES: Set<String> = Sites.ALL.flatMap { it.packages }.toSet() + setOf(
            "com.snapchat.android", "com.pinterest", "org.telegram.messenger", "com.tumblr",
            "com.facebook.orca", "com.instagram.barcelona", "com.zhiliaoapp.musically.go",
        )

        private const val SNAP_PACKAGE = "com.snapchat.android"
        private val SNAP_SPOTLIGHT_IDS = listOf(
            "com.snapchat.android:id/ngs_spotlight_icon_container",
            "com.snapchat.android:id/ngs_spotlight_icon",
            "com.snapchat.android:id/spotlight_page",
            "com.snapchat.android:id/spotlight_container",
        )

        private const val YT_PACKAGE = "com.google.android.youtube"
        private val YT_PLAYER_IDS = listOf(
            "com.google.android.youtube:id/watch_player",
            "com.google.android.youtube:id/player_view",
            "com.google.android.youtube:id/player_fragment_container",
        )
        private val YT_TOTAL_TIME_IDS = listOf(
            "com.google.android.youtube:id/time_bar_total_time",
            "com.google.android.youtube:id/time_bar",
            "com.google.android.youtube:id/youtube_controls_seekbar",
            "com.google.android.youtube:id/live_label",
            "com.google.android.youtube:id/time_bar_live_label",
        )
        private val YT_TAB_BAR_IDS = listOf(
            "com.google.android.youtube:id/pivot_bar",
            "com.google.android.youtube:id/bottom_bar_container",
        )
        private val YT_TITLE_IDS = listOf(
            "com.google.android.youtube:id/player_video_title_view",
            "com.google.android.youtube:id/title",
            "com.google.android.youtube:id/video_title",
        )
        private val YT_SHORTS_IDS = listOf(
            "com.google.android.youtube:id/reel_recycler",
            "com.google.android.youtube:id/reel_player_page_container",
            "com.google.android.youtube:id/reel_watch_player",
        )
        private const val IG_PACKAGE = "com.instagram.android"
        private const val IG_FEED_TAB = "com.instagram.android:id/feed_tab"
        private const val IG_POST_AUTHOR = "com.instagram.android:id/row_feed_photo_profile_name"
        private const val COVER_IG_POSTS = "ig_posts"
        private val TIKTOK_STORY_WORD = Regex("\\bstor(y|ies)\\b")
        private val TIKTOK_PACKAGES get() = Sites.byKey("tiktok")!!.packages
        private val SHAREABLE = setOf(ShortFeed.IG_REELS, ShortFeed.TIKTOK)
        private val IG_DM_IDS = listOf(
            "com.instagram.android:id/row_thread_composer_edittext",
            "com.instagram.android:id/direct_thread_composer",
            "com.instagram.android:id/thread_composer_edittext",
        )
        private const val IG_SEARCH_TAB = "com.instagram.android:id/search_tab"
        /** Views that make up a post (in the home feed, on a profile, from Explore or a link). */
        private val IG_POST_IDS = listOf(
            "com.instagram.android:id/row_feed_photo_profile_name",
            "com.instagram.android:id/row_feed_profile_header",
            "com.instagram.android:id/row_feed_photo_imageview",
            "com.instagram.android:id/row_feed_button_like",
            "com.instagram.android:id/row_feed_media_feedback_content",
            "com.instagram.android:id/row_feed_comment_textview_layout",
            "com.instagram.android:id/carousel_media_group",
            "com.instagram.android:id/zoomable_view_container",
            "com.instagram.android:id/media_group",
        )
        private val IG_EXPLORE_IDS = listOf(
            "com.instagram.android:id/explore_action_bar",
            "com.instagram.android:id/explore_grid",
        )
        private val IG_STORY_TRAY_IDS = listOf(
            "com.instagram.android:id/reels_tray_container",
            "com.instagram.android:id/stories_tray",
            "com.instagram.android:id/reels_tray",
        )
        private val IG_ACTION_BAR_IDS = listOf(
            "com.instagram.android:id/action_bar_container",
            "com.instagram.android:id/action_bar",
            "com.instagram.android:id/action_bar_search_edit_text",
        )
        private val IG_TAB_BAR_IDS = listOf(
            "com.instagram.android:id/tab_bar",
            "com.instagram.android:id/bottom_tab_bar",
        )
        private val IG_STORY_VIEWER_IDS = listOf(
            "com.instagram.android:id/reel_viewer_root",
            "com.instagram.android:id/reel_viewer_media_container",
            "com.instagram.android:id/reel_viewer_texture_view",
            "com.instagram.android:id/reel_viewer_image_view",
            "com.instagram.android:id/reel_viewer_progress_bar",
            "com.instagram.android:id/reel_viewer_header",
            "com.instagram.android:id/reel_viewer_title",
            "com.instagram.android:id/story_viewer_root",
        )
        private val IG_REELS_IDS = listOf(
            "com.instagram.android:id/clips_viewer_view_pager",
            "com.instagram.android:id/clips_viewer_container",
        )
        private val FB_REELS_IDS = listOf(
            "com.facebook.katana:id/reels_viewer_container",
            "com.facebook.katana:id/fb_shorts_viewer",
        )
    }
}
