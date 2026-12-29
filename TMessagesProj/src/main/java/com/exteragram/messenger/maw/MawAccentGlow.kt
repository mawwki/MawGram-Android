package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader

/** One fixed gradient per tint. A breathing radius only transforms the canvas. */
internal class MawAccentGlow {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tint = 0

    fun paint(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        if (paint.shader == null || tint != color) {
            tint = color
            paint.shader = RadialGradient(0f, 0f, 1f, color, MawGlass.withAlpha(color, 0), Shader.TileMode.CLAMP)
        }
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.scale(radius, radius)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restoreToCount(save)
    }
}
