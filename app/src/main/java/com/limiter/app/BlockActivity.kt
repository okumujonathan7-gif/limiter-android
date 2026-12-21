package com.limiter.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** Full-screen notice shown when something is blocked. */
class BlockActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.BG_TOP
        window.navigationBarColor = Palette.BG_BOTTOM
        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        render(intent)
    }

    private fun render(intent: Intent) {
        val site = intent.getStringExtra(EXTRA_SITE)?.let { Sites.byKey(it) }
        val reason = intent.getStringExtra(EXTRA_REASON)
        val (emoji, title, body) = when (reason) {
            REASON_TIME -> Triple("⏰", "Time's up for ${site?.name ?: "this app"}",
                site?.let { s ->
                    val p = Prefs(this)
                    val lim = p.limitMinutes(s)
                    if (lim <= 0) "You set this app to blocked."
                    else "You used your ${if (lim % 60 == 0) "${lim / 60} hours" else "$lim minutes"}. " +
                        "It unlocks at ${clock(p.lockedUntil(s))} with a fresh allowance. 🔓"
                } ?: "")
            REASON_ADULT -> Triple("🛡️", "Blocked", "This page has adult content, so Limiter stopped it.")
            REASON_ADULT_IN_APP -> Triple("🛡️", "Adult content found",
                "Limiter closed ${site?.name ?: "the app"} because adult content came up. You can open it again whenever you're ready." +
                    (intent.getStringExtra(EXTRA_MESSAGE)?.let { "\n\n$it" } ?: ""))
            REASON_SHORTS -> Triple("⚡", "Shorts are blocked", "You can still watch regular YouTube videos.")
            REASON_REELS -> Triple("🎞️", "Reels are blocked", "The rest of the app still works.")
            REASON_YT_QUOTA -> Triple(site?.let { Palette.brand(it.key).third } ?: "🎬",
                "${site?.name ?: "App"} limit reached", intent.getStringExtra(EXTRA_MESSAGE) ?: "")
            REASON_SPOTLIGHT -> Triple("👻", "Spotlight is blocked", "Snapchat chats, stories and the camera still work.")
            REASON_FOCUS -> Triple("🎯", "Focus time",
                "Social apps are locked until ${clock(intent.getLongExtra(EXTRA_UNTIL, 0L))}. " +
                    "WhatsApp still works. You've got this! 💪")
            else -> Triple("✋", "Blocked", "")
        }
        val ideas = listOf(
            "Stretch for 2 minutes 🧘", "Drink a glass of water 💧", "Text someone you miss 💌",
            "Step outside for fresh air 🌳", "Read a few pages 📖", "Put on a song you love 🎧",
            "Tidy one small thing ✨", "Write down 3 good things today 📝",
        ).shuffled().take(3)

        val pad = dp(28)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
            background = gradient(Palette.BG_TOP, Palette.VIOLET, 0f, GradientDrawable.Orientation.TOP_BOTTOM)
        }
        val big = label(emoji, 72f).apply { gravity = Gravity.CENTER; scaleX = 0f; scaleY = 0f }
        root.addView(big)
        big.animate().scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(OvershootInterpolator(2.5f)).start()
        root.addView(label(title, 28f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        root.addView(label(body, 17f, Color.parseColor("#E9E3FF")).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(24))
        })
        val ideaCard = card().apply { gravity = Gravity.CENTER_HORIZONTAL }
        ideaCard.addView(label("Try this instead", 14f, Palette.SUN, bold = true).apply { gravity = Gravity.CENTER })
        ideas.forEach { ideaCard.addView(label(it, 16f, Color.WHITE).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
        }) }
        root.addView(ideaCard)
        root.addView(pillButton("Got it 👍", Palette.PINK, Palette.SUN) { goHome() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(28) }
        })
        root.getChildAt(1)?.popIn(1)
        root.getChildAt(2)?.popIn(2)
        ideaCard.popIn(3)
        setContentView(root)
    }

    private fun clock(ms: Long): String =
        java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goHome()

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        const val EXTRA_REASON = "reason"
        const val EXTRA_SITE = "site"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_UNTIL = "until"
        const val REASON_FOCUS = "focus"
        const val REASON_SPOTLIGHT = "spotlight"
        const val REASON_YT_QUOTA = "yt_quota"
        const val REASON_TIME = "time"
        const val REASON_ADULT = "adult"
        const val REASON_ADULT_IN_APP = "adult_in_app"
        const val REASON_SHORTS = "shorts"
        const val REASON_REELS = "reels"
    }
}
