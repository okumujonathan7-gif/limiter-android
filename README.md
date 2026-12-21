# Limiter for Android

Limits daily time on **Instagram, YouTube, TikTok, X, Reddit and Facebook** and blocks **adult content** across the whole phone. Everything runs on the phone; nothing is sent to any server of ours.

## What it does

| Feature | How |
|---|---|
| Your own daily time limit for each app (you choose the minutes; no limit until you set one). Instagram, TikTok, X, Reddit and Facebook: 2 hours a day is the most allowed (that's the default); lowering is always allowed, raising needs the PIN. Instagram: any limit, 0 blocks it. Snapchat: never limited. | Accessibility service counts screen time in each app **and** on its website in a browser (Chrome, Samsung Internet, Firefox, Brave, Edge, Opera, DuckDuckGo, and others). When time runs out the app locks for 6 hours. Apps with things still allowed stay open for just those (Instagram: messages, stories, posting; YouTube: browsing, live and 20 min+ videos; TikTok: messages and videos sent to you). X, Reddit and Facebook close. Warning at 5 min left. |
| Instagram after the limit (on by default) | The app stays open for **messages, viewing stories and posting your own content**. The home feed, posts, Explore/Search and Reels are covered or closed. Turn it off to block the whole app instead. A limit of 0 always blocks the whole app. |
| Adult posts and ads inside apps | In Instagram, YouTube, TikTok, X, Reddit, Facebook, Snapchat, Pinterest, Telegram, Tumblr and Messenger, the text on screen (captions, ad text, advertiser names, hashtags, Reddit NSFW tags, X "sensitive content" labels) is checked. Clear adult posts or ads (including AI "undress"/NSFW generator ads) close the app. If it's not sure, it asks "Was this adult content?": Yes closes the app, No keeps going. Image-only ads with no adult words can't be seen this way. |
| Adult websites blocked everywhere | A local DNS-only VPN: ~20,000 known adult domains + keyword matching, and every other lookup goes to Cloudflare for Families (1.1.1.3), which blocks adult sites and malware. Works in every app and in-app browser. |
| SafeSearch locked on | Google, Bing and DuckDuckGo are forced to SafeSearch at DNS level. |
| YouTube Restricted Mode | Forced via DNS (app and web). Can be turned off in settings. |
| YouTube video limits (YouTube app) | Shorts: 5 per hour. Videos under 7 min: 5 per hour. Videos 7–20 min: 10 per day. Livestreams and videos of 20 min or more: no limit, and they don't use up YouTube time. Numbers can be changed in the app; 0 turns that kind off. Shorts opened in a browser count too. When YouTube's daily time is used up the app stays open: browsing, livestreams and videos of 20 min or more still work; Shorts and shorter videos step back out. |
| Reels and TikToks per hour | Instagram Reels, Facebook Reels and TikTok videos: 10 per hour each (changeable; 0 turns them off). Instagram/Facebook step back out of Reels and the rest of the app keeps working; TikTok moves you to your Inbox, so you stay in the app. TikTok stories are never counted or blocked, only videos. |
| Sent reels | A reel (Instagram) or video (TikTok) opened from a chat can always be watched, even with the limit used up, and isn't counted. Swiping to another one applies the normal limits. |
| Instagram stories | Always open. Stories are never counted or covered, and the picture scanner skips them (it misread photos of people). Only clearly adult text in a story brings up the "Was this adult content?" question. |
| Instagram home feed | 20 posts per hour (changeable). Ads and suggested-account cards don't count. When used up, new posts are covered; stories, DMs and posting still work. |
| 6-hour reset | When an app's time runs out it locks for 6 hours, then the allowance starts fresh. |
| Focus mode | Lock every social app (Snapchat, Telegram, Messenger, Discord etc. too) for a time you choose. Start now (25 min, 45 min, 1 h, 1.5 h or custom) or schedule start and end times, once or every day. At least 25 minutes, as many as you like. WhatsApp always stays open. Ending early or removing a scheduled time needs the PIN. |
| Picture scanner (Android 11+) | Every 2 seconds in social apps, a screenshot is checked on the phone by an open-source NSFW image model (GantMan nsfw_model, MIT). Clearly adult photos close the app; unsure cases (drawings, manga, anime, swimwear) get the same question. Nothing is saved or sent. |
| 1-month limit lock | Once you choose an app's time limit it holds for a month: you can lower it (which restarts the month) but not raise it, even with the PIN. |
| Harder to uninstall | Opening Limiter's uninstall, force stop, accessibility-off, VPN-off or device-admin screens shows a 60-second pause and a sentence to type (the PIN in strict mode) before Settings opens for 5 minutes. Optional device-admin "Uninstall protection" adds one more step. |
| WhatsApp | Never limited and always open, including during focus. |
| Snapchat | No time limit, but Spotlight is blocked completely (app and web). Chats, stories and camera work. Locked during focus. |
| An area for each app | Every app has its own card in Limiter with its time limit, its own rules, and the adult-blocker status. |
| Adult URLs in browsers | Address bar is checked too (e.g. NSFW subreddits, adult search terms). |
| PIN lock | Settings and turning the blocker off need a PIN. Best if someone you trust sets it. |
| Strict mode | Sends you home if you open Limiter's uninstall / force-stop / accessibility-off / VPN-off screens in Settings. Once switched on it stays on for 6 hours, even with the PIN. |

## Install

1. Copy `Limiter.apk` to the phone and open it. Allow "Install unknown apps" for your file manager or browser when asked.
2. Open **Limiter**.
3. Tap **Turn on (Accessibility settings)** → Limiter → turn on.
   * Android 13+: if the switch is greyed out ("Restricted setting"), go to **Settings → Apps → Limiter → ⋮ (top right) → Allow restricted settings**, then try again.
4. Tap **Turn on adult content blocker** → OK.
5. Recommended: **Settings → Network & internet → VPN → Limiter ⚙ → Always-on VPN ON, Block connections without VPN ON**.
6. **Settings → Private DNS** must be **Off** or **Automatic** (a custom Private DNS hostname skips the filter).
7. Under **Your daily limits**, tap **Set limit** next to each app and type your minutes per day. Tick the filters and tap **Save filters**, then set a **PIN**.
8. Samsung/Xiaomi/Oppo etc.: set Limiter's battery usage to **Unrestricted** so Android doesn't kill it.

## Good to know / limits

* Android allows only one VPN at a time. If you use another VPN, the adult blocker turns off.
* Apps rename their internal screens in updates. If Shorts/Reels blocking or the Instagram after-limit mode stops working after an app update, the screen ids in `LimiterAccessibilityService.kt` need updating. Time limits and adult blocking don't depend on these.
* For Reddit and X, also turn off NSFW in each app: Reddit → Settings → *Show mature content* off; X → Settings → Privacy → Content you see → *Display media that may contain sensitive content* off.
* No phone app can be made impossible to remove by its own user without device-owner setup. The PIN + strict mode add friction; giving the PIN to someone else is what makes it stick.

## Build from source

Needs JDK 17+ and the Android SDK (platform 35).

```
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Or push to GitHub: `.github/workflows/build.yml` builds the APK and attaches it to the run.

Adult domain list: StevenBlack/hosts "porn" extension (MIT). Refresh `app/src/main/assets/adult_domains.txt` from it now and then.
