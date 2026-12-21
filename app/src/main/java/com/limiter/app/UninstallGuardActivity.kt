package com.limiter.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * Shown when someone tries to uninstall Limiter or switch it off in Settings.
 * It doesn't stop them; it makes them pause for 60 seconds and type a sentence
 * (or enter the PIN in strict mode), which is usually enough for the urge to pass.
 */
class UninstallGuardActivity : Activity() {

    private var timer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.BG_TOP
        window.navigationBarColor = Palette.BG_BOTTOM
        val prefs = Prefs(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26), dp(48), dp(26), dp(36))
        }
        root.addView(label("🤔", 64f).apply { gravity = Gravity.CENTER; popIn(0) })
        root.addView(label("Wait, leaving already?", 28f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0); popIn(1)
        })
        val streak = prefs.focusStreak()
        root.addView(label(
            (if (streak > 0) "You're on a 🔥 $streak-day streak. " else "") +
                "Feeling annoyed is normal when limits kick in. That's usually the moment they're working.",
            16f, Color.parseColor("#E9E3FF")).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(20)); popIn(2)
        })

        val ring = RingView(this).apply {
            startColor = Palette.PINK; endColor = Palette.SUN
            centerText = "60"; subText = "seconds"
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(150))
        }
        root.addView(ring)

        val box = card().apply { popIn(3) }
        val strict = prefs.strictMode && prefs.hasPin
        val phrase = "I choose to switch off Limiter"
        box.addView(label(if (strict) "Strict mode is on. Enter the PIN to continue." else
            "Take a breath. When the timer ends, type this to continue:", 14f, Palette.MUTED))
        if (!strict) box.addView(label("\"$phrase\"", 16f, Palette.SUN, bold = true).apply { setPadding(0, dp(6), 0, dp(6)) })
        val input = EditText(this).apply {
            setTextColor(Color.WHITE); setHintTextColor(Palette.MUTED)
            hint = if (strict) "PIN" else "Type it here"
            if (strict) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            isEnabled = false
        }
        box.addView(input)
        root.addView(box)

        val go = pillButton("Continue to Settings", Palette.TRACK, Palette.CARD_STROKE) {}.apply {
            alpha = 0.4f; isEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) }
        }
        fun ready(): Boolean = input.isEnabled && if (strict) prefs.checkPin(input.text.toString())
            else input.text.toString().trim().equals(phrase, ignoreCase = true)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val ok = ready()
                go.isEnabled = ok
                go.alpha = if (ok) 1f else 0.4f
            }
        })
        go.setOnClickListener {
            if (!ready()) return@setOnClickListener
            prefs.unlockUninstall()
            Toast.makeText(this, "Settings for Limiter are open for 5 minutes.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        root.addView(go)
        root.addView(pillButton("Keep Limiter 💪", Palette.MINT, Palette.SKY) { goHome() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        })

        setContentView(ScrollView(this).apply {
            background = gradient(Palette.BG_TOP, Palette.BG_BOTTOM, 0f, GradientDrawable.Orientation.TOP_BOTTOM)
            isFillViewport = true
            addView(root)
        })

        timer = object : CountDownTimer(WAIT_MS, 250) {
            override fun onTick(left: Long) {
                ring.centerText = ((left + 999) / 1000).toString()
                ring.setProgress(1f - left.toFloat() / WAIT_MS, animate = false)
            }
            override fun onFinish() {
                ring.centerText = "✓"; ring.subText = "ready"
                ring.setProgress(1f, animate = false)
                input.isEnabled = true
                input.requestFocus()
            }
        }.start()
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goHome()

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val WAIT_MS = 60_000L
    }
}
