package com.limiter.app

import android.content.Context

/**
 * Decides whether a domain or URL is adult content.
 * Uses a bundled list of ~20,000 adult domains (StevenBlack hosts, porn extension)
 * plus keyword matching to catch new sites that aren't on the list yet.
 */
object AdultFilter {
    @Volatile private var domains: Set<String> = emptySet()
    @Volatile private var loaded = false

    /** Words that only show up in adult domains. Kept strict to avoid blocking normal sites. */
    private val DOMAIN_KEYWORDS = listOf(
        "porn", "xxx", "xvideo", "xnxx", "xhamster", "hentai", "redtube", "youporn",
        "brazzers", "onlyfans", "fansly", "chaturbate", "camgirl", "camsoda", "stripchat",
        "livejasmin", "bongacams", "rule34", "nhentai", "spankbang", "eporner", "tube8",
        "nsfw", "fapello", "erome", "motherless", "milf", "nudes", "sexcam", "sextube",
        "freesex", "hardsex", "sexvid", "pornhub", "boobs",
        // AI "undress" / NSFW image and video generators
        "nudify", "undress", "deepnude", "clothoff", "pornai", "aiporn", "nsfwai", "nudeai",
        "pornpen", "promptchan", "soulgen", "pornify", "spicychat",
    )

    /** Known AI adult generator and "AI girlfriend" sites, in case the lists miss them. */
    private val EXTRA_DOMAINS = setOf(
        "candy.ai", "promptchan.ai", "pornpen.ai", "pornpen.art", "soulgen.ai", "soulgen.net",
        "seduced.ai", "spicychat.ai", "crushon.ai", "ourdream.ai", "dreamgf.ai", "kupid.ai",
        "undress.app", "undress.ai", "undress.cc", "clothoff.io", "clothoff.net", "nudify.online",
        "deepnude.cc", "pornx.ai", "pornify.cc", "unstability.ai",
        "girlfriendgpt.com", "secretdesires.ai", "muah.ai", "nectar.ai",
        "sugarlab.ai", "pephop.ai", "janitorai.com", "nastia.ai",
    )

    /** Words in the page path that mark adult content on otherwise normal sites. */
    private val PATH_KEYWORDS = listOf(
        "porn", "nsfw", "hentai", "xxx", "onlyfans", "gonewild", "rule34", "nude", "nudes",
        "sexy", "boobs", "naked", "realgirls", "nsfw_gif", "nsfwhardcore", "18+",
    )

    /** Sites that must never be blocked by keyword matching. */
    private val NEVER_BLOCK = listOf(
        "google.com", "youtube.com", "wikipedia.org", "bing.com", "duckduckgo.com",
        "github.com", "microsoft.com", "apple.com", "amazon.com", "essex.ac.uk",
    )

    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            domains = try {
                context.assets.open("adult_domains.txt").bufferedReader().useLines { lines ->
                    lines.map { it.trim().lowercase() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .toHashSet().apply { addAll(EXTRA_DOMAINS) }
                }
            } catch (e: Exception) {
                emptySet()
            }
            loaded = true
        }
    }

    fun isAdultHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trimEnd('.')
        if (host.isEmpty()) return false
        if (NEVER_BLOCK.any { host == it || host.endsWith(".$it") }) return false
        // Exact match on the host or any parent domain.
        var h = host
        while (true) {
            if (h in domains) return true
            val dot = h.indexOf('.')
            if (dot < 0) break
            h = h.substring(dot + 1)
        }
        return DOMAIN_KEYWORDS.any { host.contains(it) }
    }

    /** Takes what a browser shows in its address bar, e.g. "reddit.com/r/xyz" or "https://...". */
    fun isAdultUrl(addressBarText: String): Boolean {
        val text = addressBarText.trim().lowercase()
        if (text.isEmpty() || text.contains(' ')) {
            // Probably a search being typed, check it as words.
            return PATH_KEYWORDS.any { kw -> text.split(' ', '+').any { it == kw } }
        }
        val noScheme = text.substringAfter("://")
        val host = noScheme.substringBefore('/').substringBefore('?').substringBefore(':')
        if (isAdultHost(host)) return true
        val path = noScheme.removePrefix(host)
        if (path.isEmpty()) return false
        val parts = path.split('/', '?', '&', '=', '-', '_', '.', '+').filter { it.isNotEmpty() }
        return parts.any { it in PATH_KEYWORDS } || PATH_KEYWORDS.any { kw ->
            kw.length >= 5 && path.contains(kw)
        }
    }

    fun hostOf(addressBarText: String): String =
        addressBarText.trim().lowercase().substringAfter("://")
            .substringBefore('/').substringBefore('?').substringBefore(':')
}
