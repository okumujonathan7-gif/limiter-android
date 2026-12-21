package com.limiter.app

/** Pure rules for YouTube: what kind of video it is and whether it is still allowed. */
object YouTubeRules {

    enum class Kind { SHORT, UNDER_7, FROM_7_TO_20, LONG_OR_LIVE }

    const val HOUR_MS = 60 * 60 * 1000L

    fun classify(durationSec: Int?, live: Boolean): Kind? = when {
        live -> Kind.LONG_OR_LIVE
        durationSec == null -> null
        durationSec < 7 * 60 -> Kind.UNDER_7
        durationSec < 20 * 60 -> Kind.FROM_7_TO_20 // 20 minutes and over: no limit
        else -> Kind.LONG_OR_LIVE
    }

    private val CLOCK = Regex("""^\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{2})\s*$""")
    private val SPOKEN = Regex(
        """(?:(\d+)\s*hours?)?[\s,]*(?:(\d+)\s*minutes?)?[\s,]*(?:(\d+)\s*seconds?)?""",
        RegexOption.IGNORE_CASE)

    /**
     * Reads a video's total length from what the player shows:
     *  "12:34", "1:02:03", "0:05 / 12:34", or a seek bar description such as
     *  "0 minutes 5 seconds of 12 minutes 34 seconds".
     */
    fun parseDurationSeconds(raw: String): Int? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // "current / total" → total
        if ('/' in text) return parseDurationSeconds(text.substringAfterLast('/'))
        CLOCK.matchEntire(text)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            return h * 3600 + m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
        }
        val lower = text.lowercase()
        val spokenPart = when {
            " of " in lower -> lower.substringAfterLast(" of ")
            lower.contains("minute") || lower.contains("second") || lower.contains("hour") -> lower
            else -> return null
        }
        val m = SPOKEN.find(spokenPart) ?: return null
        if (m.value.isBlank()) return null
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val s = m.groupValues[3].toIntOrNull() ?: 0
        val total = h * 3600 + min * 60 + s
        return if (total > 0) total else null
    }

    /** Views inside the last hour. */
    fun countInLastHour(times: List<Long>, now: Long): Int = times.count { now - it < HOUR_MS }

    /** When the oldest view inside the last hour drops out, i.e. when one more is allowed. */
    fun nextFreeAt(times: List<Long>, now: Long): Long? =
        times.filter { now - it < HOUR_MS }.minOrNull()?.plus(HOUR_MS)

    /** How alike two sets of on-screen texts are (0..1). Used to tell when a new Short starts. */
    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val inter = a.intersect(b).size.toDouble()
        return inter / (a.size + b.size - inter)
    }
}
