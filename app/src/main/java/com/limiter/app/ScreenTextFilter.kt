package com.limiter.app

/**
 * Spots adult content (including ads for AI "undress"/NSFW generators) from the text
 * that a social app shows on screen: captions, ad text, advertiser names, hashtags,
 * link previews, and labels like Reddit's "NSFW" or X's "sensitive content".
 *
 * Strong terms count 2, weaker ones 1. A screen is adult at a score of 2, so one weak
 * word alone (like "nude" in a lipstick ad) doesn't trigger it.
 */
object ScreenTextFilter {

    private val STRONG = listOf(
        "porn", "porno", "pornhub", "pornography", "pornographic", "xxx", "nsfw", "hentai",
        "onlyfans", "fansly", "nudify", "nudifier", "deepnude", "deep nude", "undress ai",
        "ai undress", "undress app", "undress anyone", "clothes remover", "clothoff",
        "remove clothes", "ai porn", "porn ai", "nsfw ai", "ai nsfw", "sex video", "sex videos",
        "sex chat", "sexting", "sex cam", "camgirl", "cam girls", "horny", "erotic", "erotica",
        "nudes", "rule34", "rule 34", "adult video", "adult videos", "adult content",
        "18+ video", "18+ videos", "18+ content", "18+ ai", "milf", "boobs", "tits", "dick pic",
        "potentially sensitive content", "sensitive content", "marked as nsfw", "mature content",
        "uncensored ai", "ai girlfriend nsfw", "spicy ai", "nsfw chat", "lewd", "fetish", "xvideos",
        "xnxx", "xhamster", "chaturbate", "stripchat", "nude photos", "nude pics", "naked girls",
        "hot singles", "sugar daddy", "hookup tonight",
    )

    private val WEAK = listOf(
        "nude", "nudity", "naked", "sexy", "spicy", "uncensored", "18+", "undress", "adult",
        "sex", "ai girlfriend", "ai girlfriends", "virtual girlfriend", "no filter", "no limits",
        "hot girls", "seductive", "lingerie", "steamy", "explicit", "girls near you", "unfiltered",
        "ai video generator", "ai image generator", "any photo", "x rated", "hookup", "onlyfan",
    )

    data class Result(val score: Int, val terms: List<String>) {
        val isAdult get() = score >= 2
        /** Several clear adult terms together: no need to ask. */
        val isClear get() = score >= 4
    }

    fun normalize(text: String): String =
        " " + text.lowercase()
            .replace(Regex("[^a-z0-9+]+"), " ")
            .trim() + " "

    fun score(text: String): Result {
        val t = normalize(text)
        val found = mutableListOf<String>()
        var score = 0
        for (term in STRONG) if (t.contains(" ${normalize(term).trim()} ")) { score += 2; found += term }
        for (term in WEAK) if (t.contains(" ${normalize(term).trim()} ")) { score += 1; found += term }
        // "porn"/"nsfw" glued into hashtags or names, e.g. #nsfwart, PornAI
        if (found.isEmpty() && Regex("(porn|nsfw|hentai|nudify|onlyfans)").containsMatchIn(t)) {
            score += 2; found += "glued"
        }
        return Result(score, found)
    }

    /**
     * Scores a whole screen, one text at a time. A screen is adult when one text is
     * (score 2+). It is clear only when one text alone scores 4+, or two separate texts
     * are each adult. Mild words spread over different titles never add up.
     */
    fun scoreScreen(texts: List<String>): Result {
        val results = texts.map(::score).filter { it.score > 0 }
        val adult = results.filter { it.score >= 2 }
        val best = results.maxByOrNull { it.score } ?: return Result(0, emptyList())
        val terms = adult.flatMap { it.terms }.distinct().ifEmpty { best.terms }
        val score = when {
            best.score >= 4 || adult.size >= 2 -> maxOf(4, best.score)
            adult.isNotEmpty() -> best.score
            else -> minOf(best.score, 1)
        }
        return Result(score, terms)
    }

    /** Matches only on terms that a single node holds, used to find where on screen it is. */
    fun nodeHasTerm(text: String): Boolean {
        val t = normalize(text)
        return (STRONG + WEAK).any { t.contains(" ${normalize(it).trim()} ") } ||
            Regex("(porn|nsfw|hentai|nudify|onlyfans)").containsMatchIn(t)
    }
}
