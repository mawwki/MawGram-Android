package com.exteragram.messenger.maw.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawMotion
import com.exteragram.messenger.maw.MawPalette
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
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

object MawGlassCards {
    const val POS_SINGLE = 0
    const val POS_TOP = 1
    const val POS_MIDDLE = 2
    const val POS_BOTTOM = 3

    fun cardFillColor(): Int {
        val dark = MawGlass.isDarkTheme()
        val mode = MawGlass.currentStyleMode()
        return when (mode) {
            MawGlass.STYLE_MD3E -> MawPalette.compute(MawGlass.accentColor(), dark).surfaceContainerHigh
            MawGlass.STYLE_BASE_MD3 -> MawGlass.blendColors(
                if (dark) Color.rgb(26, 25, 32) else Color.rgb(245, 243, 250),
                MawGlass.accentColor(),
                if (dark) 0.10 else 0.06
            )
            MawGlass.STYLE_GLASS_MD3E -> {
                // The cards (and the bar of these screens) carry the text themselves: dense enough that what scrolls
                // under them never reads through
                val alpha = ((MawGlass.panelOpacity() / 100f) + 0.42f).coerceIn(0.62f, 0.88f)
                MawGlass.withAlphaF(
                    if (dark) Color.rgb(32, 30, 42) else Color.rgb(255, 253, 255),
                    alpha
                )
            }
            else -> if (dark) Color.rgb(30, 30, 36) else Color.WHITE
        }
    }

    /** MawGram: header bar of the MawGram settings screens — the accent-tinted chrome colour of the dialogs top bar. */
    fun headerColor(): Int {
        val dark = MawGlass.isDarkTheme()
        return MawGlass.accentSurfaceColorOr(cardFillColor(), dark)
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
        return GradientDrawable().apply {
            cornerRadii = radii
            setColor(cardFillColor())
            if (MawGlass.enabled() && MawGlass.borderEnabled()) {
                val dark = MawGlass.isDarkTheme()
                setStroke(1, if (dark) Color.argb(30, 255, 255, 255) else Color.argb(115, 255, 255, 255))
            }
        }
    }

    fun searchPillDrawable(): GradientDrawable {
        val dark = MawGlass.isDarkTheme()
        val fill = if (MawGlass.enabled()) {
            MawGlass.withAlphaF(if (dark) Color.rgb(30, 30, 38) else Color.rgb(255, 254, 255), if (dark) 0.54f else 0.76f)
        } else {
            MawPalette.compute(MawGlass.accentColor(), dark).surfaceContainerHigh
        }
        return GradientDrawable().apply {
            cornerRadius = dpf2(22f)
            setColor(fill)
            if (MawGlass.enabled() && MawGlass.borderEnabled()) {
                setStroke(1, if (dark) Color.argb(36, 255, 255, 255) else Color.argb(135, 255, 255, 255))
            }
        }
    }
}

/**
 * The soft accent "fog" under a MawGram header. It starts fully opaque in the header colour (so the bar and the fog
 * meet with no seam line), then dissolves downwards along an eased, blur-like curve: dense right under the bar,
 * thinning out slowly into a long tail. A few wide, soft clouds of the same colour sit at different spots so the
 * fog reaches deeper in some places than in others instead of looking like an even band.
 */
class MawHeaderFogView(context: Context) : View(context) {

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val cloudShaders = arrayOfNulls<Shader>(3)
    private var color = 0

    // x fraction, centre y fraction of the height, radius as a fraction of the width, peak alpha
    private val clouds = arrayOf(
        floatArrayOf(0.16f, 0.46f, 0.42f, 0.30f),
        floatArrayOf(0.56f, 0.58f, 0.50f, 0.24f),
        floatArrayOf(0.88f, 0.42f, 0.38f, 0.28f)
    )

    // eased falloff over the full height: opaque at the top, steepest around a third of the way down, long soft tail
    private val stops = floatArrayOf(0f, 0.10f, 0.20f, 0.32f, 0.45f, 0.58f, 0.72f, 0.86f, 1f)
    private val alphas = intArrayOf(255, 247, 225, 187, 137, 89, 47, 17, 0)

    init {
        isClickable = false
        isFocusable = false
    }

    fun setColor(color: Int) {
        if (this.color != color) {
            this.color = color
            rebuild()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        if (color == 0) {
            basePaint.shader = null
            return
        }
        val baseAlpha = Color.alpha(color)
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val colors = IntArray(stops.size) { i ->
            val a = (baseAlpha * alphas[i] / 255f).roundToInt().coerceIn(0, 255)
            Color.argb(a, r, g, b)
        }
        basePaint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, stops, Shader.TileMode.CLAMP)
        for (i in clouds.indices) {
            val c = clouds[i]
            val cx = w * c[0]
            val cy = h * c[1]
            val radius = max(dp(1f).toFloat(), w * c[2])
            val peak = (baseAlpha * c[3]).roundToInt().coerceIn(0, 255)
            val mid = (peak * 0.55f).roundToInt().coerceIn(0, 255)
            cloudShaders[i] = RadialGradient(
                cx, cy, radius,
                intArrayOf(Color.argb(peak, r, g, b), Color.argb(mid, r, g, b), Color.argb(0, r, g, b)),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (color == 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, basePaint)
        for (shader in cloudShaders) {
            if (shader == null) continue
            cloudPaint.shader = shader
            canvas.drawRect(0f, 0f, w, h, cloudPaint)
        }
    }
}

/**
 * Adds the accent fog under a MawGram settings header so the wallpaper and the cards scrolling under the bar dissolve
 * into it with a light blur instead of meeting it with a hard edge.
 * [bar] is the action bar laid inside the same root (null when the bar sits above the fragment view in the container).
 */
fun FrameLayout.addMawHeaderFade(bar: View? = null, heightPx: Int = dp(88f)) {
    val fade = MawHeaderFogView(context).apply {
        setColor(MawGlassCards.headerColor())
    }
    addView(fade, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, heightPx, Gravity.TOP))
    if (bar != null) {
        fade.translationY = bar.height.toFloat()
        bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val h = bottom - top
            if (h > 0 && (h != oldBottom - oldTop || top != oldTop)) {
                fade.translationY = h.toFloat()
            }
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
        canvas.drawRoundRect(trackRect, r, r, trackPaint)

        // Crisp outline when OFF (fades out as switch turns ON, matching Screenshots 3 & 5)
        if (c < 0.98f) {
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
        val onThumb = if (dark) Color.rgb(245, 240, 248) else Color.WHITE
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
        val pad = dpf2(8f)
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

        val pad = dpf2(6f)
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
