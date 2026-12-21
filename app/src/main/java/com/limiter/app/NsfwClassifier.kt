package com.limiter.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * On-device picture checker. Runs an open-source NSFW model (GantMan nsfw_model,
 * MobileNet V2, MIT licence) on screenshots. Nothing is saved or sent anywhere.
 */
class NsfwClassifier(context: Context) : AutoCloseable {

    /** CLEAR: obviously adult, close the app. UNSURE: ask the person. NONE: fine. */
    enum class Verdict { NONE, UNSURE, CLEAR }

    data class Scores(val drawings: Float, val hentai: Float, val neutral: Float, val porn: Float, val sexy: Float) {
        val verdict: Verdict get() = when {
            // Only real photos the model is very sure about count as clear. Drawn content
            // (manga, anime, art) is never "clear", because normal manga is often mistaken
            // for hentai; those get the question instead.
            porn >= CLEAR_PORN && drawings + hentai < 0.3f -> Verdict.CLEAR
            porn + hentai >= UNSURE_ADULT || sexy >= UNSURE_SEXY -> Verdict.UNSURE
            else -> Verdict.NONE
        }
    }

    private val interpreter: Interpreter
    private val input = ByteBuffer.allocateDirect(4 * SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIZE * SIZE)
    private val output = Array(1) { FloatArray(5) }

    init {
        val fd = context.assets.openFd(MODEL)
        val model = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
    }

    fun classify(bitmap: Bitmap): Scores {
        val scaled = Bitmap.createScaledBitmap(bitmap, SIZE, SIZE, true)
        scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (scaled !== bitmap) scaled.recycle()
        input.rewind()
        for (p in pixels) {
            input.putFloat(((p shr 16) and 0xff) / 255f)
            input.putFloat(((p shr 8) and 0xff) / 255f)
            input.putFloat((p and 0xff) / 255f)
        }
        input.rewind()
        interpreter.run(input, output)
        val o = output[0]
        return Scores(o[0], o[1], o[2], o[3], o[4])
    }

    /**
     * Checks the whole screen and square slices of it from top to bottom, so one adult
     * picture in a feed isn't drowned out by the rest of the screen.
     * Returns the part of the screen (in bitmap coordinates) that is adult, or null.
     */
    fun findAdult(screen: Bitmap): Verdict {
        val w = screen.width
        val h = screen.height
        if (w < 50 || h < 50) return Verdict.NONE
        var worst = classify(screen).verdict
        if (worst == Verdict.CLEAR) return worst
        val side = minOf(w, h)
        val steps = maxOf(1, Math.ceil((h - side).toDouble() / (side * 0.6)).toInt())
        for (i in 0..steps) {
            val top = if (steps == 0) 0 else ((h - side).toLong() * i / steps).toInt()
            val tile = Bitmap.createBitmap(screen, 0, top, side, side)
            val v = classify(tile).verdict
            tile.recycle()
            if (v > worst) worst = v
            if (worst == Verdict.CLEAR) break
        }
        return worst
    }

    override fun close() = interpreter.close()

    companion object {
        private const val MODEL = "nsfw_mobilenet_v2.tflite"
        private const val SIZE = 224
        const val CLEAR_PORN = 0.92f
        const val UNSURE_ADULT = 0.7f
        const val UNSURE_SEXY = 0.9f
    }
}
