package com.exteragram.messenger.maw.style

import android.graphics.*
import android.view.View
import com.exteragram.messenger.maw.MawStudio
import com.exteragram.messenger.maw.MawBackdropAnchor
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

object Md3eStyleEngine : StyleEngine {
    override val id = 1
    override val material = true
    override val expressive = true
    private val storage = object : ThreadLocal<StyleCanvas>() {
        override fun initialValue() = StyleCanvas()
    }
    override fun colors(settings: StyleSettings, dark: Boolean): SparseIntArray {
        val accent = settings.accent
        val pal = MawPalette.compute(accent, dark)
        val map = TonalColors.build(settings, dark, pal.primary, true)
        for (key in intArrayOf(Theme.key_divider, Theme.key_chat_inBubbleShadow,
            Theme.key_chat_outBubbleShadow, Theme.key_chat_messagePanelShadow, Theme.key_windowBackgroundGrayShadow)) {
            map.put(key, Color.TRANSPARENT)
        }
        map.put(Theme.key_windowBackgroundGray, pal.surface)
        map.put(Theme.key_dialogBackgroundGray, pal.surface)
        map.put(Theme.key_windowBackgroundWhite, pal.surfaceContainerLow)
        map.put(Theme.key_dialogBackground, pal.surfaceContainerLow)
        map.put(Theme.key_actionBarDefault, pal.surfaceContainerLow)
        map.put(Theme.key_actionBarDefaultArchived, pal.surfaceContainerLow)
        map.put(Theme.key_dialogTopBackground, pal.surfaceContainerLow)
        map.put(Theme.key_actionBarDefaultSubmenuBackground, pal.surfaceContainer)
        map.put(Theme.key_chat_messagePanelBackground, pal.surfaceContainer)
        map.put(Theme.key_chat_inBubble, pal.surfaceContainerHigh)
        map.put(Theme.key_chat_inBubbleSelected, pal.surfaceContainerHighest)
        map.put(Theme.key_chat_outBubble, pal.primaryContainer)
        map.put(Theme.key_chat_outBubbleGradient1, pal.primaryContainer)
        map.put(Theme.key_chat_outBubbleGradient2, pal.primaryContainer)
        map.put(Theme.key_chat_outBubbleGradient3, pal.primaryContainer)
        map.put(Theme.key_chat_outBubbleSelected, MawGlass.blendColors(pal.primaryContainer, pal.primary, 0.32))
        val fg = if (dark) Color.rgb(235, 232, 238) else Color.rgb(28, 25, 32)
        map.put(Theme.key_actionBarDefaultTitle, fg)
        map.put(Theme.key_actionBarDefaultIcon, fg)
        map.put(Theme.key_windowBackgroundWhiteBlackText, fg)

        // Search results: rows in a light accent tint (a bit lighter than the accent plate), headers a step deeper
        map.put(Theme.key_maw_searchRow, pal.surfaceContainer)
        map.put(Theme.key_graySection, MawGlass.blendColors(pal.surfaceContainerHigh, accent, 0.10))
        return map
    }

    override fun surface(settings: StyleSettings, dark: Boolean, strength: Double): Int {
        val p = MawPalette.compute(settings.accent, dark)
        return blendColors(p.surface, p.surfaceContainer, .5 * strength)
    }

    override fun panel(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                       opacity: Float, tint: Int, border: Boolean) {
        val state = storage.get()!!
        val fill = state.fill
        val pal = MawPalette.compute(settings.accent, dark)
        val base = if (radius > 0f) pal.surfaceContainerHigh else pal.surfaceContainerLow
        fill.color = if (tint != 0) blendColors(base, tint, .35) else base
        val r = min(max(radius, AndroidUtilities.dpf2(20f)), min(rect.width(), rect.height()) * .5f)
        if (radius > 0f) canvas.drawRoundRect(rect, r, r, fill) else canvas.drawRect(rect, fill)
    }

    override fun pill(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                      tint: Int, opacity: Float, active: Boolean, border: Boolean) {
        val state = storage.get()!!
        val accent = if (tint != 0) tint else settings.accent
        val op = opacity.coerceIn(0f, 1f)
        val pal = MawPalette.compute(accent, dark)
        state.fill.color = withAlphaF(if (active) pal.primaryContainer else pal.surfaceContainerHighest,
            op * if (active) .96f else .72f)
        val r = min(max(radius, AndroidUtilities.dpf2(18f)), min(rect.width(), rect.height()) * .5f)
        canvas.drawRoundRect(rect, r, r, state.fill)
    }

    override fun bubble(canvas: Canvas, rect: RectF, tl: Float, tr: Float, bl: Float, br: Float,
                        settings: StyleSettings, dark: Boolean, outgoing: Boolean, selected: Boolean, base: Int) {
        val state = storage.get()!!
        val accent = settings.accent
        val pal = MawPalette.compute(accent, dark)
        val color = when {
            selected -> blendColors(pal.primaryContainer, pal.primary, .32)
            outgoing -> pal.primaryContainer
            else -> pal.surfaceContainerHigh
        }
        state.bubble(canvas, rect, tl, tr, bl, br, withAlpha(color, 255))
    }
    fun generateMd3eWallpaper(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap {
        val w = max(32, width)
        val h = max(32, height)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val pal = MawPalette.compute(accent, dark)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val maxDim = max(wf, hf)

        paint.shader = LinearGradient(
            0f, 0f, wf, hf,
            intArrayOf(
                pal.surface,
                blendColors(pal.surface, pal.surfaceContainerLow, 0.72),
                blendColors(pal.surface, pal.primaryContainer, if (dark) 0.16 else 0.14)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, wf, hf, paint)

        run {
            val c = withAlpha(pal.primaryContainer, if (dark) 64 else 82)
            paint.shader = RadialGradient(wf * 0.80f, hf * 0.24f, max(1f, maxDim * 0.48f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        run {
            val c = withAlpha(pal.secondaryContainer, if (dark) 54 else 70)
            paint.shader = RadialGradient(wf * 0.28f, hf * 0.78f, max(1f, maxDim * 0.44f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        return bmp
    }

    override fun backdrop(width: Int, height: Int, accent: Int, dark: Boolean) = generateMd3eWallpaper(width, height, accent, dark)
    override fun card(settings: StyleSettings, dark: Boolean) = MawPalette.compute(settings.accent, dark).surfaceContainerHigh
    override fun search(settings: StyleSettings, dark: Boolean) = card(settings, dark)
    override fun window(canvas: Canvas, view: View, selection: StyleSelection, dark: Boolean): Boolean {
        if (MawStudio.active()) {
            MawGlass.paintWallpaperSlice(canvas, view, storage.get()!!.rect.apply { set(0, 0, view.width, view.height) }, false)
            if (MawStudio.moving()) MawStudio.invalidateOnFrame(view)
        } else canvas.drawColor(MawPalette.compute(selection.settings.accent, dark).surface)
        return true
    }
}
