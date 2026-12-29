package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Desktop PaintBadge geometry. The rim remains entirely inside its reserved Android slot. */
class MawGiftBadgeDrawable(
    private val bitmap: Bitmap,
    private val sizePx: Int,
    tier: String
) : Drawable() {
    private val palette = MawKomaru.of(tier)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val side = sizePx.coerceAtLeast(1).toFloat()
    private val center = side * .5f
    private val rim = maxOf(.9f, side * .075f)
    private val bg = RadialGradient(center, center, side * .55f,
        palette.badgeStart, palette.badgeEnd, Shader.TileMode.CLAMP)
    private val dst = RectF(side * .03f, side * .03f, side * .97f, side * .97f)
    private val clip = Path().apply { addCircle(center, center, side * .46f, Path.Direction.CW) }
    private var opacity = 255

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty || bitmap.isRecycled || opacity == 0) return
        val scale = minOf(b.width(), b.height()) / side
        canvas.save()
        canvas.translate(b.exactCenterX(), b.exactCenterY())
        canvas.scale(scale, scale)
        canvas.translate(-center, -center)
        paint.style = Paint.Style.FILL
        paint.alpha = opacity
        paint.shader = bg
        canvas.drawCircle(center, center, center, paint)
        paint.shader = null
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(bitmap, null, dst, paint)
        canvas.restore()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = rim
        paint.color = palette.rim
        paint.alpha = opacity * (palette.rim ushr 24) / 255
        canvas.drawCircle(center, center, center - rim * .5f, paint)
        canvas.restore()
    }

    override fun getAlpha(): Int = opacity

    override fun setAlpha(alpha: Int) {
        if (opacity == alpha) return
        opacity = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
