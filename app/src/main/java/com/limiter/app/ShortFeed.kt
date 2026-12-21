package com.limiter.app

/** Swipe-through short-video feeds that get an hourly limit. */
enum class ShortFeed(
    val key: String,
    val siteKey: String,
    val itemName: String,
    val defaultPerHour: Int,
    /** True: show the full block screen. False: just step back and stay in the app. */
    val fullBlock: Boolean,
) {
    YT_SHORTS("shorts", "youtube", "Shorts", 5, true),
    IG_REELS("ig_reels", "instagram", "Reels", 10, false),
    FB_REELS("fb_reels", "facebook", "Reels", 10, false),
    TIKTOK("tiktok", "tiktok", "TikToks", 10, true);

    val site: Site get() = Sites.byKey(siteKey)!!
}
