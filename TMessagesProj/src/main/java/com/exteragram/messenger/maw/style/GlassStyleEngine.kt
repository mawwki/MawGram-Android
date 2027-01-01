package com.exteragram.messenger.maw.style

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.util.SparseIntArray
import android.view.View
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawGlass.blendColors
import com.exteragram.messenger.maw.MawGlass.withAlpha
import com.exteragram.messenger.maw.MawGlass.withAlphaF
import com.exteragram.messenger.maw.MawPalette
import com.exteragram.messenger.maw.MawStudio
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme
import kotlin.math.min
import kotlin.math.roundToInt

object GlassStyleEngine : StyleEngine {
    override val id = 0
    override val material = true
    override val glass = true
    private val storage = object : ThreadLocal<StyleCanvas>() {
        override fun initialValue() = StyleCanvas()
    }

    // The first and last representable 8-bit samples strictly within 14%..32%.
    private const val MIN_TINT = 36f / 255f
    private const val MAX_TINT = 81f / 255f

    // Preserve the full travel of the existing preference sliders and imported presets.
    private fun tint(position: Float) = MIN_TINT + (MAX_TINT - MIN_TINT) * position.coerceIn(0f, 1f)
    // Report the actual 8-bit fill used on the canvas, preserving the stored slider position.
    fun tintPercent(position: Float): Int = ((tint(position) * 255f).roundToInt() * 100f / 255f).roundToInt()
    fun panelAlpha(settings: StyleSettings) = tint((settings.panelOpacity - 15) / 70f)

    private fun panelTint(settings: StyleSettings, dark: Boolean) =
        if (dark) blendColors(Color.rgb(24, 24, 30), settings.accent, .08)
        else blendColors(Color.rgb(254, 253, 255), settings.accent, .04)

    override fun card(settings: StyleSettings, dark: Boolean) =
        withAlphaF(panelTint(settings, dark), panelAlpha(settings))

    override fun search(settings: StyleSettings, dark: Boolean) =
        withAlphaF(blendColors(panelTint(settings, dark), settings.accent, .12), panelAlpha(settings))

    fun bubbleColor(settings: StyleSettings, dark: Boolean, outgoing: Boolean, selected: Boolean): Int {
        // Keep the glass neutral; saturated container colours make dark outgoing
        // messages burgundy when composed over an already coloured wallpaper.
        val color = blendColors(panelTint(settings, dark), settings.accent,
            if (selected) .14 else if (outgoing) .06 else 0.0)
        val position = (settings.bubbleOpacity - 20) / 75f
        val weight = when {
            selected -> .30f
            outgoing -> .15f
            else -> 0f
        }
        return withAlphaF(color, tint(position + weight * (1f - position)))
    }

    override fun colors(settings: StyleSettings, dark: Boolean): SparseIntArray {
        val accent = settings.accent
        val pal = MawPalette.compute(accent, dark)
        val map = TonalColors.build(settings, dark, pal.primary, true)
        map.put(Theme.key_divider, if (dark) Color.argb(26, 255, 255, 255) else Color.argb(28, 0, 0, 0))
        map.put(Theme.key_windowBackgroundGrayShadow, Color.TRANSPARENT)
        map.put(Theme.key_chat_messagePanelShadow, Color.TRANSPARENT)
        // Navigation owns the opaque floor. The glass layers above it own the blurred sample and tint.
        val solidBg = if (dark) blendColors(Color.rgb(18, 18, 23), accent, .06) else blendColors(Color.rgb(242, 242, 247), accent, .04)
        val solidCard = if (dark) blendColors(Color.rgb(28, 28, 35), accent, .07) else Color.WHITE
        map.put(Theme.key_windowBackgroundGray, solidBg)
        map.put(Theme.key_dialogBackgroundGray, solidBg)
        map.put(Theme.key_windowBackgroundWhite, solidCard)
        map.put(Theme.key_dialogBackground, solidCard)
        val panel = card(settings, dark)
        map.put(Theme.key_actionBarDefault, panel)
        map.put(Theme.key_actionBarDefaultArchived, panel)
        map.put(Theme.key_dialogTopBackground, panel)
        map.put(Theme.key_actionBarDefaultSubmenuBackground, panel)
        map.put(Theme.key_chat_messagePanelBackground, panel)
        map.put(Theme.key_maw_searchRow, search(settings, dark))
        map.put(Theme.key_graySection, withAlphaF(pal.surfaceContainerHigh, panelAlpha(settings)))
        map.put(Theme.key_maw_hintSurface, panel)

        val outBubble = bubbleColor(settings, dark, true, false)
        map.put(Theme.key_chat_inBubble, bubbleColor(settings, dark, false, false))
        map.put(Theme.key_chat_inBubbleSelected, bubbleColor(settings, dark, false, true))
        map.put(Theme.key_chat_outBubble, outBubble)
        map.put(Theme.key_chat_outBubbleGradient1, outBubble)
        map.put(Theme.key_chat_outBubbleGradient2, outBubble)
        map.put(Theme.key_chat_outBubbleGradient3, outBubble)
        map.put(Theme.key_chat_outBubbleSelected, bubbleColor(settings, dark, true, true))
        // The specular rim follows the real bubble path. A second tinted shadow would fill its centre.
        map.put(Theme.key_chat_inBubbleShadow, Color.TRANSPARENT)
        map.put(Theme.key_chat_outBubbleShadow, Color.TRANSPARENT)

        val fg = if (dark) Color.WHITE else Color.rgb(21, 19, 26)
        map.put(Theme.key_actionBarDefaultTitle, fg)
        map.put(Theme.key_actionBarDefaultIcon, fg)
        map.put(Theme.key_windowBackgroundWhiteBlackText, fg)
        map.put(Theme.key_chat_messageTextIn, fg)
        map.put(Theme.key_chat_botButtonText, fg)
        map.put(Theme.key_chat_compact_botButtonText, fg)
        map.put(Theme.key_chat_messageTextOut, fg)
        map.put(Theme.key_chat_outTimeText, withAlpha(fg, 210))
        map.put(Theme.key_chat_outSentCheck, withAlpha(fg, 220))
        map.put(Theme.key_chat_outSentCheckRead, withAlpha(fg, 235))
        map.put(Theme.key_chat_inTimeText, withAlpha(fg, 210))
        return map
    }

    override fun surface(settings: StyleSettings, dark: Boolean, strength: Double): Int {
        val p = MawPalette.compute(settings.accent, dark)
        return blendColors(p.surface, p.surfaceContainer, .5 * strength)
    }

    private fun rounded(canvas: Canvas, rect: RectF, radius: Float, color: Int, border: Boolean,
                        dark: Boolean, alpha: Float) {
        if (rect.isEmpty || alpha <= 0f) return
        val state = storage.get()!!
        val r = radius.coerceIn(0f, min(rect.width(), rect.height()) * .5f)
        state.fill.color = color
        canvas.drawRoundRect(rect, r, r, state.fill)
        if (border) GlassVolume.rim(canvas, rect, r, dark, alpha)
    }

    override fun panel(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                       opacity: Float, tint: Int, border: Boolean) {
        val alpha = if (opacity < 0f) panelAlpha(settings) else opacity.coerceIn(MIN_TINT, MAX_TINT)
        val color = withAlphaF(if (tint != 0) tint else panelTint(settings, dark), alpha)
        rounded(canvas, rect, radius, color, border && settings.border, dark, 1f)
    }

    override fun pill(canvas: Canvas, rect: RectF, radius: Float, settings: StyleSettings, dark: Boolean,
                      tint: Int, opacity: Float, active: Boolean, border: Boolean) {
        val accent = if (tint != 0) tint else settings.accent
        val pos = (settings.panelOpacity - 15) / 70f
        val base = if (active) MawPalette.compute(accent, dark).primaryContainer else panelTint(settings, dark)
        val alpha = opacity.coerceIn(0f, 1f)
        val color = withAlphaF(base, tint(if (active) .35f + .65f * pos else .65f * pos) * alpha)
        rounded(canvas, rect, radius, color, border && settings.border, dark, alpha)
    }

    override fun bubble(canvas: Canvas, rect: RectF, tl: Float, tr: Float, bl: Float, br: Float,
                        settings: StyleSettings, dark: Boolean, outgoing: Boolean, selected: Boolean, base: Int) {
        if (rect.isEmpty) return
        val state = storage.get()!!
        state.bubble(canvas, rect, tl, tr, bl, br, bubbleColor(settings, dark, outgoing, selected))
        if (settings.border) GlassVolume.rim(canvas, state.path, rect.left, rect.top, rect.right, rect.bottom, dark, 1f)
    }

    fun section(canvas: Canvas, rect: RectF, topRadius: Float, bottomRadius: Float, alpha: Float,
                settings: StyleSettings, dark: Boolean) =
        section(canvas, null, rect, topRadius, bottomRadius, alpha, settings, dark, 0)

    fun section(canvas: Canvas, view: View?, rect: RectF, topRadius: Float, bottomRadius: Float,
                alpha: Float, settings: StyleSettings, dark: Boolean, tintOverride: Int) {
        if (rect.isEmpty || alpha <= 0f) return
        val a = alpha.coerceAtMost(1f)
        val color = withAlphaF(if (tintOverride != 0) tintOverride else panelTint(settings, dark), panelAlpha(settings) * a)
        val maxR = min(rect.width(), rect.height()) * .5f
        val top = topRadius.coerceIn(0f, maxR)
        val bottom = bottomRadius.coerceIn(0f, maxR)
        if (top == bottom) {
            if (view != null) MawGlass.paintGlassBackdrop(canvas, view, rect, top, a)
            rounded(canvas, rect, top, color, settings.border, dark, a)
            return
        }
        val state = storage.get()!!
        state.radii.fill(top, 0, 4)
        state.radii.fill(bottom, 4, 8)
        state.path.rewind()
        state.path.addRoundRect(rect, state.radii, Path.Direction.CW)
        if (view != null) MawGlass.paintGlassBackdrop(canvas, view, state.path, a)
        state.fill.color = color
        canvas.drawPath(state.path, state.fill)
        if (settings.border) GlassVolume.rim(canvas, state.path, rect.left, rect.top, rect.right, rect.bottom, dark, a)
    }

    override fun backdrop(width: Int, height: Int, accent: Int, dark: Boolean) =
        GlassBackdrop.generateAtmosphericBase(width, height, accent, dark)

    fun actionCircle(canvas: Canvas, x: Float, y: Float, diameter: Float, alpha: Float, settings: StyleSettings, dark: Boolean) {
        if (alpha <= 0f || diameter <= 0f) return
        val state = storage.get()!!
        val r = min(AndroidUtilities.dpf2(21f), diameter / 2)
        state.inset.set(x - r, y - r, x + r, y + r)
        val color = withAlphaF(panelTint(settings, dark), panelAlpha(settings) * alpha.coerceAtMost(1f))
        rounded(canvas, state.inset, r, color, settings.border, dark, alpha)
    }

    override fun window(canvas: Canvas, view: View, selection: StyleSelection, dark: Boolean): Boolean {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return false
        val state = storage.get()!!
        state.rect.set(0, 0, w, h)
        if (!selection.settings.unified) {
            state.fill.color = MawPalette.compute(selection.settings.accent, dark).surface
            canvas.drawRect(state.rect, state.fill)
            return true
        }
        // Sample the soft copy only inside glass. Uncovered areas own the sharp scene and its motion.
        MawGlass.paintWallpaperSlice(canvas, view, state.rect, blurred = false)
        if (!MawStudio.active()) {
            state.fill.color = card(selection.settings, dark)
            canvas.drawRect(state.rect, state.fill)
        }
        MawGlass.scheduleBackdrop(view)
        return true
    }
}
