package com.limiter.app

import android.content.Context

/**
 * Release mode: once every 5 days the person may choose a 24-hour window in which
 * Brave (only Brave) is not adult-filtered. After it ends it locks for 5 days.
 * Every 5 days the window is available but left unused counts as a "pass".
 */
class Release(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("release", Context.MODE_PRIVATE)

    companion object {
        const val COOLDOWN_MS = 5 * 24 * 3_600_000L
        const val LENGTH_MS = 24 * 3_600_000L
        val BRAVE = setOf("com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly")

        /** Whole 5-day periods since [availableFrom] (passes the person has made so far). */
        fun passesSince(availableFrom: Long, now: Long): Int =
            if (now < availableFrom) 0 else ((now - availableFrom) / COOLDOWN_MS).toInt()
    }

    private fun now() = System.currentTimeMillis()

    /** When release can next be started. The first one opens 5 days after setup. */
    val availableFrom: Long get() {
        val v = sp.getLong("available_from", 0L)
        if (v != 0L) return v
        val first = now() + COOLDOWN_MS
        sp.edit().putLong("available_from", first).apply()
        return first
    }

    val activeUntil: Long get() = sp.getLong("active_until", 0L)
    fun isActive(): Boolean = activeUntil > now()
    fun isAvailable(): Boolean = !isActive() && now() >= availableFrom

    /** Times the person let a release window go by unused (all time / in a row / best). */
    fun totalPasses(): Int = sp.getInt("pass_base", 0) + passesSince(availableFrom, now())
    fun currentStreak(): Int = sp.getInt("streak_base", 0) + passesSince(availableFrom, now())
    fun bestStreak(): Int = maxOf(sp.getInt("best_streak", 0), currentStreak())
    fun timesUsed(): Int = sp.getInt("uses", 0)

    fun start() {
        if (!isAvailable()) return
        val n = now()
        val passes = passesSince(availableFrom, n)
        val end = n + LENGTH_MS
        sp.edit()
            .putInt("pass_base", sp.getInt("pass_base", 0) + passes)
            .putInt("best_streak", bestStreak())
            .putInt("streak_base", 0)
            .putInt("uses", timesUsed() + 1)
            .putLong("active_until", end)
            .putLong("available_from", end + COOLDOWN_MS)
            .apply()
    }

    /** Ends release early. The 5-day lock starts from now. */
    fun endNow() {
        if (!isActive()) return
        val n = now()
        sp.edit().putLong("active_until", n).putLong("available_from", n + COOLDOWN_MS).apply()
    }

    /** True for Brave while release is running. */
    fun appliesTo(pkg: String?): Boolean = pkg != null && pkg in BRAVE && isActive()
}
