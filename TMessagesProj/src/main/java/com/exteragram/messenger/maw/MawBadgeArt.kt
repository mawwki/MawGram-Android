package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Shared palette / labels for the second-API gift tiers (silver, gold, diamond). */
object MawGiftTiers {
    @JvmStatic
    fun colorStart(tier: String?): Int = when (tier?.lowercase()) {
        "gold" -> 0xFFFFE58A.toInt()
        "diamond" -> 0xFFB3F0FF.toInt()
        else -> 0xFFF2F4F8.toInt()
    }

    @JvmStatic
    fun colorEnd(tier: String?): Int = when (tier?.lowercase()) {
        "gold" -> 0xFFE2A321.toInt()
        "diamond" -> 0xFF3A9CFF.toInt()
        else -> 0xFF9AA4B5.toInt()
    }

    @JvmStatic
    fun ribbon(tier: String?): Int = when (tier?.lowercase()) {
        "gold" -> 0xFFB87912.toInt()
        "diamond" -> 0xFF1F6FD0.toInt()
        else -> 0xFF6E788A.toInt()
    }

    /** Human-readable tier name shown in the gift details dialog. */
    @JvmStatic
    fun title(tier: String?): String = when (tier?.lowercase()) {
        "gold" -> "Золотой подарок"
        "diamond" -> "Алмазный подарок"
        else -> "Серебряный подарок"
    }

    /** Short tier name that fits on the narrow gift card in the Gifts tab. */
    @JvmStatic
    fun shortTitle(tier: String?): String = when (tier?.lowercase()) {
        "gold" -> "Золотой"
        "diamond" -> "Алмазный"
        else -> "Серебряный"
    }
}

/**
 * Built-in vector-style badges for the second API (MawGram Control):
 * - [MawGiftTierDrawable] — gift badge for a tier issued through the second API;
 * - [MawProhibitionDrawable] — red crossed-out circle shown after a banned user's name.
 *
 * Both are plain [Drawable]s that scale to their bounds, so no external asset is needed.
 */
class MawGiftTierDrawable(tier: String, private val sizePx: Int) : Drawable() {

    private val normalizedTier = tier.lowercase()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val colors: IntArray = intArrayOf(
        MawGiftTiers.colorStart(normalizedTier), MawGiftTiers.colorEnd(normalizedTier)
    )
    private val ribbonColor: Int = MawGiftTiers.ribbon(normalizedTier)

    private var medal: LinearGradient? = null

    override fun onBoundsChange(b: android.graphics.Rect) {
        super.onBoundsChange(b)
        if (b.isEmpty) return
        val s = minOf(b.width(), b.height()).toFloat()
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        medal = LinearGradient(
            cx - s * 0.4f, cy - s * 0.4f, cx + s * 0.4f, cy + s * 0.4f,
            colors[0], colors[1], Shader.TileMode.CLAMP
        )
    }

    override fun getIntrinsicWidth(): Int = sizePx

    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = minOf(b.width(), b.height()).toFloat()
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()

        // Outer white rim + gradient medal circle.
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, s * 0.48f, paint)

        paint.shader = medal
        canvas.drawCircle(cx, cy, s * 0.43f, paint)
        paint.shader = null

        // Gift box (white) with tier-coloured ribbon and bow.
        paint.color = Color.WHITE
        val boxW = s * 0.42f
        val boxH = s * 0.27f
        val boxTop = cy - s * 0.02f
        val boxLeft = cx - boxW / 2f
        rect.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
        canvas.drawRoundRect(rect, s * 0.05f, s * 0.05f, paint)

        val lidW = s * 0.50f
        val lidH = s * 0.11f
        val lidTop = boxTop - lidH + s * 0.015f
        val lidLeft = cx - lidW / 2f
        rect.set(lidLeft, lidTop, lidLeft + lidW, lidTop + lidH)
        canvas.drawRoundRect(rect, s * 0.04f, s * 0.04f, paint)

        paint.color = ribbonColor
        val ribbonW = s * 0.075f
        rect.set(cx - ribbonW / 2f, lidTop, cx + ribbonW / 2f, boxTop + boxH)
        canvas.drawRect(rect, paint)

        // Bow: two loops above the lid.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s * 0.055f
        paint.strokeCap = Paint.Cap.ROUND
        val loopR = s * 0.075f
        val loopY = lidTop - loopR * 0.55f
        canvas.drawCircle(cx - loopR * 1.05f, loopY, loopR, paint)
        canvas.drawCircle(cx + loopR * 1.05f, loopY, loopR, paint)
        paint.style = Paint.Style.FILL
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Red ring with a diagonal slash — the "banned" mark shown after a user's name. */
class MawProhibitionDrawable(private val sizePx: Int) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFFFF3B30.toInt()
    }

    override fun getIntrinsicWidth(): Int = sizePx

    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val s = minOf(b.width(), b.height()).toFloat()
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val radius = s * 0.40f
        paint.strokeWidth = s * 0.14f
        canvas.drawCircle(cx, cy, radius, paint)
        val d = radius * 0.68f
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
