package com.limiter.app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A focus session. Either one-off (start/end are times in ms) or repeating every day
 * (start/end are minutes after midnight).
 */
data class FocusSession(val id: Long, val daily: Boolean, val start: Long, val end: Long) {
    fun encode() = "$id|${if (daily) "d" else "o"}|$start|$end"

    companion object {
        fun decode(s: String): FocusSession? {
            val p = s.split('|')
            if (p.size != 4) return null
            return FocusSession(p[0].toLongOrNull() ?: return null, p[1] == "d",
                p[2].toLongOrNull() ?: return null, p[3].toLongOrNull() ?: return null)
        }
    }
}

object Focus {
    const val MIN_MINUTES = 25

    /** During focus every social app is locked except these. */
    val ALWAYS_ALLOWED = setOf("com.whatsapp", "com.whatsapp.w4b")

    /** Social apps locked during focus (on top of the apps Limiter times). */
    val EXTRA_LOCKED = setOf(
        "com.snapchat.android", "com.pinterest", "org.telegram.messenger", "org.thunderdog.challegram",
        "com.facebook.orca", "com.facebook.mlite", "com.discord", "com.linkedin.android", "com.tumblr",
        "com.instagram.barcelona", "com.bereal.ft", "com.vkontakte.android", "com.twitch.android.app",
        "com.zhiliaoapp.musically.go", "com.ss.android.ugc.tiktok.lite", "com.lemon.lvoverseas",
        "com.likee.video", "video.like", "com.kwai.video", "com.triller.droid", "com.clubhouse.app",
        "com.tinder", "com.bumble.app", "com.quora.android", "com.mewe", "org.joinmastodon.android",
        "xyz.blueskyweb.app", "com.vsco.cam", "com.tellonym.app", "com.yubo.app", "com.imo.android.imoim",
    )

    /** Websites locked during focus when opened in a browser. */
    val EXTRA_DOMAINS = listOf(
        "snapchat.com", "pinterest.com", "telegram.org", "web.telegram.org", "messenger.com",
        "discord.com", "linkedin.com", "tumblr.com", "threads.net", "twitch.tv", "bsky.app",
    )

    fun locksPackage(pkg: String): Boolean =
        pkg !in ALWAYS_ALLOWED && (Sites.byPackage(pkg) != null || pkg in EXTRA_LOCKED)

    fun locksHost(host: String): Boolean {
        val h = host.lowercase().removePrefix("www.").removePrefix("m.")
        if (h == "whatsapp.com" || h.endsWith(".whatsapp.com")) return false
        return Sites.byHost(h) != null || EXTRA_DOMAINS.any { h == it || h.endsWith(".$it") }
    }

    /** The end (ms) of the focus session running at [now], or null if none is running. */
    fun activeUntil(sessions: List<FocusSession>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        var until: Long? = null
        for (s in sessions) {
            val ranges = if (s.daily) {
                // Today's and yesterday's run (a daily session can cross midnight).
                listOf(LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), zone),
                    LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), zone).minusDays(1)).map { d ->
                    val st = d.atStartOfDay(zone).toInstant().toEpochMilli() + s.start * 60_000
                    var en = d.atStartOfDay(zone).toInstant().toEpochMilli() + s.end * 60_000
                    if (s.end <= s.start) en += 24 * 3_600_000L
                    st to en
                }
            } else listOf(s.start to s.end)
            for ((st, en) in ranges) if (now in st until en) until = maxOf(until ?: 0L, en)
        }
        return until
    }

    /** Next start time (ms) of a session, for showing what's coming up. */
    fun nextStart(sessions: List<FocusSession>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? =
        sessions.mapNotNull { s ->
            if (s.daily) {
                val today = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone).toLocalDate()
                val st = today.atStartOfDay(zone).toInstant().toEpochMilli() + s.start * 60_000
                if (st > now) st else st + 24 * 3_600_000L
            } else s.start.takeIf { it > now }
        }.minOrNull()

    /** Session length in minutes. */
    fun lengthMinutes(startMin: Int, endMin: Int): Int =
        if (endMin > startMin) endMin - startMin else endMin + 24 * 60 - startMin
}
