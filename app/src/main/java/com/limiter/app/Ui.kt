package com.limiter.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** Colours and little drawing helpers for Limiter's look. */
object Palette {
    val BG_TOP = Color.parseColor("#140B33")
    val BG_BOTTOM = Color.parseColor("#2A0F5C")
    val CARD = Color.parseColor("#231A4A")
    val CARD_STROKE = Color.parseColor("#3A2E6E")
    val TEXT = Color.WHITE
    val MUTED = Color.parseColor("#B7AEDB")
    val MINT = Color.parseColor("#5CFFC6")
    val SUN = Color.parseColor("#FFD166")
    val PINK = Color.parseColor("#FF5C8A")
    val VIOLET = Color.parseColor("#8B5CFF")
    val SKY = Color.parseColor("#4CC9F0")
    val TRACK = Color.parseColor("#3A2F6B")

    /** Brand-flavoured colours per app (start, end) and an emoji. */
    fun brand(key: String): Triple<Int, Int, String> = when (key) {
        "instagram" -> Triple(Color.parseColor("#F58529"), Color.parseColor("#DD2A7B"), "📸")
        "youtube" -> Triple(Color.parseColor("#FF2D55"), Color.parseColor("#FF6B3D"), "▶️")
        "tiktok" -> Triple(Color.parseColor("#25F4EE"), Color.parseColor("#FE2C55"), "🎵")
        "x" -> Triple(Color.parseColor("#A0A7FF"), Color.parseColor("#5B6CFF"), "✖️")
        "reddit" -> Triple(Color.parseColor("#FF4500"), Color.parseColor("#FF8A3D"), "👽")
        "facebook" -> Triple(Color.parseColor("#1877F2"), Color.parseColor("#47B5FF"), "👍")
        else -> Triple(VIOLET, SKY, "✨")
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun roundRect(color: Int, radius: Float, stroke: Int? = null, strokeWidth: Int = 0) =
    GradientDrawable().apply {
        setColor(color); cornerRadius = radius
        if (stroke != null) setStroke(strokeWidth, stroke)
    }

fun gradient(start: Int, end: Int, radius: Float = 0f,
             orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) =
    GradientDrawable(orientation, intArrayOf(start, end)).apply { cornerRadius = radius }

/** A pill button with a gradient fill and a little bounce when it appears. */
fun Context.pillButton(label: String, start: Int, end: Int, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = label
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = gradient(start, end, dp(30).toFloat(), GradientDrawable.Orientation.LEFT_RIGHT)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(OvershootInterpolator()).start()
                onClick()
            }.start()
        }
    }

/** Fades and slides a view in, a little later for each item, so the screen feels alive. */
fun View.popIn(index: Int) {
    alpha = 0f
    translationY = 40f
    animate().alpha(1f).translationY(0f).setStartDelay(60L * index).setDuration(420)
        .setInterpolator(DecelerateInterpolator()).start()
}

/** Circular progress ring with a gradient sweep and a label in the middle. */
class RingView(context: Context) : View(context) {
    var startColor = Palette.MINT
    var endColor = Palette.SKY
    var centerText = ""
    var subText = ""
    private var shown = 0f
    private var target = 0f

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Palette.TRACK
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.MUTED; textAlign = Paint.Align.CENTER
    }
    private val box = RectF()

    fun setProgress(p: Float, animate: Boolean = true) {
        target = p.coerceIn(0f, 1f)
        if (!animate) { shown = target; invalidate(); return }
        ValueAnimator.ofFloat(0f, target).apply {
            duration = 900
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height).toFloat()
        val stroke = s * 0.11f
        track.strokeWidth = stroke
        arc.strokeWidth = stroke
        val pad = stroke / 2 + 2
        box.set((width - s) / 2 + pad, (height - s) / 2 + pad, (width + s) / 2 - pad, (height + s) / 2 - pad)
        canvas.drawArc(box, 0f, 360f, false, track)
        if (shown > 0f) {
            arc.shader = SweepGradient(box.centerX(), box.centerY(),
                intArrayOf(startColor, endColor, startColor), floatArrayOf(0f, 0.5f, 1f))
            canvas.save()
            canvas.rotate(-90f, box.centerX(), box.centerY())
            canvas.drawArc(box, 0f, 360f * shown, false, arc)
            canvas.restore()
        }
        big.textSize = s * (if (centerText.length > 4) 0.2f else 0.26f)
        small.textSize = s * 0.12f
        val cy = box.centerY() + (if (subText.isEmpty()) big.textSize / 3 else 0f)
        canvas.drawText(centerText, box.centerX(), cy, big)
        if (subText.isNotEmpty()) canvas.drawText(subText, box.centerX(), cy + small.textSize * 1.4f, small)
    }
}

/** A rounded, softly outlined card that holds a vertical stack. */
fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = roundRect(Palette.CARD, dp(24).toFloat(), Palette.CARD_STROKE, dp(1))
    setPadding(dp(18), dp(16), dp(18), dp(16))
    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) }
}

fun Context.label(t: String, size: Float = 15f, color: Int = Palette.TEXT, bold: Boolean = false) =
    TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

fun Context.tint(c: Int) = ColorStateList.valueOf(c)
