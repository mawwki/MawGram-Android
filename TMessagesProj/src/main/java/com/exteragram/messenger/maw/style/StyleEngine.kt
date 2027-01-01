package com.exteragram.messenger.maw.style

import android.graphics.Bitmap
import android.view.View
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.SparseIntArray
import com.exteragram.messenger.maw.MawAvatarShapes

/** One immutable input set per style revision; providers never consult another style's flags. */
data class StyleSettings(
    val accent: Int,
    val panelOpacity: Int,
    val bubbleOpacity: Int,
    val border: Boolean,
    val unified: Boolean,
    val radius: Int,
    val blur: Int
)

data class BackdropSettings(val shape: Int, val accentTint: Boolean, val figures: Boolean, val gradient: Boolean,
    val gradientStart: Int, val gradientEnd: Int, val gradientAngle: Int, val expressive: Boolean)

data class StyleSelection(val revision: Int, val engine: StyleEngine, val settings: StyleSettings, val backdrop: BackdropSettings)

interface StyleEngine {
    val id: Int
    val material: Boolean
    val glass: Boolean get() = false
    val expressive: Boolean get() = false
    fun window(canvas: Canvas, view: View, selection: StyleSelection, dark: Boolean): Boolean
    fun backdrop(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap
    fun card(settings: StyleSettings, dark: Boolean): Int
    fun search(settings: StyleSettings, dark: Boolean): Int
    fun colors(settings: StyleSettings, dark: Boolean): SparseIntArray
    fun surface(settings: StyleSettings, dark: Boolean, strength: Double): Int
    fun panel(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
              opacity: Float, tint: Int, border: Boolean)
    fun pill(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
             tint: Int, opacity: Float, active: Boolean, border: Boolean)
    fun bubble(canvas: Canvas, rect: RectF, tl: Float, tr: Float, bl: Float, br: Float,
               settings: StyleSettings, dark: Boolean, outgoing: Boolean, selected: Boolean, base: Int)
}

/** Drawing storage only. Each independent provider owns its own thread-local instance. */
internal class StyleCanvas {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    val path = Path()
    val rect = android.graphics.Rect()
    val inset = RectF()
    val radii = FloatArray(8)

    fun bubble(canvas: Canvas, rect: RectF, tl: Float, tr: Float, bl: Float, br: Float, color: Int) {
        MawAvatarShapes.roundedCornerPath(rect, tl, tr, br, bl, path)
        fill.color = color
        canvas.drawPath(path, fill)
    }
}

object StyleEngines {
    fun forMode(mode: Int): StyleEngine = when (mode) {
        1 -> Md3eStyleEngine
        2 -> BaseMd3StyleEngine
        3 -> TelegramStyleEngine
        else -> GlassStyleEngine
    }

    fun mode(glass: Boolean, material: Boolean, base: Boolean): Int = when {
        glass -> 0
        !material -> 3
        base -> 2
        else -> 1
    }
}
