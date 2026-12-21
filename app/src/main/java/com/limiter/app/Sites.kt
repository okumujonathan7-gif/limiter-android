package com.limiter.app

/** A social site that Limiter puts a daily time limit on. */
data class Site(
    val key: String,
    val name: String,
    /** Android app package names that count as this site. */
    val packages: Set<String>,
    /** Web domains that count as this site when opened in a browser. */
    val domains: Set<String>,
    /** Shown as a suggestion when the person sets their limit. */
    val suggestedMinutes: Int,
    /** Longest daily limit allowed (0 = no cap). Capped apps always have a limit. */
    val maxMinutes: Int = 0,
)

object Sites {
    val ALL = listOf(
        Site("instagram", "Instagram",
            setOf("com.instagram.android", "com.instagram.lite", "com.instagram.barcelona"),
            setOf("instagram.com", "threads.net"), 120, maxMinutes = 120),
        Site("youtube", "YouTube",
            setOf("com.google.android.youtube", "com.google.android.apps.youtube.mango",
                "app.revanced.android.youtube", "app.rvx.android.youtube"),
            setOf("youtube.com", "youtu.be", "youtube-nocookie.com"), 45),
        Site("tiktok", "TikTok",
            setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
                "com.zhiliaoapp.musically.go", "com.ss.android.ugc.tiktok.lite"),
            setOf("tiktok.com"), 120, maxMinutes = 120),
        Site("x", "X (Twitter)",
            setOf("com.twitter.android", "com.twitter.android.lite"),
            setOf("x.com", "twitter.com"), 120, maxMinutes = 120),
        Site("reddit", "Reddit",
            setOf("com.reddit.frontpage"),
            setOf("reddit.com", "redd.it"), 120, maxMinutes = 120),
        Site("facebook", "Facebook",
            setOf("com.facebook.katana", "com.facebook.lite", "com.facebook.orca.lite"),
            setOf("facebook.com", "fb.com", "fb.watch"), 120, maxMinutes = 120),
    )

    /** Apps that are never limited. Shown in the app so it's clear. */
    val UNLIMITED = listOf("WhatsApp", "Snapchat")

    fun byPackage(pkg: String): Site? = ALL.firstOrNull { pkg in it.packages }

    fun byHost(host: String): Site? {
        val h = host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
        return ALL.firstOrNull { site -> site.domains.any { h == it || h.endsWith(".$it") } }
    }

    fun byKey(key: String): Site? = ALL.firstOrNull { it.key == key }
}

/**
 * Browsers whose address bar Limiter reads, so that websites count toward limits
 * and adult websites can be blocked. Value = view ids of the address bar.
 */
object Browsers {
    val URL_BAR_IDS: Map<String, List<String>> = mapOf(
        "com.android.chrome" to listOf("com.android.chrome:id/url_bar"),
        "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar"),
        "com.chrome.dev" to listOf("com.chrome.dev:id/url_bar"),
        "com.brave.browser" to listOf("com.brave.browser:id/url_bar"),
        "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
        "com.opera.browser" to listOf("com.opera.browser:id/url_field", "com.opera.browser:id/url_bar"),
        "com.opera.mini.native" to listOf("com.opera.mini.native:id/url_field"),
        "com.vivaldi.browser" to listOf("com.vivaldi.browser:id/url_bar"),
        "com.kiwibrowser.browser" to listOf("com.kiwibrowser.browser:id/url_bar"),
        "com.sec.android.app.sbrowser" to listOf(
            "com.sec.android.app.sbrowser:id/location_bar_edit_text",
            "com.sec.android.app.sbrowser:id/custom_tab_toolbar_url_bar_text"),
        "org.mozilla.firefox" to listOf(
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "org.mozilla.firefox:id/url_bar_title"),
        "org.mozilla.focus" to listOf("org.mozilla.focus:id/mozac_browser_toolbar_url_view"),
        "com.duckduckgo.mobile.android" to listOf("com.duckduckgo.mobile.android:id/omnibarTextInput"),
        "com.mi.globalbrowser" to listOf("com.mi.globalbrowser:id/url"),
        "com.UCMobile.intl" to listOf("com.UCMobile.intl:id/url"),
    )
}
