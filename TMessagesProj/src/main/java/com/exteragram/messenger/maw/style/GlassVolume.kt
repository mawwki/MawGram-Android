package com.exteragram.messenger.maw.style

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import org.telegram.messenger.AndroidUtilities
import kotlin.math.min
import kotlin.math.roundToInt

/** One inner specular stroke. It never shades or adds opacity to the centre of a surface. */
object GlassVolume {
    private class Rim {
        val matrix = Matrix()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        val inset = RectF()
        val night = gradient(0x78ffffff, 0x10ffffff)
        val day = gradient(0xc4ffffff.toInt(), 0x24585268)

        private fun gradient(start: Int, end: Int) =
            LinearGradient(0f, 0f, 1f, 1f, start, end, Shader.TileMode.CLAMP)

        fun prepare(left: Float, top: Float, width: Float, height: Float, dark: Boolean, alpha: Float) {
            // Normalize both axes so even a very wide bar keeps a highlight along the top and left.
            val gradient = if (dark) night else day
            matrix.setScale(width, height)
            matrix.postTranslate(left, top)
            gradient.setLocalMatrix(matrix)
            paint.shader = gradient
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
        }
    }

    private val storage = object : ThreadLocal<Rim>() {
        override fun initialValue() = Rim()
    }

    fun trim() = storage.remove()

    /** Legacy controls may also pass transparent states or photo scrims. */
    fun volumeShadingApplies(fillColor: Int, dark: Boolean): Boolean {
        val a = Color.alpha(fillColor)
        if (a < 32) return false
        val lum = Color.red(fillColor) * .299f + Color.green(fillColor) * .587f + Color.blue(fillColor) * .114f
        return if (dark) lum < 170f else lum > 150f || a > 200
    }

    fun rim(canvas: Canvas, rect: RectF, radius: Float, dark: Boolean, alpha: Float) {
        if (rect.isEmpty || alpha <= 0f) return
        val state = storage.get()!!
        state.prepare(rect.left, rect.top, rect.width(), rect.height(), dark, alpha)
        val width = min(AndroidUtilities.dpf2(1f), min(rect.width(), rect.height()) * .5f)
        state.paint.strokeWidth = width
        val half = width * .5f
        state.inset.set(rect)
        state.inset.inset(half, half)
        val inner = (radius - half).coerceAtLeast(0f)
        canvas.drawRoundRect(state.inset, inner, inner, state.paint)
    }

    fun rim(canvas: Canvas, path: Path, left: Float, top: Float, right: Float, bottom: Float,
            dark: Boolean, alpha: Float) {
        if (alpha <= 0f || right <= left || bottom <= top || path.isEmpty) return
        val state = storage.get()!!
        state.prepare(left, top, right - left, bottom - top, dark, alpha)
        // Clipping the outside half preserves tails, unequal corner radii and the caller's exact path.
        state.paint.strokeWidth = AndroidUtilities.dpf2(2f)
        val save = canvas.save()
        canvas.clipPath(path)
        canvas.drawPath(path, state.paint)
        canvas.restoreToCount(save)
    }
}
