package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import org.telegram.messenger.LocaleController
import android.graphics.RectF
import android.util.SparseIntArray
import androidx.core.graphics.ColorUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme

/** UI-thread palette shared by dialog rows. No screenshot, blur or wallpaper sampling while scrolling. */
class MawDialogSurface private constructor(
    private val surface: Int,
    private val accent: Int,
    private val selected: Boolean,
    banner: Boolean
) {
    private constructor(surface: Int, accent: Int, selected: Boolean) : this(surface, accent, selected, false)

    private val dark = ColorUtils.calculateLuminance(surface) < .18
    private val target = if (dark) Color.WHITE else Color.BLACK
    private val neutral = if (dark) 0xff151519.toInt() else 0xfffafaff.toInt()
    private val base = ColorUtils.blendARGB(surface, neutral, .54f)
    private val fill = ColorUtils.setAlphaComponent(
        if (banner) ColorUtils.blendARGB(if (dark) 0xff090a11.toInt() else 0xfffbfbff.toInt(),
            accent, if (selected) .12f else .018f)
        else ColorUtils.blendARGB(base, accent, if (selected) .14f else .035f), if (banner) 175 else 226)
    // The worst frame behind light labels is white. Behind dark labels it is black.
    private val worst = ColorUtils.compositeColors(fill, target)
    private val colors = SparseIntArray(12)

    fun ink(original: Int): Int {
        val index = colors.indexOfKey(original)
        if (index >= 0) return colors.valueAt(index)
        val opaque = original or Color.BLACK
        var result = opaque
        if (ColorUtils.calculateContrast(opaque, worst) < 4.65) {
            // Keep as much of the theme's hue as possible, including coloured dates.
            var lo = 0f
            var hi = 1f
            repeat(8) {
                val mid = (lo + hi) * .5f
                if (ColorUtils.calculateContrast(ColorUtils.blendARGB(opaque, target, mid), worst) >= 4.65) {
                    hi = mid
                } else {
                    lo = mid
                }
            }
            result = ColorUtils.blendARGB(opaque, target, hi)
        }
        if (colors.size() >= 24) colors.clear()
        colors.put(original, result)
        return result
    }

    fun draw(canvas: Canvas, width: Int, height: Float, top: Float, opacity: Float) {
        if (height <= 0f || opacity <= 0f) return
        val dx = AndroidUtilities.dpf2(6f)
        val dy = AndroidUtilities.dpf2(3f)
        bounds.set(dx, top + dy, width - dx, top + height - dy)
        val radius = AndroidUtilities.dpf2(18f)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(fill, (Color.alpha(fill) * opacity).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(bounds, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = AndroidUtilities.dpf2(.75f)
        paint.color = ColorUtils.setAlphaComponent(if (selected) accent else target,
            ((if (selected) 110 else 21) * opacity).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(bounds, radius, radius, paint)
    }

    private val veil = if (banner) LinearGradient(0f, 0f, 1f, 0f,
        ColorUtils.setAlphaComponent(fill, 68), fill, Shader.TileMode.CLAMP) else null
    private val veilMatrix = if (banner) android.graphics.Matrix() else null
    private var veilOrigin = -1f
    private var veilEnd = -1f

    /** Full-bleed imagery. Behind all labels the minimum tint matches the contrast calculation. */
    fun drawBanner(canvas: Canvas, image: Paint, width: Int, top: Float, height: Float, opacity: Float) {
        val radius = when {
            MawGlass.isTelegramMode() -> 0f
            MawGlass.baseMd3Mode() -> AndroidUtilities.dpf2(10f)
            else -> MawGlass.cornerRadiusPx().coerceAtLeast(AndroidUtilities.dpf2(12f)).coerceAtMost(height * .5f)
        }
        bounds.set(0f, top, width.toFloat(), top + height)
        canvas.drawRoundRect(bounds, radius, radius, image)
        val origin = if (LocaleController.isRTL) width.toFloat() else 0f
        val end = origin + AndroidUtilities.dpf2(if (LocaleController.isRTL) -64f else 64f)
        if (veil != null && veilMatrix != null && (origin != veilOrigin || end != veilEnd)) {
            veilOrigin = origin
            veilEnd = end
            veilMatrix.setScale(end - origin, 1f)
            veilMatrix.postTranslate(origin, 0f)
            veil.setLocalMatrix(veilMatrix)
        }
        paint.style = Paint.Style.FILL
        paint.shader = veil
        paint.alpha = (opacity * 255f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = AndroidUtilities.dpf2(if (selected) 1.5f else .75f)
        paint.color = ColorUtils.setAlphaComponent(if (selected) accent else target,
            (opacity * (if (selected) 160 else 24)).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(bounds, radius, radius, paint)
    }

    companion object {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bounds = RectF()
        private val palettes = arrayOfNulls<MawDialogSurface>(4)

        @JvmStatic fun banner(provider: Theme.ResourcesProvider?, selected: Boolean): MawDialogSurface {
            val surface = Theme.getColor(Theme.key_windowBackgroundWhite, provider) or Color.BLACK
            val accent = MawGlass.accentColor() or Color.BLACK
            val index = if (selected) 3 else 2
            val cached = palettes[index]
            if (cached != null && cached.surface == surface && cached.accent == accent) return cached
            return MawDialogSurface(surface, accent, selected, true).also { palettes[index] = it }
        }

        @JvmStatic fun current(provider: Theme.ResourcesProvider?, selected: Boolean): MawDialogSurface? {
            if (!MawGlass.unifiedBackground() && !MawGlass.studioBackground()) return null
            val surface = Theme.getColor(Theme.key_windowBackgroundWhite, provider) or Color.BLACK
            val accent = MawGlass.accentColor() or Color.BLACK
            val index = if (selected) 1 else 0
            val cached = palettes[index]
            if (cached != null && cached.surface == surface && cached.accent == accent) return cached
            return MawDialogSurface(surface, accent, selected).also { palettes[index] = it }
        }
    }
}
