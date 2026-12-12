package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 1:1 port of Liquid Glass & MD3E Call Window background from PC commit 7e2227b
 * (Telegram/SourceFiles/calls/calls_panel.cpp).
 */
class MawCallGlassOverlayView(context: Context) : View(context) {

    private val rect = Rect()
    private val rectF = RectF()
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var videoActive = false

    fun setVideoActive(active: Boolean) {
        if (videoActive != active) {
            videoActive = active
            visibility = if (active || !shouldDraw()) GONE else VISIBLE
            invalidate()
        }
    }

    private fun shouldDraw(): Boolean = MawGlass.enabled() || MawGlass.md3ExpressiveMode()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        visibility = if (!videoActive && shouldDraw()) VISIBLE else GONE
    }

    override fun onDraw(canvas: Canvas) {
        if (videoActive || !shouldDraw()) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val dark = MawGlass.isDarkTheme()
        val accent = MawGlass.accentColor()
        rect.set(0, 0, w, h)
        rectF.set(0f, 0f, w.toFloat(), h.toFloat())

        if (MawGlass.md3ExpressiveMode()) {
            val pal = MawPalette.current(dark)
            canvas.drawColor(pal.surface)
            MawGlass.paintMd3eDecorations(canvas, rectF, subtle = false)
        } else {
            // Liquid Glass call backdrop: blurred wallpaper + translucent glass scrim + breathing accent glow
            MawGlass.paintWallpaperSlice(canvas, this, rect, blurred = true)
            scrimPaint.color = if (dark) Color.argb(148, 14, 14, 22) else Color.argb(156, 240, 240, 248)
            canvas.drawRect(rectF, scrimPaint)

            val t = (SystemClock.uptimeMillis() % 60000L) / 1000.0
            val pulse = (0.94 + 0.06 * sin(t * 2.1)).toFloat()
            val radius = max(1f, min(w, h) * 0.52f * pulse)
            val glowColor = MawGlass.withAlphaF(accent, if (dark) 0.30f else 0.24f)
            glowPaint.shader = RadialGradient(
                w * 0.5f,
                h * 0.36f,
                radius,
                glowColor,
                MawGlass.withAlpha(accent, 0),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(w * 0.5f, h * 0.36f, radius, glowPaint)

            // Frosted bottom control dock pill
            val dockMargin = w * 0.06f
            val dockH = h * 0.16f
            val dockRect = RectF(dockMargin, h - dockH - dockMargin * 0.8f, w - dockMargin, h - dockMargin * 0.8f)
            MawGlass.paintGlassPanel(
                canvas,
                this,
                dockRect,
                MawGlass.cornerRadiusPx() * 1.4f,
                tintOpacity = if (dark) 0.38f else 0.48f,
                withBorder = true
            )
        }

        // Without the window visibility check this repainted 30 times a second for as long as the animation
        // setting was on - including while the app sat in the background during a call
        if (MawMotion.enabled() && windowVisibility == View.VISIBLE) {
            postInvalidateDelayed(33L)
        }
    }
}
