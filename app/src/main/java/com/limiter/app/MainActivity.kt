package com.limiter.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.LocalTime

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var content: LinearLayout
    private var animateNext = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.statusBarColor = Palette.BG_TOP
        window.navigationBarColor = Palette.BG_BOTTOM
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(36))
        }
        val scroll = ScrollView(this).apply {
            background = gradient(Palette.BG_TOP, Palette.BG_BOTTOM, 0f,
                GradientDrawable.Orientation.TOP_BOTTOM)
            addView(content)
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        Updater.checkAsync(this) { u -> if (u != null) runOnUiThread { if (!isFinishing) render() } }
        animateNext = true
        render()
    }

    private fun render() {
        val anim = animateNext
        animateNext = false
        content.removeAllViews()
        val blocks = listOfNotNull(updateCard(), heroCard(anim), focusCard(anim), protectionCard(),
            label("Your apps", 22f, Palette.TEXT, bold = true).apply { setPadding(dp(4), dp(24), 0, 0) },
            label("Tap the top of an app's card to change its daily time. Lowering is always free; raising needs the PIN.",
                13f, Palette.MUTED).apply { setPadding(dp(4), dp(2), 0, 0) }) +
            Sites.ALL.map { appArea(it, anim) } + Sites.UNLIMITED.map { freeArea(it) } +
            listOf(releaseCard(), generalCard(), pinCard(), versionFooter(), tipFooter())
        blocks.forEachIndexed { i, v ->
            content.addView(v)
            if (anim) v.popIn(i)
        }
    }

    // ---- Hero: greeting, today's total, streak -------------------------------

    private fun heroCard(anim: Boolean): View {
        val hour = LocalTime.now().hour
        val greet = when (hour) {
            in 5..11 -> "Good morning ☀️"
            in 12..16 -> "Good afternoon 🌤️"
            in 17..21 -> "Good evening 🌆"
            else -> "Night owl mode 🌙"
        }
        val totalMin = Sites.ALL.sumOf { prefs.usedMillis(it) } / 60_000
        val limited = Sites.ALL.filter { prefs.hasLimit(it) && prefs.limitMinutes(it) > 0 }
        val budget = limited.sumOf { prefs.limitMinutes(it) }
        val usedOfBudget = limited.sumOf { prefs.usedMillis(it) } / 60_000f
        val streak = prefs.focusStreak()

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = gradient(Palette.VIOLET, Palette.PINK, dp(28).toFloat())
            setPadding(dp(20), dp(20), dp(16), dp(20))
            elevation = dp(6).toFloat()
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(label(greet, 15f, Color.parseColor("#FFE9F2")))
        left.addView(label("Limiter", 34f, Color.WHITE, bold = true))
        left.addView(label(
            if (totalMin == 0L) "No scrolling yet today. Love that." else "$totalMin min on social today",
            15f, Color.WHITE))
        left.addView(chip(if (streak > 0) "🔥 $streak-day focus streak" else "🌱 Start your streak today",
            Color.parseColor("#33FFFFFF")).apply {
            (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(10)
        })
        hero.addView(left)

        val ring = RingView(this).apply {
            startColor = Palette.SUN; endColor = Palette.MINT
            centerText = if (budget == 0) "∞" else "${((usedOfBudget / budget) * 100).toInt()}%"
            subText = if (budget == 0) "no limits" else "of limits"
            layoutParams = LinearLayout.LayoutParams(dp(112), dp(112))
            setProgress(if (budget == 0) 0f else usedOfBudget / budget, anim)
        }
        hero.addView(ring)
        return hero
    }

    // ---- Release mode (Brave only) ------------------------------------------------

    private fun releaseCard(): View {
        val r = Release(this)
        val now = System.currentTimeMillis()
        val c = card().apply {
            background = gradient(Color.parseColor("#3B1D5C"), Color.parseColor("#5C1D3F"), dp(24).toFloat())
        }
        c.addView(title("🕊️  Release mode"))
        c.addView(label("Once every 5 days you can choose a 24-hour window where Brave isn't filtered. " +
            "Only Brave: every other app and browser stays protected.", 13f, Color.parseColor("#F1D9FF")))

        // Pass stats: the point is to let it go by.
        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(6))
        }
        for ((n, l) in listOf(r.currentStreak() to "in a row", r.totalPasses() to "passed", r.bestStreak() to "best")) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(label("$n", 26f, Palette.MINT, bold = true).apply { gravity = Gravity.CENTER })
            col.addView(label(l, 12f, Color.parseColor("#F1D9FF")).apply { gravity = Gravity.CENTER })
            stats.addView(col)
        }
        c.addView(stats)
        c.addView(label("💪 Every 5 days it's available and you let it pass, it counts.", 12f, Palette.MUTED))

        when {
            r.isActive() -> {
                c.addView(label("Release is on until ${clock(r.activeUntil)} ${dayOf(r.activeUntil)}", 16f, Palette.SUN, bold = true)
                    .apply { setPadding(0, dp(12), 0, dp(6)) })
                c.addView(pillButton("End release now", Palette.MINT, Palette.SKY) {
                    r.endNow()
                    reloadVpn()
                    Toast.makeText(this, "Release ended. Brave is filtered again. 🛡️", Toast.LENGTH_LONG).show()
                    render()
                })
            }
            r.isAvailable() -> {
                c.addView(label("Available now. Letting it pass keeps your streak going.", 15f, Palette.SUN, bold = true)
                    .apply { setPadding(0, dp(12), 0, dp(6)) })
                c.addView(smallButton("Start 24-hour release for Brave") {
                    dialog().setTitle("Start release mode?")
                        .setMessage("For 24 hours, Brave won't be filtered. Everything else stays protected. " +
                            "After that, release locks for 5 days, and your pass streak (${r.currentStreak()}) goes back to 0.")
                        .setPositiveButton("Start") { _, _ ->
                            r.start(); reloadVpn()
                            Toast.makeText(this, "Release on for 24 hours (Brave only)", Toast.LENGTH_LONG).show()
                            render()
                        }
                        .setNegativeButton("Let it pass 💪", null).show()
                })
            }
            else -> {
                val left = r.availableFrom - now
                val d = left / (24 * 3_600_000L)
                val h = (left / 3_600_000L) % 24
                c.addView(label("🔒 Locked. Next release in ${if (d > 0) "${d}d " else ""}${h}h (${dayOf(r.availableFrom)} ${clock(r.availableFrom)})",
                    15f, Color.WHITE, bold = true).apply { setPadding(0, dp(12), 0, 0) })
            }
        }
        return c
    }

    private fun reloadVpn() {
        if (DnsVpnService.isRunning) startService(Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_RELOAD))
    }

    private fun dayOf(ms: Long): String {
        val d = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val today = java.time.LocalDate.now()
        return when (d) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
        }
    }

    // ---- Updates ---------------------------------------------------------------

    private fun updateCard(): View? {
        val u = Updater.ready(this) ?: return null
        val c = card().apply {
            background = gradient(Palette.SUN, Palette.PINK, dp(24).toFloat())
        }
        c.addView(label("✨ Update ready: ${u.name}", 18f, Color.WHITE, bold = true))
        if (u.notes.isNotBlank()) c.addView(label(u.notes.take(400), 13f, Color.WHITE).apply { setPadding(0, dp(4), 0, dp(8)) })
        c.addView(pillButton("Install update", Palette.BG_TOP, Palette.VIOLET) { installUpdate(u) })
        return c
    }

    private fun installUpdate(u: Updater.Update) {
        if (!packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow Limiter to install updates, then tap Install again", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:$packageName")))
            return
        }
        try {
            Updater.install(this, u)
            Toast.makeText(this, "Installing… tap Update when Android asks", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't start the update: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun versionFooter(): View = label("Limiter ${BuildConfig.VERSION_NAME} · tap here to check for updates",
        12f, Palette.MUTED).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(20), 0, 0)
        setOnClickListener {
            Toast.makeText(this@MainActivity, "Checking for updates…", Toast.LENGTH_SHORT).show()
            Updater.onFound = { name ->
                runOnUiThread { Toast.makeText(this@MainActivity, "Found $name, downloading…", Toast.LENGTH_LONG).show() }
            }
            Updater.checkAsync(this@MainActivity, force = true) { u ->
                Updater.onFound = null
                runOnUiThread {
                    val err = Updater.lastError
                    when {
                        u != null -> { Toast.makeText(this@MainActivity, "✨ ${u.name} is ready to install", Toast.LENGTH_SHORT).show(); render() }
                        err != null -> Toast.makeText(this@MainActivity, "Couldn't check for updates ($err). Check your internet and try again.", Toast.LENGTH_LONG).show()
                        else -> Toast.makeText(this@MainActivity, "You're on the latest version ✅", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    // ---- Focus mode ------------------------------------------------------------

    private fun focusCard(anim: Boolean): View {
        val c = card().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#0E5E6F"), Color.parseColor("#1B2A6B"))).apply {
                cornerRadius = dp(24).toFloat()
            }
        }
        val now = System.currentTimeMillis()
        val until = prefs.focusActiveUntil()
        c.addView(title("🎯  Focus mode"))
        if (until != null) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(label("Focusing until ${clock(until)}", 18f, Palette.MINT, bold = true))
            texts.addView(label("All social apps are locked. WhatsApp still works. 💬", 13f, Color.WHITE))
            row.addView(texts)
            val leftMin = ((until - now) / 60_000).toInt() + 1
            row.addView(RingView(this).apply {
                startColor = Palette.MINT; endColor = Palette.SKY
                centerText = if (leftMin >= 60) "${leftMin / 60}h${leftMin % 60}" else "${leftMin}m"
                subText = "left"
                layoutParams = LinearLayout.LayoutParams(dp(76), dp(76))
                setProgress(1f, anim)
            })
            c.addView(row)
            c.addView(smallButton("End focus early (PIN)") {
                withPin { prefs.endFocusNow(); render() }
            })
        } else {
            c.addView(label("Lock every social app while you work. WhatsApp stays open. At least ${Focus.MIN_MINUTES} minutes, as many times a day as you like.",
                13f, Color.parseColor("#D6F5FF")).apply { setPadding(0, 0, 0, dp(10)) })
            c.addView(label("Start now", 14f, Palette.SUN, bold = true))
            val quick = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(6))
            }
            for (m in listOf(25, 45, 60, 90)) {
                quick.addView(pillButton(if (m < 60) "${m}m" else "${m / 60}h${if (m % 60 > 0) " ${m % 60}" else ""}",
                    Palette.MINT, Palette.SKY) { startFocusNow(m) }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                    setPadding(dp(6), dp(10), dp(6), dp(10))
                })
            }
            c.addView(quick)
            c.addView(smallButton("Custom length…") {
                askNumber("🎯 Focus for how long?", "Minutes (at least ${Focus.MIN_MINUTES}).", 50, Focus.MIN_MINUTES) {
                    startFocusNow(it)
                }
            })
        }

        // Scheduled sessions
        val sessions = prefs.focusSessions().sortedBy { if (it.daily) it.start * 60_000 else it.start }
        c.addView(label("Scheduled", 14f, Palette.SUN, bold = true).apply { setPadding(0, dp(12), 0, dp(2)) })
        if (sessions.isEmpty()) c.addView(label("Nothing yet. Pick the times you want to focus.", 13f, Color.parseColor("#D6F5FF")))
        for (fs in sessions) c.addView(sessionRow(fs))
        c.addView(pillButton("＋  Schedule focus time", Palette.VIOLET, Palette.PINK) { scheduleFocus() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        })
        return c
    }

    private fun sessionRow(fs: FocusSession): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = roundRect(Color.parseColor("#33FFFFFF"), dp(14).toFloat())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        val (range, whenText) = if (fs.daily) {
            "${minClock(fs.start.toInt())} – ${minClock(fs.end.toInt())}" to "Every day 🔁"
        } else {
            val d = java.time.Instant.ofEpochMilli(fs.start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            "${clock(fs.start)} – ${clock(fs.end)}" to
                (if (d == java.time.LocalDate.now()) "Today" else d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(range, 16f, Color.WHITE, bold = true))
        texts.addView(label(whenText, 12f, Color.parseColor("#D6F5FF")))
        row.addView(texts)
        row.addView(label("✕", 18f, Color.WHITE).apply {
            setPadding(dp(12), dp(4), dp(8), dp(4))
            setOnClickListener {
                dialog().setTitle("Remove this focus time?").setMessage("This needs the PIN if one is set.")
                    .setPositiveButton("Remove") { _, _ -> withPin { prefs.removeFocus(fs.id); render() } }
                    .setNegativeButton("Keep it 💪", null).show()
            }
        })
        return row
    }

    private fun smallButton(t: String, onClick: () -> Unit) = label(t, 14f, Color.WHITE, bold = true).apply {
        setPadding(0, dp(10), 0, dp(4))
        setOnClickListener { onClick() }
    }

    private fun startFocusNow(minutes: Int) {
        val m = minutes.coerceAtLeast(Focus.MIN_MINUTES)
        val now = System.currentTimeMillis()
        prefs.addFocus(FocusSession(now, daily = false, start = now, end = now + m * 60_000L))
        Toast.makeText(this, "🎯 Focus on for $m minutes. Go crush it!", Toast.LENGTH_LONG).show()
        animateNext = true
        render()
    }

    private fun scheduleFocus() {
        val nowT = LocalTime.now()
        android.app.TimePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, h1, m1 ->
            val startMin = h1 * 60 + m1
            val endDefault = (startMin + 60) % (24 * 60)
            android.app.TimePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, h2, m2 ->
                val endMin = h2 * 60 + m2
                val len = Focus.lengthMinutes(startMin, endMin)
                if (len < Focus.MIN_MINUTES) {
                    Toast.makeText(this, "Focus time must be at least ${Focus.MIN_MINUTES} minutes", Toast.LENGTH_LONG).show()
                    return@TimePickerDialog
                }
                dialog().setTitle("🎯 ${minClock(startMin)} – ${minClock(endMin)}")
                    .setMessage("Repeat this every day?")
                    .setPositiveButton("Every day") { _, _ ->
                        prefs.addFocus(FocusSession(System.currentTimeMillis(), true, startMin.toLong(), endMin.toLong()))
                        render()
                    }
                    .setNeutralButton("Just once") { _, _ ->
                        val zone = java.time.ZoneId.systemDefault()
                        var day = java.time.LocalDate.now()
                        fun at(d: java.time.LocalDate, min: Int) =
                            d.atStartOfDay(zone).toInstant().toEpochMilli() + min * 60_000L
                        var st = at(day, startMin)
                        var en = st + len * 60_000L
                        if (en <= System.currentTimeMillis()) { day = day.plusDays(1); st = at(day, startMin); en = st + len * 60_000L }
                        prefs.addFocus(FocusSession(System.currentTimeMillis(), false, st, en))
                        render()
                    }
                    .setNegativeButton("Cancel", null).show()
            }, endDefault / 60, endDefault % 60, false).apply { setTitle("Focus ends at…") }.show()
        }, nowT.hour, nowT.minute, false).apply { setTitle("Focus starts at…") }.show()
    }

    private fun minClock(min: Int): String =
        LocalTime.of((min / 60) % 24, min % 60).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))

    // ---- Protection status ---------------------------------------------------

    private fun protectionCard(): View {
        val c = card()
        c.addView(title("🛡️  Protection"))
        val a11y = isAccessibilityOn()
        c.addView(statusLine("Time limits & app filters", a11y,
            if (a11y) null else "Turn on" to {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this, "Tap Limiter, then switch it on", Toast.LENGTH_LONG).show()
            }))
        val vpn = DnsVpnService.isRunning
        c.addView(statusLine("Adult content blocker", vpn,
            if (vpn) "Turn off" to {
                withPin {
                    startService(Intent(this, DnsVpnService::class.java).setAction(DnsVpnService.ACTION_STOP))
                    content.postDelayed({ render() }, 300)
                }
            } else "Turn on" to { startVpn() }))
        val dpm = getSystemService(DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        val admin = ComponentName(this, LimiterAdminReceiver::class.java)
        val adminOn = dpm.isAdminActive(admin)
        c.addView(statusLine("Uninstall protection", adminOn,
            if (adminOn) null else "Turn on" to {
                startActivity(Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                    .putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Adds one extra step before Limiter can be uninstalled. It can't see or change anything else."))
            }))
        if (a11y && vpn) c.addView(label("All shields up. You're in control. 💪", 14f, Palette.MINT).apply {
            setPadding(0, dp(8), 0, 0)
        })
        return c
    }

    private fun statusLine(name: String, on: Boolean, action: Pair<String, () -> Unit>?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        val dot = View(this).apply {
            background = roundRect(if (on) Palette.MINT else Palette.PINK, dp(6).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { rightMargin = dp(12) }
        }
        row.addView(dot)
        if (on) dot.animate().scaleX(1.3f).scaleY(1.3f).setDuration(700).withEndAction {
            dot.animate().scaleX(1f).scaleY(1f).setDuration(700).start()
        }.start()
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(name, 16f, Palette.TEXT, bold = true))
        texts.addView(label(if (on) "On" else "Off", 13f, if (on) Palette.MINT else Palette.PINK))
        row.addView(texts)
        if (action != null) {
            val (start, end) = if (on) Palette.TRACK to Palette.CARD_STROKE else Palette.PINK to Palette.VIOLET
            row.addView(pillButton(action.first, start, end, action.second))
        }
        return row
    }

    // ---- Apps and their limits -----------------------------------------------

    /** One card per app: its time limit at the top, then that app's own rules. */
    private fun appArea(site: Site, anim: Boolean): View {
        val (start, end, _) = Palette.brand(site.key)
        val c = card().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(blend(start, Palette.CARD, 0.78f), Palette.CARD)).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), blend(start, Palette.CARD, 0.5f))
            }
        }
        c.addView(appRow(site, anim))
        val now = System.currentTimeMillis()
        fun feedRow(f: ShortFeed, emoji: String) = quotaRow("$emoji ${f.itemName}", "per hour",
            YouTubeRules.countInLastHour(prefs.ytTimes(f.key), now), prefs.perHour(f), start, end) { v ->
            prefs.setPerHour(f, v)
        }
        when (site.key) {
            "instagram" -> {
                c.addView(quotaRow("🏠 Home feed posts", "per hour",
                    YouTubeRules.countInLastHour(prefs.ytTimes("ig_posts"), now), prefs.igPostsPerHour,
                    start, end) { v -> prefs.igPostsPerHour = v })
                c.addView(feedRow(ShortFeed.IG_REELS, "🎞️"))
                c.addView(note("📩 A reel someone sends you can always be watched, just that one."))
                c.addView(toggle("💬 After the time limit", "Keep DMs, stories & posting. Hide feed, posts, Explore, Reels.",
                    prefs.igEssentialsAfterLimit) { prefs.igEssentialsAfterLimit = it })
            }
            "youtube" -> {
                c.addView(feedRow(ShortFeed.YT_SHORTS, "⚡"))
                c.addView(quotaRow("🍿 Videos under 7 min", "per hour",
                    YouTubeRules.countInLastHour(prefs.ytTimes("under7"), now), prefs.ytUnder7PerHour,
                    start, end) { v -> prefs.ytUnder7PerHour = v })
                c.addView(quotaRow("📺 Videos 7–30 min", "per day",
                    prefs.yt7to30Today(), prefs.yt7to30PerDay, start, end) { v -> prefs.yt7to30PerDay = v })
                c.addView(chip("🎉 Livestreams & videos over 30 min: unlimited", Color.parseColor("#2E5CFFC6")).apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(12)
                })
                c.addView(toggle("🧒 Restricted Mode", "Hides mature videos.",
                    prefs.youtubeRestricted) { prefs.youtubeRestricted = it })
            }
            "tiktok" -> {
                c.addView(feedRow(ShortFeed.TIKTOK, "🎵"))
                c.addView(note("📩 A video someone sends you can always be watched, just that one."))
            }
            "facebook" -> c.addView(feedRow(ShortFeed.FB_REELS, "🎞️"))
            "x" -> c.addView(note("🙈 Posts marked as sensitive are hidden and skipped."))
            "reddit" -> c.addView(note("🙈 NSFW posts are hidden and skipped."))
        }
        c.addView(shieldLine())
        return c
    }

    /** The adult content blocker covers every app; each card shows it. */
    private fun shieldLine(): View {
        val on = DnsVpnService.isRunning && isAccessibilityOn()
        return label(if (on) "🛡️ Adult content blocker on: adult posts, ads and links are hidden"
            else "🛡️ Adult content blocker is off. Turn it on under Protection.",
            12f, if (on) Palette.MINT else Palette.PINK).apply { setPadding(0, dp(12), 0, 0) }
    }

    private fun note(t: String) = label(t, 13f, Palette.MUTED).apply { setPadding(0, dp(10), 0, 0) }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)),
            ch(Color.blue(a), Color.blue(b)))
    }

    private fun appRow(site: Site, anim: Boolean): View {
        val (start, end, emoji) = Palette.brand(site.key)
        val used = prefs.usedMillis(site) / 60_000
        val limit = prefs.limitMinutes(site)
        val over = prefs.isOverLimit(site)
        val unlockAt = prefs.lockedUntil(site).takeIf { it > System.currentTimeMillis() }?.let(::clock)
        val status = when {
            limit == Prefs.NO_LIMIT -> "No limit yet · ${used}m used · tap to set"
            limit == 0 -> "Blocked 🚫"
            over && site.key == "instagram" && prefs.igEssentialsAfterLimit ->
                "Time's up · DMs & stories only 💬" + (unlockAt?.let { " · back $it" } ?: "")
            over -> "Time's up · unlocks at ${unlockAt ?: "soon"} 🔓"
            else -> "${used}m of ${fmt(limit)} · ${fmt((limit - used).toInt().coerceAtLeast(0))} left"
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { askLimit(site) }
        }
        row.addView(TextView(this).apply {
            text = emoji; textSize = 24f; gravity = Gravity.CENTER
            background = gradient(start, end, dp(18).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { rightMargin = dp(12) }
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(site.name, 19f, Palette.TEXT, bold = true))
        texts.addView(label(status, 13f, if (over) Palette.SUN else Palette.MUTED))
        if (prefs.isLimitLocked(site)) texts.addView(label("🔐 Locked until ${date(prefs.limitLockedUntil(site))} · can only go lower", 11f, Palette.VIOLET))
        else if (site.maxMinutes > 0) texts.addView(label("Max ${site.maxMinutes / 60} h a day · lower it anytime", 11f, Palette.VIOLET))
        row.addView(texts)
        row.addView(RingView(this).apply {
            startColor = start; endColor = end
            val frac = if (limit > 0) used.toFloat() / limit else 0f
            centerText = when {
                limit == Prefs.NO_LIMIT -> "+"
                limit == 0 || over -> "🔒"
                else -> "${(frac * 100).toInt().coerceAtMost(100)}%"
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            setProgress(if (limit == 0 || over) 1f else frac, anim)
        })
        return row
    }

    private fun freeArea(name: String): View {
        val c = card()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val wa = name == "WhatsApp"
        row.addView(TextView(this).apply {
            text = if (wa) "💬" else "👻"; textSize = 24f; gravity = Gravity.CENTER
            background = if (wa) gradient(Color.parseColor("#25D366"), Color.parseColor("#128C7E"), dp(18).toFloat())
                else gradient(Color.parseColor("#FFFC00"), Color.parseColor("#FFB800"), dp(18).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply { rightMargin = dp(12) }
        })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(name, 19f, Palette.TEXT, bold = true))
        texts.addView(label(if (wa) "Always free · no limit · open during focus" else "Always free · no time limit",
            13f, Palette.MINT))
        row.addView(texts)
        c.addView(row)
        if (!wa) c.addView(note("🚫 Spotlight is blocked completely. Chats, stories and the camera work as normal."))
        c.addView(shieldLine())
        return c
    }

    private fun quotaRow(name: String, per: String, used: Int, limit: Int, start: Int, end: Int,
                         save: (Int) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(4))
            isClickable = true
            setOnClickListener {
                askNumber("$name $per", "How many? Lower is always allowed; raising needs the PIN. 0 turns them off.",
                    limit, 0) { v -> if (v > limit) withPin { save(v); render() } else { save(v); render() } }
            }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(label(name, 15f, Palette.TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(label(if (limit == 0) "off" else "$used / $limit $per", 13f,
            if (limit in 1..used) Palette.SUN else Palette.MUTED))
        box.addView(top)
        box.addView(progressBar(if (limit == 0) 1f else used.toFloat() / limit,
            if (limit == 0) Palette.TRACK else start, if (limit == 0) Palette.TRACK else end))
        return box
    }

    private fun progressBar(frac: Float, start: Int, end: Int): View {
        val f = frac.coerceIn(0f, 1f)
        val track = FrameLayout(this).apply {
            background = roundRect(Palette.TRACK, dp(6).toFloat())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
                topMargin = dp(6)
            }
        }
        val fill = View(this).apply {
            background = gradient(start, end, dp(6).toFloat(), GradientDrawable.Orientation.LEFT_RIGHT)
            pivotX = 0f
            scaleX = 0f
        }
        track.addView(fill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)))
        fill.animate().scaleX(f).setDuration(800).setStartDelay(200).start()
        return track
    }

    // ---- Filters -------------------------------------------------------------

    private fun generalCard(): View {
        val c = card()
        c.addView(title("⚙️  Everywhere"))
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            c.addView(toggle("📷 Picture scanner", "Checks pictures and videos in social apps on the phone itself and hides adult ones, even with no words. Nothing is saved or sent.",
                prefs.imageScanner) { prefs.imageScanner = it })
        } else c.addView(note("📷 The picture scanner needs Android 11 or newer."))
        c.addView(toggle("🔒 Strict mode", "Stops Limiter being switched off or uninstalled in Settings.",
            prefs.strictMode) { prefs.strictMode = it })
        c.addView(note("🧱 Uninstalling or switching Limiter off takes a 60-second pause and a typed sentence (the PIN in strict mode)."))
        c.addView(note("⏰ When an app's time runs out it locks for ${Prefs.RESET_HOURS} hours, then you get a fresh allowance."))
        c.addView(note("🛡️ Adult sites, posts and ads are blocked in every app and browser while the blocker is on. Google, Bing & DuckDuckGo stay on SafeSearch."))
        return c
    }

    private fun date(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))

    private fun clock(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))

    private fun toggle(name: String, desc: String, value: Boolean, set: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(name, 15f, Palette.TEXT, bold = true))
        texts.addView(label(desc, 12f, Palette.MUTED))
        row.addView(texts)
        val sw = Switch(this).apply {
            isChecked = value
            thumbTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Palette.MINT, Color.parseColor("#9C93C9")))
            trackTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.parseColor("#805CFFC6"), Palette.TRACK))
        }
        var reverting = false
        sw.setOnCheckedChangeListener { b, checked ->
            if (reverting) return@setOnCheckedChangeListener
            if (!prefs.hasPin) { set(checked); return@setOnCheckedChangeListener }
            reverting = true
            b.isChecked = !checked // stays as it was until the PIN is right
            reverting = false
            withPin { set(checked); render() }
        }
        row.addView(sw)
        return row
    }

    // ---- PIN -----------------------------------------------------------------

    private fun pinCard(): View {
        val c = card()
        c.addView(title("🔑  PIN lock"))
        c.addView(label(if (prefs.hasPin) "PIN is on. Changes need the PIN."
            else "Set a PIN so limits can't be changed on impulse. Even better: let someone you trust choose it.",
            13f, Palette.MUTED).apply { setPadding(0, 0, 0, dp(10)) })
        c.addView(pillButton(if (prefs.hasPin) "Change or remove PIN" else "Set a PIN",
            Palette.VIOLET, Palette.SKY) { withPin { askNewPin() } })
        return c
    }

    private fun tipFooter(): View {
        val tips = listOf(
            "Tip: put your phone in another room for the first hour of the day. 🌅",
            "Bored? Text a friend instead of opening the feed. 💌",
            "Every minute you don't scroll is a minute you get back. ⏳",
            "Turn notifications off for apps you've limited. Fewer pings, less pull. 🔕",
            "Go for a 10 minute walk when the urge to scroll hits. 🚶",
            "Small limits, big wins. You've got this. 🚀",
        )
        val tip = tips[(System.currentTimeMillis() / 3_600_000 % tips.size).toInt()]
        return label(tip, 14f, Palette.MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(22), dp(12), 0)
        }
    }

    // ---- Small view helpers --------------------------------------------------

    private fun title(t: String) = label(t, 19f, Palette.TEXT, bold = true).apply {
        setPadding(0, 0, 0, dp(6))
    }

    private fun chip(t: String, bg: Int) = TextView(this).apply {
        text = t; textSize = 13f; setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = roundRect(bg, dp(20).toFloat())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun fmt(min: Int): String = when {
        min >= 60 && min % 60 == 0 -> "${min / 60}h"
        min >= 60 -> "${min / 60}h ${min % 60}m"
        else -> "${min}m"
    }

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)

    // ---- Actions -------------------------------------------------------------

    private fun startVpn() {
        val prepare = VpnService.prepare(this)
        if (prepare != null) startActivityForResult(prepare, REQ_VPN)
        else onActivityResult(REQ_VPN, RESULT_OK, null)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN && resultCode == RESULT_OK) {
            startService(Intent(this, DnsVpnService::class.java))
            content.postDelayed({ render() }, 500)
            dialog()
                .setTitle("Keep it on all the time 🛡️")
                .setMessage("For the best protection, open Settings > Network > VPN > Limiter (gear icon) " +
                    "and turn on \"Always-on VPN\" and \"Block connections without VPN\". " +
                    "Also set Settings > Private DNS to \"Off\" or \"Automatic\", otherwise it skips the filter.")
                .setPositiveButton("Open VPN settings") { _, _ ->
                    prefs.unlockUninstall() // setting up Always-on VPN, so don't guard this visit
                    startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                }
                .setNegativeButton("Later", null)
                .show()
        }
    }

    private fun withPin(action: () -> Unit) {
        if (!prefs.hasPin) { action(); return }
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        dialog().setTitle("Enter PIN 🔑").setView(wrap(et))
            .setPositiveButton("OK") { _, _ ->
                if (prefs.checkPin(et.text.toString())) action()
                else Toast.makeText(this, "Wrong PIN", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    /**
     * Lowering a limit is always allowed, no PIN needed. Raising it needs the PIN, and
     * capped apps (TikTok, X, Reddit, Facebook) can never go above their 2 hour maximum.
     */
    private fun askLimit(site: Site) {
        val current = prefs.limitMinutes(site)
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = if (site.maxMinutes > 0) "Up to ${site.maxMinutes} minutes"
                   else "Minutes per day (e.g. ${site.suggestedMinutes})"
            if (prefs.hasLimit(site)) setText(current.toString())
        }
        val (_, _, emoji) = Palette.brand(site.key)
        val b = dialog()
            .setTitle("$emoji  ${site.name} daily limit")
            .setMessage((if (prefs.isLimitLocked(site))
                "🔐 Locked until ${date(prefs.limitLockedUntil(site))}: you can lower it, not raise it.\n\n" else
                "Your choice holds for 1 month: after saving you can lower it, but not raise it.\n\n") +
                (if (site.maxMinutes > 0)
                "How many minutes a day? The most you can give yourself is ${site.maxMinutes / 60} hours " +
                    "(${site.maxMinutes} minutes). Going lower is always a win. 💪 Enter 0 to block it completely."
                else "How many minutes a day? This counts the app and the website. Enter 0 to block it completely."))
            .setView(wrap(et))
            .setPositiveButton("Save") { _, _ ->
                val m = et.text.toString().toIntOrNull()
                when {
                    m == null -> Toast.makeText(this, "Enter a number of minutes", Toast.LENGTH_SHORT).show()
                    site.maxMinutes > 0 && m > site.maxMinutes -> Toast.makeText(this,
                        "${site.name}: ${site.maxMinutes / 60} hours is the most you can set",
                        Toast.LENGTH_LONG).show()
                    prefs.isLimitLocked(site) && prefs.hasLimit(site) && m > current -> Toast.makeText(this,
                        "🔐 ${site.name} is locked at ${fmt(current)} until ${date(prefs.limitLockedUntil(site))}. You can only lower it.",
                        Toast.LENGTH_LONG).show()
                    prefs.hasLimit(site) && m > current -> withPin { saveLimit(site, m, raised = true) }
                    else -> saveLimit(site, m, raised = false)
                }
            }
            .setNegativeButton("Cancel", null)
        if (site.maxMinutes == 0 && !(prefs.isLimitLocked(site) && prefs.hasLimit(site))) {
            b.setNeutralButton("No limit") { _, _ ->
                withPin { prefs.setLimitMinutes(site, Prefs.NO_LIMIT); render() }
            }
        }
        b.show()
    }

    private fun saveLimit(site: Site, m: Int, raised: Boolean) {
        prefs.chooseLimit(site, m)
        val (_, _, emoji) = Palette.brand(site.key)
        val msg = when {
            raised -> "$emoji ${site.name}: ${fmt(m)} a day"
            m == 0 -> "$emoji ${site.name} blocked. Bold move! 🔥"
            else -> "$emoji ${site.name}: ${fmt(m)} a day. Nice, less scrolling! 🎉"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        render()
    }

    private fun askNumber(title: String, msg: String, current: Int, min: Int, save: (Int) -> Unit) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(current.toString())
        }
        dialog().setTitle(title).setMessage(msg).setView(wrap(et))
            .setPositiveButton("Save") { _, _ ->
                val v = et.text.toString().toIntOrNull()
                if (v == null || v < min) Toast.makeText(this, "Enter a number", Toast.LENGTH_SHORT).show()
                else save(v)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun askNewPin() {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Leave empty to remove the PIN"
        }
        dialog().setTitle("New PIN").setView(wrap(et))
            .setPositiveButton("Save") { _, _ ->
                prefs.setPin(et.text.toString().ifBlank { null })
                render()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun wrap(v: View) = FrameLayout(this).apply {
        setPadding(dp(22), dp(8), dp(22), 0)
        addView(v)
    }

    private fun isAccessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, LimiterAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    companion object {
        private const val REQ_VPN = 1
    }
}
