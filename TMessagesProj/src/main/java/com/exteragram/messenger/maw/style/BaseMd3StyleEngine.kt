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

object BaseMd3StyleEngine : StyleEngine {
    override val id = 2
    override val material = true
    private val storage = object : ThreadLocal<StyleCanvas>() {
        override fun initialValue() = StyleCanvas()
    }
    override fun colors(settings: StyleSettings, dark: Boolean): SparseIntArray {
        val accent = settings.accent
        val pal = MawPalette.compute(accent, dark)
        val map = TonalColors.build(settings, dark, accent, false)
        val baseSurf = MawGlass.blendColors(
            if (dark) Color.rgb(20, 19, 25) else Color.rgb(246, 244, 250),
            accent,
            if (dark) 0.11 else 0.07
        )
        val graySurf = MawGlass.blendColors(baseSurf, if (dark) Color.BLACK else Color.WHITE, 0.18)
        val panelSurf = MawGlass.blendColors(baseSurf, accent, 0.10)
        val inB = MawGlass.blendColors(if (dark) Color.rgb(28, 27, 34) else Color.rgb(248, 247, 252), accent, 0.08)
        val outB = MawGlass.blendColors(
            if (dark) Color.rgb(38, 34, 46) else Color.rgb(234, 228, 242),
            accent,
            if (dark) 0.38 else 0.30
        )
        map.put(Theme.key_windowBackgroundGray, graySurf)
        map.put(Theme.key_dialogBackgroundGray, graySurf)
        map.put(Theme.key_windowBackgroundWhite, baseSurf)
        map.put(Theme.key_dialogBackground, baseSurf)
        map.put(Theme.key_actionBarDefault, baseSurf)
        map.put(Theme.key_dialogTopBackground, baseSurf)
        map.put(Theme.key_chat_messagePanelBackground, panelSurf)
        map.put(Theme.key_actionBarDefaultSubmenuBackground, panelSurf)
        map.put(Theme.key_chat_inBubble, inB)
        map.put(Theme.key_chat_outBubble, outB)
        map.put(Theme.key_chat_outBubbleGradient1, outB)
        map.put(Theme.key_chat_outBubbleGradient2, outB)
        map.put(Theme.key_chat_outBubbleGradient3, outB)

        map.put(Theme.key_maw_searchRow, if (dark) MawGlass.blendColors(baseSurf, accent, 0.05) else MawGlass.blendColors(accent, Color.WHITE, 0.72))
        map.put(Theme.key_graySection, MawGlass.blendColors(graySurf, accent, 0.08))
        return map
    }

    override fun surface(settings: StyleSettings, dark: Boolean, strength: Double): Int =
        blendColors(settings.accent, if (dark) Color.BLACK else Color.WHITE, (if (dark) .40 else .58) * strength)

    override fun panel(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                       opacity: Float, tint: Int, border: Boolean) {
        val state = storage.get()!!
        val fill = state.fill
        val base = if (dark) Color.rgb(20, 19, 25) else Color.rgb(246, 244, 250)
        val color = blendColors(base, settings.accent, if (dark) .11 else .07)
        fill.color = color
        if (radius <= 0f) { canvas.drawRect(rect, fill); return }
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (border) {
            state.stroke.color = blendColors(color, settings.accent, .28)
            state.stroke.strokeWidth = AndroidUtilities.dpf2(.5f)
            val inset = state.stroke.strokeWidth * .5f
            state.inset.set(rect)
            state.inset.inset(inset, inset)
            canvas.drawRoundRect(state.inset, radius, radius, state.stroke)
        }
    }

    override fun pill(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                      tint: Int, opacity: Float, active: Boolean, border: Boolean) {
        val state = storage.get()!!
        val accent = if (tint != 0) tint else settings.accent
        val op = opacity.coerceIn(0f, 1f)
        val base = if (dark) Color.rgb(32, 30, 38) else Color.rgb(235, 232, 242)
        state.fill.color = withAlphaF(blendColors(base, accent, if (active) .36 else .14), op * if (active) .95f else .70f)
        canvas.drawRoundRect(rect, radius, radius, state.fill)
    }

    override fun bubble(canvas: Canvas, rect: RectF, tl: Float, tr: Float, bl: Float, br: Float,
                        settings: StyleSettings, dark: Boolean, outgoing: Boolean, selected: Boolean, base: Int) {
        val state = storage.get()!!
        val accent = settings.accent
        val color = when {
            selected -> blendColors(base, accent, .45)
            outgoing -> blendColors(if (dark) Color.rgb(38, 34, 46) else Color.rgb(234, 228, 242), accent, if (dark) .38 else .30)
            else -> blendColors(if (dark) Color.rgb(28, 27, 34) else Color.rgb(248, 247, 252), accent, .08)
        }
        state.bubble(canvas, rect, tl, tr, bl, br, withAlpha(color, 255))
    }
    override fun backdrop(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap =
        Bitmap.createBitmap(max(1, width), max(1, height), Bitmap.Config.ARGB_8888).apply {
            eraseColor(blendColors(if (dark) Color.rgb(20,19,25) else Color.rgb(246,244,250), accent, if (dark) .11 else .07))
        }
    override fun card(settings: StyleSettings, dark: Boolean) = blendColors(
        if (dark) Color.rgb(26,25,32) else Color.rgb(245,243,250), settings.accent, if (dark) .10 else .06)
    override fun search(settings: StyleSettings, dark: Boolean) = card(settings, dark)
    override fun window(canvas: Canvas, view: View, selection: StyleSelection, dark: Boolean) = false
}
