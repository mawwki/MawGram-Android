package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import org.telegram.messenger.AndroidUtilities

/** Name icon, optional full-colour decoration, then a separate Komaru medal. */
class MawBadgeRowDrawable @JvmOverloads constructor(
    private val icon: Drawable?,
    private val medal: Drawable?,
    private val side: Int,
    private val decoration: Drawable? = null
) : Drawable() {
    private val step = side + AndroidUtilities.dp(3f)
    private val width = side + (listOfNotNull(icon, decoration, medal).size - 1).coerceAtLeast(0) * step

    override fun getIntrinsicWidth() = width
    override fun getIntrinsicHeight() = side

    override fun draw(canvas: Canvas) {
        val box = bounds
        if (box.isEmpty) return
        val y = box.centerY() - side / 2
        icon?.let {
            it.setBounds(box.left, y, box.left + side, y + side)
            it.draw(canvas)
        }
        decoration?.let {
            val x = box.left + if (icon != null) step else 0
            it.setBounds(x, y, x + side, y + side)
            it.draw(canvas)
        }
        medal?.let {
            it.setBounds(box.right - side, y, box.right, y + side)
            it.draw(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        icon?.alpha = alpha
        decoration?.alpha = alpha
        medal?.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        icon?.colorFilter = colorFilter
        medal?.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
