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
import kotlin.math.roundToInt

/** UI-thread palette shared by dialog rows. No screenshot, blur or wallpaper sampling while scrolling. */
class MawDialogSurface private constructor(
    private val surface: Int,
    private val accent: Int,
    private val selected: Boolean,
    banner: Boolean,
    private val glass: Boolean
) {
    private constructor(surface: Int, accent: Int, selected: Boolean, banner: Boolean) :
        this(surface, accent, selected, banner, false)
    private constructor(surface: Int, accent: Int, selected: Boolean) : this(surface, accent, selected, false)

    private val dark = ColorUtils.calculateLuminance(surface) < .18
    private val target = if (dark) Color.WHITE else Color.BLACK
    private val neutral = if (dark) 0xff151519.toInt() else 0xfffafaff.toInt()
    private val base = ColorUtils.blendARGB(surface, neutral, .54f)
    private val fill = if (glass) {
        if (selected) ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(surface, accent, .30f), Color.alpha(surface))
        else surface
    } else ColorUtils.setAlphaComponent(
        if (banner) ColorUtils.blendARGB(if (dark) 0xff090a11.toInt() else 0xfffbfbff.toInt(),
            accent, if (selected) .12f else .018f)
        else ColorUtils.blendARGB(base, accent, if (selected) .14f else .035f), if (banner) 175 else 226)
    // The wallpaper and banner share the same tone curve before the translucent tint.
    private val worst = ColorUtils.compositeColors(fill,
        if (!glass) target else if (dark) 0xff707070.toInt() else 0xff8c8c8c.toInt())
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
        setCardRect(bounds, width, top, height)
        drawCard(canvas, bounds, null, opacity)
    }

    /** The bitmap shader, tint and solid fill all use the same dialog silhouette. */
    fun drawCard(canvas: Canvas, cardRect: RectF, image: Paint?, opacity: Float) {
        if (cardRect.isEmpty || opacity <= 0f) return
        val radius = cardRadius()
        if (glass) return drawGlass(canvas, image, cardRect, radius, opacity)
        if (image == null) {
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(fill, (Color.alpha(fill) * opacity).toInt().coerceIn(0, 255))
            canvas.drawRoundRect(cardRect, radius, radius, paint)
        } else {
            drawImage(canvas, image, cardRect, radius, opacity)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = AndroidUtilities.dpf2(.75f)
        paint.color = ColorUtils.setAlphaComponent(if (selected) accent else target,
            ((if (selected) 110 else 21) * opacity).toInt().coerceIn(0, 255))
        val half = paint.strokeWidth * .5f
        outline.set(cardRect)
        outline.inset(half, half)
        canvas.drawRoundRect(outline, radius - half, radius - half, paint)
    }

    private fun drawGlass(canvas: Canvas, image: Paint?, rect: RectF, radius: Float, opacity: Float) {
        if (image != null) {
            val previous = image.colorFilter
            image.colorFilter = MawGlass.glassBackdropFilter(dark)
            canvas.drawRoundRect(rect, radius, radius, image)
            image.colorFilter = previous
        }
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(fill, (Color.alpha(fill) * opacity).roundToInt().coerceIn(0, 255))
        canvas.drawRoundRect(rect, radius, radius, paint)
        MawGlass.paintGlassRim(canvas, rect, radius, opacity, dark)
    }

    private val veil = if (banner && !glass) LinearGradient(0f, 0f, 1f, 0f,
        ColorUtils.setAlphaComponent(fill, 68), fill, Shader.TileMode.CLAMP) else null
    private val veilMatrix = if (veil != null) android.graphics.Matrix() else null
    private var veilOrigin = -1f
    private var veilEnd = -1f

    /** Member lists retain their full-width row and style-specific corners. */
    fun drawBanner(canvas: Canvas, image: Paint, width: Int, top: Float, height: Float, opacity: Float) {
        val radius = when {
            MawGlass.isTelegramMode() -> 0f
            MawGlass.baseMd3Mode() -> AndroidUtilities.dpf2(10f)
            else -> MawGlass.cornerRadiusPx().coerceAtLeast(AndroidUtilities.dpf2(12f)).coerceAtMost(height * .5f)
        }
        bounds.set(0f, top, width.toFloat(), top + height)
        if (glass) return drawGlass(canvas, image, bounds, radius, opacity)
        drawImage(canvas, image, bounds, radius, opacity)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = AndroidUtilities.dpf2(if (selected) 1.5f else .75f)
        paint.color = ColorUtils.setAlphaComponent(if (selected) accent else target,
            (opacity * (if (selected) 160 else 24)).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(bounds, radius, radius, paint)
    }

    private fun drawImage(canvas: Canvas, image: Paint, rect: RectF, radius: Float, opacity: Float) {
        canvas.drawRoundRect(rect, radius, radius, image)
        val origin = if (LocaleController.isRTL) rect.right else rect.left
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
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null
    }

    companion object {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bounds = RectF()
        private val outline = RectF()
        private val palettes = arrayOfNulls<MawDialogSurface>(4)

        @JvmStatic fun cardRadius() = AndroidUtilities.dpf2(18f)

        @JvmStatic fun setCardRect(rect: RectF, width: Int, top: Float, height: Float) {
            val dx = AndroidUtilities.dpf2(6f)
            val dy = AndroidUtilities.dpf2(3f)
            rect.set(dx, top + dy, width - dx, top + height - dy)
        }

        @JvmStatic fun banner(provider: Theme.ResourcesProvider?, selected: Boolean): MawDialogSurface {
            return palette(provider, selected, true)
        }

        @JvmStatic fun current(provider: Theme.ResourcesProvider?, selected: Boolean): MawDialogSurface? {
            if (!MawGlass.unifiedBackground() && !MawGlass.studioBackground()) return null
            return palette(provider, selected, false)
        }

        private fun palette(provider: Theme.ResourcesProvider?, selected: Boolean, banner: Boolean): MawDialogSurface {
            val glass = MawGlass.enabled()
            // Shared wallpaper is filtered in the window theme. A banner has its own local filter.
            // Include the tint alpha in the palette key so opacity edits take effect immediately.
            val surface = if (glass) {
                val dark = if (!banner && MawGlass.blurStrength() > 0) MawGlass.isDarkTheme()
                    else MawGlass.isDarkTheme(provider)
                MawGlass.glassPanelColor(dark)
            } else Theme.getColor(Theme.key_windowBackgroundWhite, provider) or Color.BLACK
            val accent = MawGlass.accentColor() or Color.BLACK
            val index = (if (banner) 2 else 0) + (if (selected) 1 else 0)
            val cached = palettes[index]
            if (cached != null && cached.surface == surface && cached.accent == accent &&
                cached.glass == glass) return cached
            val palette = when {
                glass -> MawDialogSurface(surface, accent, selected, banner, true)
                banner -> MawDialogSurface(surface, accent, selected, true)
                else -> MawDialogSurface(surface, accent, selected)
            }
            palettes[index] = palette
            return palette
        }
    }
}
