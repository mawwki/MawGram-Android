package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.R
import kotlin.math.min

/** MawGram logo inside a red prohibition sign (ring + diagonal slash), used by the ban screens. */
class MawBanLogoView(context: Context, private val sizeDp: Float = 104f) : View(context) {
    private val logo: Bitmap? = try {
        BitmapFactory.decodeResource(context.resources, R.drawable.mawgram_logo_256)
    } catch (_: Throwable) {
        null
    }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val clipPath = Path()
    private val dst = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = AndroidUtilities.dp(sizeDp)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val stroke = AndroidUtilities.dp(5f).toFloat()
        val logoRadius = min(width, height) / 2f - stroke

        // Logo clipped to a circle.
        canvas.save()
        clipPath.reset()
        clipPath.addCircle(cx, cy, logoRadius, Path.Direction.CW)
        canvas.clipPath(clipPath)
        dst.set(cx - logoRadius, cy - logoRadius, cx + logoRadius, cy + logoRadius)
        if (logo != null) {
            canvas.drawBitmap(logo, null, dst, bmpPaint)
        } else {
            canvas.drawColor(MawGlass.accentColor())
        }
        canvas.restore()

        // Red prohibition ring around the logo.
        val ringRadius = logoRadius + stroke * 0.5f
        ringPaint.strokeWidth = stroke
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)

        // Diagonal red slash (top-left -> bottom-right).
        ringPaint.strokeWidth = AndroidUtilities.dp(6f).toFloat()
        val d = ringRadius * 0.70710678f
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, ringPaint)
    }
}
