package com.exteragram.messenger.maw.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawMotion
import com.exteragram.messenger.maw.MawPalette
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.ui.ActionBar.ActionBar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Exact Material 3 Expressive + Liquid Glass UI controls matching PC MawGram screenshots 3, 4, 5:
 * - MawGlassRootFrame: continuous unified blurred glass background
 * - MawGlassCardBg: grouped glass rows (18dp outer / 4dp inner, 2dp gap, zero 1px border in MD3E)
 * - MawMd3ToggleView: exact MD3E pill toggle with thick outline (OFF), accent fill + spring squish thumb (ON)
 * - MawMd3SliderView: exact MD3E slider with thick active pill, 4dp vertical bar thumb with side gaps, right stop dot
 */
class MawGlassRootFrame(context: Context) : FrameLayout(context) {
    init {
        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        if (!MawGlass.paintUnifiedWindowBackground(canvas, this)) {
            val dark = MawGlass.isDarkTheme()
            val pal = MawPalette.compute(MawGlass.accentColor(), dark)
            canvas.drawColor(pal.surface)
        }
        super.onDraw(canvas)
    }
}

/** A scrolled display list still contains the previous window-to-card transform. */
internal class MawSettingsScrollView(context: Context) : ScrollView(context) {
    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (MawGlass.unifiedBackground() && MawGlass.blurStrength() > 0) {
            invalidateVisibleCards(this, t, t + height)
        }
    }

    private fun invalidateVisibleCards(parent: ViewGroup, top: Int, bottom: Int) {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child.visibility != VISIBLE || child.bottom <= top || child.top >= bottom) continue
            if (child.background is GlassCardDrawable) {
                child.invalidate()
            } else if (child is ViewGroup) {
                val offset = child.top - child.scrollY
                invalidateVisibleCards(child, top - offset, bottom - offset)
            }
        }
    }
}

/** A tile can have four different corner radii. Rebuild that path only when its bounds change. */
private class GlassCardDrawable(
    private val top: Float,
    private val bottom: Float = top,
    private val tint: Int = 0,
    private val sampleWallpaper: Boolean = true,
    private val tile: FloatArray? = null
) : GradientDrawable() {
    private val rect = RectF()
    private val path = if (tile != null) Path() else null
    private val fill = if (tile != null) Paint(Paint.ANTI_ALIAS_FLAG) else null

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
        if (path != null && tile != null) {
            path.rewind()
            path.addRoundRect(rect, tile, Path.Direction.CW)
        }
    }

    override fun draw(canvas: Canvas) {
        if (!MawGlass.enabled()) {
            super.draw(canvas)
            return
        }
        if (alpha == 0 || rect.isEmpty) return
        val host = if (sampleWallpaper) callback as? View else null
        val opacity = alpha / 255f
        if (path == null || fill == null) {
            MawGlass.paintGlassSectionCard(canvas, host, rect, top, bottom, opacity, tint)
        } else {
            if (host != null) MawGlass.paintGlassBackdrop(canvas, host, path, opacity)
            fill.color = MawGlass.glassPanelColor()
            fill.alpha = (fill.alpha * opacity).roundToInt()
            canvas.drawPath(path, fill)
            MawGlass.paintGlassRim(canvas, path, rect, opacity)
        }
    }
}

object MawGlassCards {
    const val POS_SINGLE = 0
    const val POS_TOP = 1
    const val POS_MIDDLE = 2
    const val POS_BOTTOM = 3

    fun cardFillColor(): Int {
        val style = MawGlass.styleSelection()
        return style.engine.card(style.settings, MawGlass.isDarkTheme())
    }

    fun applyHeader(bar: ActionBar?) {
        if (bar == null) return
        val color = MawGlass.accentSurfaceColorOr(cardFillColor(), MawGlass.isDarkTheme())
        bar.setBackgroundColor(color)
        if (MawGlass.enabled()) bar.background = panelDrawable(0f, color)
    }

    fun panelDrawable(radiusDp: Float, tint: Int = 0, sampleWallpaper: Boolean = true): GradientDrawable {
        val radius = dpf2(radiusDp)
        return GlassCardDrawable(radius, tint = tint, sampleWallpaper = sampleWallpaper).apply {
            cornerRadius = radius
            setColor(if (tint == 0) cardFillColor() else tint)
        }
    }

    fun tileDrawable(radii: FloatArray): GradientDrawable {
        val result = if (MawGlass.enabled()) GlassCardDrawable(0f, tile = radii) else GradientDrawable()
        result.cornerRadii = radii
        result.setColor(cardFillColor())
        return result
    }

    fun groupedDrawable(pos: Int): GradientDrawable {
        val outer = dpf2(max(MawGlass.cornerRadius(), 18).toFloat())
        val inner = dpf2(4f)
        val radii = when (pos) {
            POS_TOP -> floatArrayOf(outer, outer, outer, outer, inner, inner, inner, inner)
            POS_MIDDLE -> floatArrayOf(inner, inner, inner, inner, inner, inner, inner, inner)
            POS_BOTTOM -> floatArrayOf(inner, inner, inner, inner, outer, outer, outer, outer)
            else -> floatArrayOf(outer, outer, outer, outer, outer, outer, outer, outer)
        }
        val result = if (MawGlass.enabled()) GlassCardDrawable(radii[0], radii[4]) else GradientDrawable()
        result.cornerRadii = radii
        result.setColor(cardFillColor())
        return result
    }

    fun searchPillDrawable(): GradientDrawable {
        val style = MawGlass.styleSelection()
        val fill = style.engine.search(style.settings, MawGlass.isDarkTheme())
        if (style.engine.glass) return panelDrawable(22f, fill)
        return GradientDrawable().apply {
            cornerRadius = dpf2(22f)
            setColor(fill)
        }
    }
}

/**
 * Exact MD3E Toggle matching Screenshots 3 & 5:
 * - Size: 50dp x 28dp
 * - OFF: dark translucent track + 1.8dp muted outline + 16dp thumb
 * - ON: primary/accent fill + 22dp bright thumb + ExdSpring overshoot + squish
 */
class MawMd3ToggleView(context: Context) : View(context) {

    var isChecked: Boolean = false
        private set

    var onCheckedChanged: ((Boolean) -> Unit)? = null

    private var animProgress: Float = 0f
    private var animator: ValueAnimator? = null
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trackRect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(50f), dp(28f))
    }

    fun setChecked(checked: Boolean, animated: Boolean) {
        if (isChecked == checked && (!animated || animator == null)) {
            animProgress = if (checked) 1f else 0f
            invalidate()
            return
        }
        isChecked = checked
        animator?.cancel()
        val target = if (checked) 1f else 0f
        if (!animated || !MawMotion.enabled()) {
            animProgress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(animProgress, target).apply {
            duration = MawMotion.duration(280L)
            interpolator = MawMotion.spatialFastInterpolator()
            addUpdateListener { va ->
                animProgress = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun toggle(notify: Boolean = true) {
        MawBassSounds.play(MawBassSounds.Sound.SWITCH)
        setChecked(!isChecked, true)
        if (notify) onCheckedChanged?.invoke(isChecked)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val dark = MawGlass.isDarkTheme()
        val pal = MawPalette.compute(MawGlass.accentColor(), dark)
        val t = animProgress
        val c = MawMotion.clamp01(t)

        val r = h * 0.5f
        trackRect.set(dpf2(1f), dpf2(1f), w - dpf2(1f), h - dpf2(1f))

        val offTrack = if (dark) Color.argb(120, 42, 40, 48) else Color.argb(110, 215, 212, 224)
        val onTrack = if (MawGlass.baseMd3Mode()) MawGlass.accentColor() else pal.primary
        trackPaint.color = MawGlass.blendColors(offTrack, onTrack, c.toDouble())
        val glass = MawGlass.enabled()
        if (glass) {
            MawGlass.paintGlassPanel(canvas, null, trackRect, r, tintOverride = trackPaint.color)
        } else {
            canvas.drawRoundRect(trackRect, r, r, trackPaint)
        }

        // Crisp outline when OFF (fades out as switch turns ON, matching Screenshots 3 & 5)
        if (!glass && c < 0.98f) {
            outlinePaint.strokeWidth = dpf2(1.6f)
            val outlineColor = if (dark) Color.argb(135, 165, 160, 175) else Color.argb(150, 110, 105, 120)
            outlinePaint.color = MawGlass.withAlphaF(outlineColor, 1f - c)
            canvas.drawRoundRect(trackRect, r, r, outlinePaint)
        }

        // Thumb position with spring travel + subtle horizontal squish mid-flight
        val offR = h * 0.28f
        val onR = h * 0.39f
        val thumbR = offR + (onR - offR) * c
        val minCx = h * 0.5f
        val maxCx = w - h * 0.5f
        val cx = (minCx + (maxCx - minCx) * t).coerceIn(thumbR + dpf2(2f), w - thumbR - dpf2(2f))
        val cy = h * 0.5f

        val squish = 1f + 0.14f * (1f - kotlin.math.abs(2f * c - 1f))
        val rx = thumbR * squish
        val ry = thumbR / kotlin.math.sqrt(squish.toDouble()).toFloat()

        val offThumb = if (dark) Color.rgb(155, 150, 165) else Color.rgb(120, 115, 130)
        val onThumb = if (glass) pal.primary else if (dark) Color.rgb(245, 240, 248) else Color.WHITE
        thumbPaint.color = MawGlass.blendColors(offThumb, onThumb, c.toDouble())
        trackRect.set(cx - rx, cy - ry, cx + rx, cy + ry)
        canvas.drawRoundRect(trackRect, ry, ry, thumbPaint)
    }
}

/**
 * Exact Material 3 Expressive Slider matching Screenshots 3 & 5:
 * - Thick 14dp active rounded pill on the left
 * - Vertical bar thumb (4dp x 26dp) with clean 4dp gaps on both sides
 * - Translucent right track + 4dp stop dot at the right edge
 */
class MawMd3SliderView(context: Context) : View(context) {
    private fun horizontalInset() = dpf2(6f)

    var minValue: Int = 0
    var maxValue: Int = 100
    var value: Int = 50
        private set

    var onValueChanged: ((Int, Boolean) -> Unit)? = null
    var onDragFinished: ((Int) -> Unit)? = null

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private var dragging = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, dp(34f))
    }

    fun setRangeAndValue(minV: Int, maxV: Int, cur: Int) {
        minValue = minV
        maxValue = max(minV + 1, maxV)
        value = cur.coerceIn(minValue, maxValue)
        invalidate()
    }

    private fun updateFromX(x: Float, fromUser: Boolean) {
        val pad = horizontalInset()
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        val frac = ((x - pad) / usable).coerceIn(0f, 1f)
        val next = (minValue + frac * (maxValue - minValue)).roundToInt().coerceIn(minValue, maxValue)
        if (next != value) {
            value = next
            invalidate()
            onValueChanged?.invoke(value, fromUser)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                invalidate()
                updateFromX(event.x, true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) updateFromX(event.x, true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    invalidate()
                    updateFromX(event.x, true)
                    onDragFinished?.invoke(value)
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val dark = MawGlass.isDarkTheme()
        val pal = MawPalette.compute(MawGlass.accentColor(), dark)
        val accent = if (MawGlass.baseMd3Mode()) MawGlass.accentColor() else pal.primary

        val pad = horizontalInset()
        val trackH = dpf2(13f)
        val trackTop = (h - trackH) * 0.5f
        val trackBottom = trackTop + trackH
        val trackR = trackH * 0.5f

        val frac = ((value - minValue).toFloat() / (maxValue - minValue).toFloat()).coerceIn(0f, 1f)
        val thumbW = dpf2(4f)
        val thumbH = dpf2(26f)
        val gap = dpf2(5f)
        val thumbCx = pad + frac * (w - pad * 2f)

        // Left active track (ends gap px before vertical bar thumb)
        val leftEnd = thumbCx - thumbW * 0.5f - gap
        if (leftEnd > pad + dpf2(4f)) {
            activePaint.color = accent
            rect.set(pad, trackTop, leftEnd, trackBottom)
            canvas.drawRoundRect(rect, trackR, trackR, activePaint)
        }

        // Right inactive track (starts gap px after vertical bar thumb)
        val rightStart = thumbCx + thumbW * 0.5f + gap
        val rightEnd = w - pad
        if (rightEnd > rightStart + dpf2(4f)) {
            inactivePaint.color = if (dark) Color.argb(120, 68, 64, 74) else Color.argb(115, 195, 190, 205)
            rect.set(rightStart, trackTop, rightEnd, trackBottom)
            canvas.drawRoundRect(rect, trackR, trackR, inactivePaint)

            // Signature MD3E stop indicator dot at right end (Screenshots 3 & 5!)
            if (rightEnd - rightStart > dpf2(14f)) {
                thumbPaint.color = MawGlass.withAlphaF(accent, 0.85f)
                canvas.drawCircle(rightEnd - trackR, h * 0.5f, dpf2(2.2f), thumbPaint)
            }
        }

        // Signature MD3E vertical pill bar thumb
        thumbPaint.color = if (dark) MawGlass.blendColors(accent, Color.WHITE, 0.25) else accent
        val thumbTop = (h - thumbH) * 0.5f
        rect.set(thumbCx - thumbW * 0.5f, thumbTop, thumbCx + thumbW * 0.5f, thumbTop + thumbH)
        canvas.drawRoundRect(rect, thumbW * 0.5f, thumbW * 0.5f, thumbPaint)
    }
}
