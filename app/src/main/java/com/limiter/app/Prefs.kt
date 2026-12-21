package com.limiter.app

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.time.LocalDate

/** Settings and today's usage, stored on the phone only. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("limiter", Context.MODE_PRIVATE)

    // ---- Daily limits -------------------------------------------------------

    /** The person's own daily limit in minutes, or [NO_LIMIT] if they haven't set one. */
    fun limitMinutes(site: Site): Int {
        val v = sp.getInt("limit_${site.key}", NO_LIMIT)
        if (site.maxMinutes > 0) return if (v == NO_LIMIT) site.maxMinutes else minOf(v, site.maxMinutes)
        return v
    }
    /** A chosen limit holds for a month: it can be lowered, never raised, until then. */
    fun limitLockedUntil(site: Site): Long = sp.getLong("limit_lock_${site.key}", 0L)
    fun isLimitLocked(site: Site): Boolean = limitLockedUntil(site) > System.currentTimeMillis()

    /** Saves a limit the person chose and starts (or restarts) its one-month lock. */
    fun chooseLimit(site: Site, minutes: Int) {
        setLimitMinutes(site, minutes)
        val until = java.time.ZonedDateTime.now().plusMonths(1).toInstant().toEpochMilli()
        sp.edit().putLong("limit_lock_${site.key}", until).apply()
    }

    fun hasLimit(site: Site): Boolean = limitMinutes(site) != NO_LIMIT
    fun setLimitMinutes(site: Site, minutes: Int) =
        sp.edit().putInt("limit_${site.key}", when {
            minutes < 0 && site.maxMinutes > 0 -> site.maxMinutes
            minutes < 0 -> NO_LIMIT
            site.maxMinutes > 0 -> minutes.coerceAtMost(site.maxMinutes)
            else -> minutes.coerceAtMost(24 * 60)
        }).apply()

    // ---- Usage, reset every day --------------------------------------------

    private fun today(): String = LocalDate.now().toString()

    fun usedMillis(site: Site): Long = sp.getLong("used_${today()}_${site.key}", 0L)

    fun addUsage(site: Site, millis: Long) {
        val k = "used_${today()}_${site.key}"
        sp.edit().putLong(k, sp.getLong(k, 0L) + millis).apply()
    }

    /**
     * When the time runs out, the app stays locked for [RESET_HOURS] hours, then the
     * limit starts fresh (this also carries over midnight).
     */
    fun lockedUntil(site: Site): Long = sp.getLong("lock_until_${site.key}", 0L)

    fun isOverLimit(site: Site): Boolean {
        if (!hasLimit(site)) return false
        val limit = limitMinutes(site)
        if (limit == 0) return true
        val now = System.currentTimeMillis()
        val lock = lockedUntil(site)
        if (lock > now) return true
        if (lock != 0L) {
            // Lock is over: a fresh allowance.
            sp.edit().remove("lock_until_${site.key}").remove("used_${today()}_${site.key}").apply()
            return false
        }
        if (usedMillis(site) >= limit * 60_000L) {
            sp.edit().putLong("lock_until_${site.key}", now + RESET_HOURS * 3_600_000L).apply()
            return true
        }
        return false
    }

    fun remainingMillis(site: Site): Long = when {
        !hasLimit(site) -> Long.MAX_VALUE
        isOverLimit(site) -> 0L
        else -> (limitMinutes(site) * 60_000L - usedMillis(site)).coerceAtLeast(0)
    }

    /** Drop usage counters from earlier days so the file doesn't grow forever. */
    fun pruneOldUsage() {
        val t = today()
        val stale = sp.all.keys.filter {
            (it.startsWith("used_") || it.startsWith("yt_seen_") || it.startsWith("yt_7to30_2")) &&
                !it.contains(t)
        }
        if (stale.isNotEmpty()) sp.edit().apply { stale.forEach { remove(it) } }.apply()
    }

    // ---- Focus streak: days in a row without running out of time ------------

    fun markLimitHitToday() {
        val set = sp.getStringSet("hit_days", emptySet())!!.toMutableSet().apply { add(today()) }
        sp.edit().putStringSet("hit_days", set.sorted().takeLast(400).toSet()).apply()
    }

    /** Full days (before today) in a row where no limit ran out, since Limiter was installed. */
    fun focusStreak(): Int {
        val install = sp.getString("install_date", null) ?: today().also {
            sp.edit().putString("install_date", it).apply()
        }
        val hits = sp.getStringSet("hit_days", emptySet())!!
        var d = LocalDate.now().minusDays(1)
        var n = 0
        val start = LocalDate.parse(install)
        while (!d.isBefore(start) && d.toString() !in hits && n < 999) { n++; d = d.minusDays(1) }
        return n
    }

    fun hitToday(): Boolean = today() in sp.getStringSet("hit_days", emptySet())!!

    // ---- Focus mode -----------------------------------------------------------

    fun focusSessions(): List<FocusSession> {
        val now = System.currentTimeMillis()
        return sp.getString("focus_sessions", "")!!.split('\n').mapNotNull(FocusSession::decode)
            .filter { it.daily || it.end > now } // finished one-off sessions drop off
    }

    private fun saveFocus(list: List<FocusSession>) =
        sp.edit().putString("focus_sessions", list.joinToString("\n") { it.encode() }).apply()

    fun addFocus(s: FocusSession) = saveFocus(focusSessions() + s)
    fun removeFocus(id: Long) = saveFocus(focusSessions().filter { it.id != id })

    /** Ends whatever focus session is running now (one-off removed, daily skipped for today). */
    fun endFocusNow() {
        val now = System.currentTimeMillis()
        saveFocus(focusSessions().filter { it.daily || now !in it.start until it.end })
        sp.edit().putLong("focus_skip_until", Focus.activeUntil(focusSessions(), now) ?: 0L).apply()
    }

    fun focusActiveUntil(): Long? {
        val now = System.currentTimeMillis()
        val until = Focus.activeUntil(focusSessions(), now) ?: return null
        val skip = sp.getLong("focus_skip_until", 0L)
        return if (skip >= until) null else until
    }

    // ---- Content filters ----------------------------------------------------

    // ---- YouTube video limits ----------------------------------------------

    var ytShortsPerHour: Int
        get() = perHour(ShortFeed.YT_SHORTS)
        set(v) = setPerHour(ShortFeed.YT_SHORTS, v)

    private fun perHourKey(f: ShortFeed) =
        if (f == ShortFeed.YT_SHORTS) "yt_shorts_per_hour" else "per_hour_${f.key}"

    /** How many items of this short-video feed are allowed per hour (0 = off). */
    fun perHour(f: ShortFeed): Int = sp.getInt(perHourKey(f), f.defaultPerHour)
    fun setPerHour(f: ShortFeed, v: Int) = sp.edit().putInt(perHourKey(f), v.coerceIn(0, 999)).apply()

    var ytUnder7PerHour: Int
        get() = sp.getInt("yt_under7_per_hour", 5)
        set(v) = sp.edit().putInt("yt_under7_per_hour", v.coerceIn(0, 999)).apply()

    var yt7to30PerDay: Int
        get() = sp.getInt("yt_7to30_per_day", 10)
        set(v) = sp.edit().putInt("yt_7to30_per_day", v.coerceIn(0, 999)).apply()

    /** Instagram home feed posts allowed per hour (0 = feed off). */
    var igPostsPerHour: Int
        get() = sp.getInt("ig_posts_per_hour", 20)
        set(v) = sp.edit().putInt("ig_posts_per_hour", v.coerceIn(0, 999)).apply()

    /** Times (ms since epoch) of recent views, for the per-hour limits. */
    fun ytTimes(kind: String): List<Long> =
        sp.getString("yt_times_$kind", "")!!.split(',').mapNotNull { it.toLongOrNull() }

    fun ytAddTime(kind: String, now: Long) {
        val kept = ytTimes(kind).filter { now - it < YouTubeRules.HOUR_MS } + now
        sp.edit().putString("yt_times_$kind", kept.joinToString(",")).apply()
    }

    fun yt7to30Today(): Int = sp.getInt("yt_7to30_${today()}", 0)
    fun yt7to30Add() = sp.edit().putInt("yt_7to30_${today()}", yt7to30Today() + 1).apply()

    /** Videos already counted today, so going back to one doesn't count it twice. */
    fun ytSeenToday(id: String): Boolean =
        sp.getStringSet("yt_seen_${today()}", emptySet())!!.contains(id)

    fun ytMarkSeen(id: String) {
        val k = "yt_seen_${today()}"
        val set = sp.getStringSet(k, emptySet())!!.toMutableSet().apply { add(id) }
        sp.edit().putStringSet(k, set).apply()
    }

    var youtubeRestricted: Boolean
        get() = sp.getBoolean("yt_restricted", true)
        set(v) = sp.edit().putBoolean("yt_restricted", v).apply()

    /** After the Instagram limit: keep messages, stories and posting instead of blocking the app. */
    var igEssentialsAfterLimit: Boolean
        get() = sp.getBoolean("ig_essentials", true)
        set(v) = sp.edit().putBoolean("ig_essentials", v).apply()

    /** Scan the screen of social apps for adult pictures and video (Android 11+). */
    var imageScanner: Boolean
        get() = sp.getBoolean("image_scanner", true)
        set(v) = sp.edit().putBoolean("image_scanner", v).apply()

    /** After the uninstall challenge, Settings pages about Limiter are open for 5 minutes. */
    fun unlockUninstall() = sp.edit().putLong("uninstall_ok_until", System.currentTimeMillis() + 5 * 60_000L).apply()
    fun uninstallUnlocked(): Boolean = sp.getLong("uninstall_ok_until", 0L) > System.currentTimeMillis()

    /**
     * Strict mode. Once switched on it stays on for [STRICT_LOCK_HOURS] hours: switching it
     * off before then is refused (even with the PIN).
     */
    var strictMode: Boolean
        get() = sp.getBoolean("strict_mode", false)
        set(v) {
            if (v == strictMode) return
            if (!v && strictLockedUntil() != null) return
            sp.edit().putBoolean("strict_mode", v)
                .putLong("strict_since", if (v) System.currentTimeMillis() else 0L).apply()
        }

    /** When strict mode may be switched off again, or null if it can be now. */
    fun strictLockedUntil(now: Long = System.currentTimeMillis()): Long? {
        if (!strictMode) return null
        val since = sp.getLong("strict_since", 0L)
        if (since <= 0L) return null // switched on before this rule existed
        val until = since + STRICT_LOCK_HOURS * 3_600_000L
        // A clock set backwards doesn't shorten the lock, it just keeps it until then.
        return if (now < until) until else null
    }

    // ---- PIN lock -----------------------------------------------------------

    val hasPin: Boolean get() = sp.getString("pin_hash", null) != null

    fun setPin(pin: String?) {
        if (pin.isNullOrEmpty()) sp.edit().remove("pin_hash").apply()
        else sp.edit().putString("pin_hash", hash(pin)).apply()
    }

    fun checkPin(pin: String): Boolean = !hasPin || sp.getString("pin_hash", null) == hash(pin)

    companion object {
        const val NO_LIMIT = -1
        const val STRICT_LOCK_HOURS = 6
        const val RESET_HOURS = 6
    }

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest(("limiter:$pin").toByteArray())
            .joinToString("") { "%02x".format(it) }
}
