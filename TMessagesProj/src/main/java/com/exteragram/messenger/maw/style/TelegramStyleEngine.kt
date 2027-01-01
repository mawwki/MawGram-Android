package com.exteragram.messenger.maw.style

import android.graphics.*
import android.view.View
import com.exteragram.messenger.maw.MawStudio
import com.exteragram.messenger.maw.MawBackdropAnchor
import com.exteragram.messenger.maw.MawFrameClock
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.util.SparseIntArray
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawGlass.blendColors
import com.exteragram.messenger.maw.MawGlass.withAlpha
import com.exteragram.messenger.maw.MawGlass.withAlphaF
import com.exteragram.messenger.maw.MawPalette
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme
import kotlin.math.max
import kotlin.math.min


/** Stock theme owns its own colors; MawGram never contributes translucent glass in this mode. */
object TelegramStyleEngine : StyleEngine {
    override val id = 3
    override val material = false
    private val storage = object : ThreadLocal<StyleCanvas>() {
        override fun initialValue() = StyleCanvas()
    }
    override fun colors(settings: StyleSettings, dark: Boolean) = SparseIntArray(0)
    override fun surface(settings: StyleSettings, dark: Boolean, strength: Double) = 0
    override fun panel(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                       opacity: Float, tint: Int, border: Boolean) {
        val state = storage.get()!!
        state.fill.color = if (tint != 0) tint else Theme.getColor(Theme.key_dialogBackground)
        canvas.drawRoundRect(rect, radius, radius, state.fill)
    }
    override fun pill(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                      tint: Int, opacity: Float, active: Boolean, border: Boolean) {
        val state = storage.get()!!
        state.fill.color = withAlphaF(Theme.getColor(if (active) Theme.key_listSelector else Theme.key_dialogBackground), opacity)
        canvas.drawRoundRect(rect, radius, radius, state.fill)
    }
    override fun bubble(canvas: Canvas, rect: RectF, tl: Float, tr: Float, bl: Float, br: Float,
                        settings: StyleSettings, dark: Boolean, outgoing: Boolean, selected: Boolean, base: Int) {
        storage.get()!!.bubble(canvas, rect, tl, tr, bl, br, base)
    }
    override fun backdrop(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap =
        Bitmap.createBitmap(maxOf(1, width), maxOf(1, height), Bitmap.Config.ARGB_8888).apply {
            eraseColor(Theme.getColor(Theme.key_windowBackgroundGray))
        }
    override fun card(settings: StyleSettings, dark: Boolean) = Theme.getColor(Theme.key_windowBackgroundWhite)
    override fun search(settings: StyleSettings, dark: Boolean) = Theme.getColor(Theme.key_actionBarDefaultSearch)
    override fun window(canvas: Canvas, view: View, selection: StyleSelection, dark: Boolean) = false
}
