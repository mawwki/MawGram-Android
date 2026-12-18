package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * Horizontal row of name badges: the MawGift badge on the left and the role/platform icon
 * (Android / Windows / crown) on the right, right next to the name. The gift badge never
 * replaces or overlaps the role icon.
 */
class MawBadgeRowDrawable(
    private val giftBadge: Drawable?,
    private val roleIcon: Drawable?,
    private val gapPx: Int
) : Drawable() {

    private val giftW = giftBadge?.intrinsicWidth ?: 0
    private val giftH = giftBadge?.intrinsicHeight ?: 0
    private val roleW = roleIcon?.intrinsicWidth ?: 0
    private val roleH = roleIcon?.intrinsicHeight ?: 0
    private val gap = if (giftBadge != null && roleIcon != null) gapPx else 0

    override fun getIntrinsicWidth(): Int = giftW + gap + roleW

    override fun getIntrinsicHeight(): Int = maxOf(giftH, roleH)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val cy = b.exactCenterY()
        var x = b.left
        giftBadge?.let {
            val y = (cy - giftH / 2f).toInt()
            it.setBounds(x, y, x + giftW, y + giftH)
            it.draw(canvas)
            x += giftW + gap
        }
        roleIcon?.let {
            val y = (cy - roleH / 2f).toInt()
            it.setBounds(x, y, x + roleW, y + roleH)
            it.draw(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        giftBadge?.alpha = alpha
        roleIcon?.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        giftBadge?.colorFilter = colorFilter
        roleIcon?.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
