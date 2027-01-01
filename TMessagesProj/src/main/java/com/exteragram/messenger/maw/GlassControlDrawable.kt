package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable

/** Controls inside a bar or dialog share the parent surface's blurred content. */
internal class GlassControlDrawable(private val active: Boolean = false, radius: Float? = null) : GradientDrawable() {
    private val rect = RectF()

    init {
        if (radius == null) shape = OVAL else cornerRadius = radius
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rect.set(bounds)
    }

    override fun draw(canvas: Canvas) {
        val radius = if (shape == OVAL) rect.height() * .5f else cornerRadius
        MawGlass.paintGlassPill(canvas, rect, radius, opacity = alpha / 255f, active = active)
    }
}
