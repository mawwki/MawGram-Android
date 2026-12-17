package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One-shot decorative overlay for the official MawGram channel: a pack of Komaru cats
 * runs across the screen from the left edge to the right edge.
 *
 * Purely visual: never intercepts touches, holds no references to chat data and removes
 * itself (via the callback passed to [start]) as soon as the last cat leaves the screen.
 */
class MawOfficialCatsRunView(context: Context) : View(context) {

    private data class Runner(
        val skin: Int,
        val heightDp: Float,
        val delayMs: Long,
        val travelMs: Long,
        val groundOffsetDp: Float,
        val strideHz: Float,
        val phase: Float,
        val leanDeg: Float,
        val gapDp: Float
    )

    // Ordered from the back (smaller) to the front (bigger) so the big cats overlap in front.
    private val runners = arrayOf(
        Runner(skin = 1, heightDp = 50f, delayMs = 520L, travelMs = 4200L, groundOffsetDp = 16f, strideHz = 3.4f, phase = 0.6f, leanDeg = 9f, gapDp = 96f),
        Runner(skin = 2, heightDp = 54f, delayMs = 980L, travelMs = 4100L, groundOffsetDp = 12f, strideHz = 3.1f, phase = 3.4f, leanDeg = 7f, gapDp = 60f),
        Runner(skin = 1, heightDp = 58f, delayMs = 140L, travelMs = 4000L, groundOffsetDp = -2f, strideHz = 3.2f, phase = 1.3f, leanDeg = 8f, gapDp = 34f),
        Runner(skin = 0, heightDp = 62f, delayMs = 1220L, travelMs = 4400L, groundOffsetDp = 8f, strideHz = 2.8f, phase = 4.1f, leanDeg = 6f, gapDp = 40f),
        Runner(skin = 2, heightDp = 64f, delayMs = 300L, travelMs = 4500L, groundOffsetDp = 10f, strideHz = 2.9f, phase = 2.1f, leanDeg = 5f, gapDp = 70f),
        Runner(skin = 0, heightDp = 72f, delayMs = 0L, travelMs = 4300L, groundOffsetDp = 6f, strideHz = 2.7f, phase = 0.0f, leanDeg = 6f, gapDp = 0f),
        Runner(skin = 0, heightDp = 78f, delayMs = 760L, travelMs = 4600L, groundOffsetDp = 0f, strideHz = 2.5f, phase = 2.8f, leanDeg = 6f, gapDp = 20f)
    )

    private val totalDurationMs: Long = runners.maxOf { it.delayMs + it.travelMs }
    private val fadeOutMs = 350L

    private val sprites = arrayOfNulls<Bitmap>(3)
    private var spritesLoading = false
    private var startUptimeMs = 0L
    private var finished = false
    private var onFinished: Runnable? = null

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()

    init {
        isClickable = false
        isFocusable = false
        setWillNotDraw(false)
        loadSpritesAsync()
    }

    /** Starts the animation; [onFinished] is invoked on the UI thread after the last cat exits. */
    fun start(onFinished: Runnable? = null) {
        this.onFinished = onFinished
        finished = false
        startUptimeMs = SystemClock.uptimeMillis()
        if (isAttachedToWindow) postInvalidateOnAnimation()
    }

    private fun loadSpritesAsync() {
        if (spritesLoading) return
        spritesLoading = true
        val appCtx = context.applicationContext
        val targetMaxPx = dpf2(140f).roundToInt().coerceAtLeast(96)
        Utilities.globalQueue.postRunnable {
            val names = arrayOf("cats/cat_fat.png", "cats/cat_round.png", "cats/cat_sit.png")
            val loaded = arrayOfNulls<Bitmap>(3)
            for (i in names.indices) {
                try {
                    appCtx.assets.open(names[i]).use { stream ->
                        val rawBytes = stream.readBytes()
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                        var sample = 1
                        while (opts.outWidth / sample > targetMaxPx * 2 || opts.outHeight / sample > targetMaxPx * 2) {
                            sample *= 2
                        }
                        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                        loaded[i] = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    }
                } catch (e: Throwable) {
                    FileLog.e("MawOfficialCatsRunView load sprite ${names[i]}", e)
                }
            }
            post {
                for (i in 0..2) sprites[i] = loaded[i]
                spritesLoading = false
                if (!finished && visibility == VISIBLE) invalidate()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The view can be temporarily detached and reattached (e.g. another fragment/activity was opened
        // and closed on top of the chat). Resume the frame loop instead of staying frozen on the last frame.
        if (!finished) postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (sprites[0] == null && sprites[1] == null && sprites[2] == null) {
            if (!finished) postInvalidateOnAnimation()
            return
        }

        val now = SystemClock.uptimeMillis()
        if (startUptimeMs == 0L) startUptimeMs = now
        val t = (now - startUptimeMs).toFloat()

        if (t >= totalDurationMs) {
            if (!finished) {
                finished = true
                val cb = onFinished
                onFinished = null
                post { cb?.run() }
            }
            return
        }

        val fadeStart = (totalDurationMs - fadeOutMs).toFloat()
        val masterAlpha = if (t > fadeStart) {
            (1f - (t - fadeStart) / fadeOutMs.toFloat()).coerceIn(0f, 1f)
        } else {
            1f
        }

        val groundBaseY = h * 0.62f

        for (r in runners) {
            val local = t - r.delayMs
            if (local < 0f) continue
            val bmp = sprites[r.skin] ?: continue

            val q = (local / r.travelMs.toFloat()).coerceIn(0f, 1f)
            val ch = dpf2(r.heightDp)
            val aspect = bmp.width.toFloat() / max(1, bmp.height).toFloat()
            val cw = ch * aspect
            val gap = dpf2(r.gapDp)
            val startX = -cw - gap
            val endX = w + cw + gap
            val x = startX + (endX - startX) * q

            val stride = (t / 1000f) * r.strideHz * 2f * PI.toFloat() + r.phase
            val bob = abs(sin(stride))
            val hop = bob * ch * 0.085f
            val cy = groundBaseY + dpf2(r.groundOffsetDp) - ch * 0.5f - hop
            val tilt = r.leanDeg + sin(stride * 0.5f) * 3.5f

            bmpPaint.alpha = (255f * masterAlpha).roundToInt().coerceIn(0, 255)

            canvas.save()
            canvas.translate(x, cy)
            canvas.rotate(tilt)
            canvas.scale(1f - bob * 0.03f, 1f + bob * 0.045f)
            dst.set(-cw * 0.5f, -ch * 0.5f, cw * 0.5f, ch * 0.5f)
            canvas.drawBitmap(bmp, null, dst, bmpPaint)
            canvas.restore()
        }

        if (!finished) postInvalidateOnAnimation()
    }
}
