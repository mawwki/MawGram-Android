package com.exteragram.messenger.maw.style

import android.graphics.*
import com.exteragram.messenger.maw.*
import com.exteragram.messenger.maw.MawGlass.blendColors
import com.exteragram.messenger.maw.MawGlass.withAlpha
import org.telegram.messenger.AndroidUtilities
import kotlin.math.*

/** Reusable shape geometry, composed explicitly by expressive materials; no global style selection. */
internal class ExpressiveArtwork {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmpPath = Path()
    private val tmpRectF = RectF()
    private var cachedBackdropGradient: LinearGradient? = null
    private var cachedBackdropGradientKey = 0L
    private fun drawCustomBackdropGradient(canvas: Canvas, width: Float, height: Float, options: BackdropSettings) {
        val start = options.gradientStart
        val end = options.gradientEnd
        val angle = options.gradientAngle
        val key = (((width.toRawBits().toLong() * 31L + height.toRawBits()) * 31L + start) * 31L + end) * 31L + angle
        var shader = cachedBackdropGradient
        if (shader == null || cachedBackdropGradientKey != key) {
            val radians = Math.toRadians(angle.toDouble())
            val dx = kotlin.math.cos(radians).toFloat()
            val dy = kotlin.math.sin(radians).toFloat()
            val half = ((abs(width * dx) + abs(height * dy)) * 0.5f).coerceAtLeast(1f)
            val cx = width * 0.5f
            val cy = height * 0.5f
            shader = LinearGradient(
                cx - dx * half, cy - dy * half,
                cx + dx * half, cy + dy * half,
                start, end, Shader.TileMode.CLAMP
            )
            cachedBackdropGradient = shader
            cachedBackdropGradientKey = key
        }
        val previous = fillPaint.shader
        val previousAlpha = fillPaint.alpha
        fillPaint.shader = shader
        fillPaint.alpha = 255
        canvas.drawRect(0f, 0f, width, height, fillPaint)
        fillPaint.shader = previous
        fillPaint.alpha = previousAlpha
    }

    fun paint(
        canvas: Canvas,
        width: Float,
        height: Float,
        accent: Int,
        dark: Boolean,
        alphaScale: Float = 1f,
        tintMix: Float = 0f,
        options: BackdropSettings
    ) {
        if (width <= 1f || height <= 1f) return
        if (options.gradient) drawCustomBackdropGradient(canvas, width, height, options)
        if (!options.figures) return
        val pal = MawPalette.compute(accent, dark)
        val minDim = min(width, height)
        val expressive = options.expressive && MawStudio.moving()
        val t = if (expressive) (MawFrameClock.nowNanos() % 600_000_000_000L / 1_000_000_000.0) else 0.0
        val isWide = width > height * 1.15f
        val leftAnchor = if (isWide) width * 0.34f else width * 0.04f

        // The user can pick one shape for every figure in MawGram -> Оформление -> Фон. 0 is the original mixed set
        // (organic blob, cookies, clover); 1..9 maps to MawAvatarShapes 0..8 and draws the five figures in that shape,
        // each spinning at its own speed so the backdrop reads as one family instead of five unrelated blobs.
        val shapeIdx = (options.shape - 1)
        if (shapeIdx >= 0) {
            // 1. Top-right big figure
            run {
                val scale = (1.0 + 0.032 * sin(t * 0.65)).toFloat()
                val figR = minDim * 0.56f * scale
                val cx = width - figR * 0.14f + (minDim * 0.025 * sin(t * 0.42)).toFloat()
                val cy = figR * 0.32f + (minDim * 0.02 * cos(t * 0.38)).toFloat()
                fillPaint.color = bgFigureColor(pal.primaryContainer, accent, if (dark) 118 else 138, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (t * 6.5).toFloat(), fillPaint)
            }
            // 2. Lower-left figure
            run {
                val figR = minDim * 0.44f * (1.0 + 0.025 * cos(t * 0.55)).toFloat()
                val cx = leftAnchor + figR * 0.28f
                val cy = height - figR * 0.24f + (minDim * 0.0225 * sin(t * 0.48 + 1.2)).toFloat()
                fillPaint.color = bgFigureColor(pal.secondaryContainer, accent, if (dark) 112 else 132, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (12.0 + t * 5.2).toFloat(), fillPaint)
            }
            // 3. Upper-center small figure
            run {
                val figR = minDim * 0.26f * (1.0 + 0.03 * sin(t * 0.72 + 2.1)).toFloat()
                val cx = (if (isWide) width * 0.44f else width * 0.18f) + (minDim * 0.02 * cos(t * 0.45)).toFloat() + figR * 0.5f
                val cy = height * 0.10f + (minDim * 0.015 * sin(t * 0.52)).toFloat() + figR * 0.5f
                fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 105 else 124, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (22.0 - t * 6.0).toFloat(), fillPaint)
            }
            // 4. Mid-right figure
            run {
                val figR = minDim * 0.20f * (1.0 + 0.028 * cos(t * 0.68)).toFloat()
                val cx = width * 0.68f + (minDim * 0.0175 * sin(t * 0.5)).toFloat()
                val cy = height * 0.48f + (minDim * 0.0175 * cos(t * 0.44)).toFloat()
                fillPaint.color = bgFigureColor(pal.surfaceContainerHigh, accent, if (dark) 110 else 128, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (t * 7.5).toFloat(), fillPaint)
            }
            // 5. Bottom-right figure
            run {
                val figR = minDim * 0.24f * (1.0 + 0.024 * sin(t * 0.58 + 0.7)).toFloat()
                val cx = width - figR * 0.36f
                val cy = height - figR * 0.32f + (minDim * 0.015 * cos(t * 0.46)).toFloat()
                fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 115 else 134, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (7.0 - t * 4.5).toFloat(), fillPaint)
            }
            return
        }

        // 1. Top-right organic amoeba blob
        run {
            val scale = (1.0 + 0.032 * sin(t * 0.65)).toFloat()
            val blobR = minDim * 0.56f * scale
            val dx = (minDim * 0.025 * sin(t * 0.42)).toFloat()
            val dy = (minDim * 0.02 * cos(t * 0.38)).toFloat()
            tmpRectF.set(width - blobR * 0.64f + dx, -blobR * 0.18f + dy, width + blobR * 0.36f + dx, blobR * 0.82f + dy)
            fillPaint.color = bgFigureColor(pal.primaryContainer, accent, if (dark) 118 else 138, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.organicBlobPath(tmpRectF, 5, 0.16, 0.06, 18.0 + t * 6.5, tmpPath), fillPaint)
        }
        // 2. Lower-left 10-lobe scalloped cookie
        run {
            val cookieR = minDim * 0.44f * (1.0 + 0.025 * cos(t * 0.55)).toFloat()
            val dy = (minDim * 0.0225 * sin(t * 0.48 + 1.2)).toFloat()
            val left = leftAnchor - cookieR * 0.22f
            val top = height - cookieR * 0.74f + dy
            tmpRectF.set(left, top, left + cookieR, top + cookieR)
            fillPaint.color = bgFigureColor(pal.secondaryContainer, accent, if (dark) 112 else 132, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 10, 0.088, 12.0 + t * 5.2, tmpPath), fillPaint)
        }
        // 3. Upper-center 8-lobe flower
        run {
            val starR = minDim * 0.26f * (1.0 + 0.03 * sin(t * 0.72 + 2.1)).toFloat()
            val dx = (minDim * 0.02 * cos(t * 0.45)).toFloat()
            val dy = (minDim * 0.015 * sin(t * 0.52)).toFloat()
            val left = (if (isWide) width * 0.44f else width * 0.18f) + dx
            val top = height * 0.10f + dy
            tmpRectF.set(left, top, left + starR, top + starR)
            fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 105 else 124, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 8, 0.095, 22.0 - t * 6.0, tmpPath), fillPaint)
        }
        // 4. Mid-right 4-leaf clover
        run {
            val cloverR = minDim * 0.20f * (1.0 + 0.028 * cos(t * 0.68)).toFloat()
            val cx = width * 0.68f + (minDim * 0.0175 * sin(t * 0.5)).toFloat()
            val cy = height * 0.48f + (minDim * 0.0175 * cos(t * 0.44)).toFloat()
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate((t * 7.5).toFloat())
            fillPaint.color = bgFigureColor(pal.surfaceContainerHigh, accent, if (dark) 110 else 128, alphaScale, tintMix)
            tmpRectF.set(-cloverR / 2f, -cloverR / 2f, cloverR / 2f, cloverR / 2f)
            canvas.drawPath(MawAvatarShapes.avatarShapePath(tmpRectF, 4, false, tmpPath), fillPaint)
            canvas.restore()
        }
        // 5. Bottom-right 12-lobe cookie
        run {
            val miniR = minDim * 0.24f * (1.0 + 0.024 * sin(t * 0.58 + 0.7)).toFloat()
            val left = width - miniR * 0.86f
            val top = height - miniR * 0.82f + (minDim * 0.015 * cos(t * 0.46)).toFloat()
            tmpRectF.set(left, top, left + miniR, top + miniR)
            fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 115 else 134, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 12, 0.09, 7.0 - t * 4.5, tmpPath), fillPaint)
        }
    }

    /**
     * Colour of one backdrop figure. [alphaScale] lifts the opacity and [tintMix] pulls the pastel container colour
     * toward the accent: over the blurred glass backdrop the pure MD3E pastels have nearly the same value as the
     * wallpaper and read as a smudge, while the accent-tinted version keeps the figures recognisable as shapes.
     */
    private fun bgFigureColor(container: Int, accent: Int, alpha: Int, alphaScale: Float, tintMix: Float): Int {
        val a = (alpha * alphaScale).roundToInt().coerceIn(0, 255)
        val c = if (tintMix > 0f) blendColors(container, accent, tintMix.toDouble()) else container
        return withAlpha(c, a)
    }

    /**
     * Draws one backdrop figure of [shapeIdx] (a [MawAvatarShapes] index 0..8) centred at (cx, cy), [size] across,
     * spun by [rotationDeg] around its own centre. Shares the reusable [tmpRectF]/[tmpPath] with the rest of the
     * backdrop drawing so the 30fps repaint allocates nothing.
     */
    private fun drawBackdropFigure(
        canvas: Canvas,
        shapeIdx: Int,
        cx: Float,
        cy: Float,
        size: Float,
        rotationDeg: Float,
        paint: Paint
    ) {
        val half = size * 0.5f
        tmpRectF.set(cx - half, cy - half, cx + half, cy + half)
        MawAvatarShapes.avatarShapePath(tmpRectF, shapeIdx, false, tmpPath)
        if (shapeIdx == 0) {
            // a circle looks the same at any angle: skip the save/rotate/restore
            canvas.drawPath(tmpPath, paint)
            return
        }
        canvas.save()
        canvas.rotate(rotationDeg, cx, cy)
        canvas.drawPath(tmpPath, paint)
        canvas.restore()
    }

    fun decorations(canvas: Canvas, rect: RectF, subtle: Boolean = true, accent: Int, dark: Boolean, options: BackdropSettings) {
        if (rect.isEmpty) return
        val pal = MawPalette.compute(accent, dark)
        val minDim = min(rect.width(), rect.height())
        val alphaMul = if (subtle) 0.62f else 0.90f
        val expressive = options.expressive && MawStudio.moving()
        val t = if (expressive) (MawFrameClock.nowNanos() % 600_000_000_000L / 1_000_000_000.0) else 0.0

        canvas.save()
        canvas.clipRect(rect)

        run {
            val s = (minDim * 0.56f).coerceIn(AndroidUtilities.dpf2(150f), AndroidUtilities.dpf2(360f))
            tmpRectF.set(rect.right - s * 0.56f, rect.top - s * 0.24f, rect.right + s * 0.44f, rect.top + s * 0.76f)
            fillPaint.color = withAlpha(pal.primaryContainer, ((if (dark) 135 else 155) * alphaMul).toInt())
            canvas.drawPath(MawAvatarShapes.organicBlobPath(tmpRectF, 5, 0.15, 0.06, 20.0 + t * 5.0, tmpPath), fillPaint)
        }
        run {
            val s = (minDim * 0.44f).coerceIn(AndroidUtilities.dpf2(120f), AndroidUtilities.dpf2(280f))
            tmpRectF.set(rect.left - s * 0.30f, rect.bottom - s * 0.68f, rect.left + s * 0.70f, rect.bottom + s * 0.32f)
            fillPaint.color = withAlpha(pal.secondaryContainer, ((if (dark) 128 else 148) * alphaMul).toInt())
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 10, 0.088, 14.0 + t * 4.5, tmpPath), fillPaint)
        }
        run {
            val s = (minDim * 0.24f).coerceIn(AndroidUtilities.dpf2(72f), AndroidUtilities.dpf2(155f))
            tmpRectF.set(rect.right - s * 0.72f, rect.bottom - s * 0.78f, rect.right + s * 0.28f, rect.bottom + s * 0.22f)
            fillPaint.color = withAlpha(pal.tertiaryContainer, ((if (dark) 125 else 145) * alphaMul).toInt())
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 12, 0.09, 6.0 - t * 4.0, tmpPath), fillPaint)
        }

        canvas.restore()
    }

}
