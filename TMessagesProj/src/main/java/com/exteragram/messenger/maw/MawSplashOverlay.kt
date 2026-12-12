package com.exteragram.messenger.maw

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import kotlin.math.max
import kotlin.math.sin

/**
 * 1:1 port of the animated MawGram Splash Screen from PC commit 7e2227b
 * (Telegram/SourceFiles/mainwidget.cpp).
 *
 * Exact visual layers:
 * - Glass blurred wallpaper + scrim / MD3E tonal surface / Theme windowBg
 * - Breathing ambient radial glow (118dp)
 * - Rotating 10-lobe scalloped MD3E halo (138dp, amp=0.085, 28 deg/sec)
 * - Original MawGram logo (96dp) with SilkyOut entry & breathing pulse
 * - Bold "MawGram" title (34dp) + sweeping glowing progress bar (184x5dp)
 * - 380ms EffectsIn fade-out with exitScale = 1 + 0.05 * (1 - fadeT)
 */
class MawSplashOverlay(context: Context) : View(context) {

    private var logoBitmap: Bitmap? = null
    private var startedMs: Long = 0L
    private var fadeT: Float = 1f
    private var fading = false
    private var removed = false
    private var fadeAnimator: ValueAnimator? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.04f
    }
    private val rect = Rect()
    private val rectF = RectF()
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
        try {
            logoBitmap = BitmapFactory.decodeResource(context.resources, R.drawable.mawgram_logo)
                ?: BitmapFactory.decodeResource(context.resources, R.drawable.mawgram_logo_256)
        } catch (_: Throwable) {
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startedMs = 0L
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        removed = true
        fadeAnimator?.removeAllListeners()
        fadeAnimator?.cancel()
        fadeAnimator = null
        super.onDetachedFromWindow()
    }

    fun dismissSmoothly() {
        if (fading || removed) return
        fading = true
        isClickable = false
        isFocusable = false
        fadeAnimator?.removeAllListeners()
        fadeAnimator?.cancel()
        fadeAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = MawMotion.duration(380L)
            interpolator = MawMotion.effectsInInterpolator()
            addUpdateListener { va ->
                fadeT = MawMotion.clamp01(va.animatedValue as Float)
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    post { removeSelf() }
                }
            })
            start()
        }
    }

    private fun removeSelf() {
        if (removed) return
        removed = true
        fadeAnimator?.removeAllListeners()
        fadeAnimator?.cancel()
        fadeAnimator = null
        val p = parent
        if (p is ViewGroup) {
            p.removeView(this)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || fadeT <= 0.001f) return

        val now = SystemClock.uptimeMillis()
        if (startedMs == 0L) {
            startedMs = now
        }
        val elapsedMs = now - startedMs
        if (!fading && elapsedMs >= 950L) {
            post { dismissSmoothly() }
        }

        val elapsedSec = elapsedMs / 1000.0
        val enterT = MawMotion.silkyOut((elapsedMs / 420.0).coerceIn(0.0, 1.0)).toFloat()
        val dark = MawGlass.isDarkTheme()
        val accent = MawGlass.accentColor()

        val layerAlpha = (fadeT * 255f).toInt().coerceIn(0, 255)
        val saveCount = if (layerAlpha < 255) {
            canvas.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), layerAlpha)
        } else {
            canvas.save()
        }

        rect.set(0, 0, w, h)
        when {
            MawGlass.enabled() -> {
                MawGlass.paintWallpaperSlice(canvas, this, rect, blurred = true)
                paint.shader = null
                paint.color = if (dark) Color.argb(175, 14, 14, 20) else Color.argb(185, 244, 244, 248)
                canvas.drawRect(rect, paint)
            }
            MawGlass.md3ExpressiveMode() -> {
                canvas.drawColor(MawPalette.current(dark).surface)
            }
            else -> {
                canvas.drawColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            }
        }

        val exitScale = if (fading) 1f + 0.05f * (1f - fadeT) else 1f
        val cx = w * 0.5f
        val cy = h * 0.46f
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(exitScale, exitScale)

        // 1. Soft ambient radial glow behind logo (118dp)
        run {
            val glowR = max(1f, dpf2(118f) * (0.94 + 0.06 * sin(elapsedSec * 2.8)).toFloat())
            val c0 = MawGlass.withAlphaF(accent, if (dark) 0.28f else 0.22f)
            paint.shader = RadialGradient(0f, 0f, glowR, c0, MawGlass.withAlpha(accent, 0), Shader.TileMode.CLAMP)
            canvas.drawCircle(0f, 0f, glowR, paint)
            paint.shader = null
        }

        // 2. Rotating 10-lobe MD3E scalloped halo (138dp)
        run {
            val haloSize = dpf2(138f) * (0.82f + 0.18f * enterT) * (0.98 + 0.02 * sin(elapsedSec * 3.1)).toFloat()
            rectF.set(-haloSize * 0.5f, -haloSize * 0.5f, haloSize * 0.5f, haloSize * 0.5f)
            paint.color = MawGlass.withAlphaF(accent, if (dark) 0.24f else 0.20f)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(rectF, 10, 0.085, elapsedSec * 28.0, path), paint)
        }

        // 3. MawGram Logo (96dp)
        logoBitmap?.let { bmp ->
            if (!bmp.isRecycled) {
                val logoSize = dpf2(96f) * (0.78f + 0.22f * enterT) * (0.985 + 0.015 * sin(elapsedSec * 3.1)).toFloat()
                rectF.set(-logoSize * 0.5f, -logoSize * 0.5f, logoSize * 0.5f, logoSize * 0.5f)
                canvas.drawBitmap(bmp, null, rectF, bmpPaint)
            }
        }

        // 4. Prominent MawGram title + sweeping glowing progress bar
        val titleY = dpf2(84f) + (1f - enterT) * dpf2(12f)
        val fgColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        titlePaint.textSize = dpf2(34f)
        titlePaint.color = MawGlass.withAlphaF(fgColor, enterT)
        val fm = titlePaint.fontMetrics
        val baseline = titleY + dpf2(24f) - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText("MawGram", 0f, baseline, titlePaint)

        val barW = dpf2(184f)
        val barH = dpf2(5f)
        val barY = titleY + dpf2(56f)
        rectF.set(-barW * 0.5f, barY, barW * 0.5f, barY + barH)
        paint.color = MawGlass.withAlphaF(fgColor, (if (dark) 0.14f else 0.12f) * enterT)
        canvas.drawRoundRect(rectF, barH * 0.5f, barH * 0.5f, paint)

        val cycle = (elapsedSec * 1.15) % 1.0
        val pillW = barW * 0.42f
        val pillX = -barW * 0.5f - pillW + (barW + pillW) * MawMotion.silkyOut(cycle).toFloat()
        canvas.save()
        path.reset()
        path.addRoundRect(rectF, barH * 0.5f, barH * 0.5f, Path.Direction.CW)
        canvas.clipPath(path)
        paint.color = MawGlass.withAlphaF(accent, enterT)
        canvas.drawRoundRect(RectF(pillX, barY, pillX + pillW, barY + barH), barH * 0.5f, barH * 0.5f, paint)
        canvas.restore()

        canvas.restore()
        canvas.restoreToCount(saveCount)

        if ((!fading || fadeT > 0.005f) && windowVisibility == View.VISIBLE) {
            postInvalidateOnAnimation()
        }
    }
}
