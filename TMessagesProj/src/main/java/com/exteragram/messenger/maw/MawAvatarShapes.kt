package com.exteragram.messenger.maw

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 1:1 port of AvatarShapePath, ScallopedCookiePath, OrganicBlobPath, and RoundedCornerPath
 * from Telegram/SourceFiles/extera/maw_glass.cpp (lines 342-707).
 *
 * The nine unit paths are shared. Each drawing thread owns its output path and matrix.
 */
object MawAvatarShapes {

    @JvmField
    val SHAPE_NAMES_RU = arrayOf(
        "Круг",
        "Сквиркл",
        "Квадрат",
        "Печенька",
        "Клевер",
        "Вспышка",
        "Солнце",
        "Пятиуг.",
        "Шестиуг."
    )

    @JvmField
    val SHAPE_NAMES_EN = arrayOf(
        "Circle",
        "Squircle",
        "Square",
        "Cookie",
        "Clover",
        "Burst",
        "Sun",
        "Pentagon",
        "Hexagon"
    )

    private class Scratch {
        val path = Path()
        val matrix = Matrix()
    }
    private val scratch = object : ThreadLocal<Scratch>() {
        override fun initialValue() = Scratch()
    }
    private val shapes = Array(9) { index ->
        avatarShapePath(RectF(-0.5f, -0.5f, 0.5f, 0.5f), index, false, Path())
    }

    /** Borrowed until the next call on this thread. No dimension keys or cache churn as a row scales. */
    @JvmStatic
    fun getFastAvatarPath(
        left: Float, top: Float, right: Float, bottom: Float, shape: Int, rotate: Boolean
    ): Path {
        val work = scratch.get()!!
        val index = shape.coerceIn(0, shapes.lastIndex)
        val spinning = rotate && index > 0
        // Keep the diagonal of a spinning rounded square within the bitmap at every angle.
        val fit = if (!spinning) 1f else when (index) {
            1 -> 1f / (0.48f + 0.52f * 1.41421356f)
            2 -> 1f / (0.08f + 0.92f * 1.41421356f)
            else -> 1f
        }
        val side = min(right - left, bottom - top).coerceAtLeast(1f) * fit
        val m = work.matrix
        m.setScale(side, side)
        if (spinning) m.postRotate(MawAvatarFrames.angle())
        m.postTranslate((left + right) * 0.5f, (top + bottom) * 0.5f)
        shapes[index].transform(m, work.path)
        return work.path
    }

    @JvmStatic
    fun roundedCornerPath(
        rect: RectF,
        tlIn: Float,
        trIn: Float,
        brIn: Float,
        blIn: Float,
        out: Path = Path()
    ): Path {
        out.reset()
        if (rect.isEmpty) return out
        val maxR = min(rect.width(), rect.height()) / 2f
        val tl = tlIn.coerceIn(0f, maxR)
        val tr = trIn.coerceIn(0f, maxR)
        val br = brIn.coerceIn(0f, maxR)
        val bl = blIn.coerceIn(0f, maxR)

        out.moveTo(rect.left + tl, rect.top)
        out.lineTo(rect.right - tr, rect.top)
        if (tr > 0f) out.quadTo(rect.right, rect.top, rect.right, rect.top + tr)
        out.lineTo(rect.right, rect.bottom - br)
        if (br > 0f) out.quadTo(rect.right, rect.bottom, rect.right - br, rect.bottom)
        out.lineTo(rect.left + bl, rect.bottom)
        if (bl > 0f) out.quadTo(rect.left, rect.bottom, rect.left, rect.bottom - bl)
        out.lineTo(rect.left, rect.top + tl)
        if (tl > 0f) out.quadTo(rect.left, rect.top, rect.left + tl, rect.top)
        out.close()
        return out
    }

    @JvmStatic
    @JvmOverloads
    fun avatarShapePath(
        rect: RectF,
        shape: Int = MawGlass.avatarShape(),
        rotate: Boolean = MawGlass.avatarRotate(),
        out: Path = Path()
    ): Path {
        out.reset()
        if (rect.isEmpty) return out
        val cx = rect.centerX()
        val cy = rect.centerY()
        val r = min(rect.width(), rect.height()) / 2.0

        when (shape) {
            1 -> {
                val rad = (r * 0.48).toFloat()
                out.addRoundRect(rect, rad, rad, Path.Direction.CW)
            }
            2 -> {
                val rad = (r * 0.08).toFloat()
                out.addRoundRect(rect, rad, rad, Path.Direction.CW)
            }
            3, 5, 6 -> {
                val lobes = when (shape) {
                    3 -> 10
                    5 -> 12
                    else -> 8
                }
                val amp = when (shape) {
                    3 -> 0.08
                    5 -> 0.13
                    else -> 0.10
                }
                val baseR = r * (1.0 - amp)
                val steps = lobes * 6
                for (i in 0..steps) {
                    val angle = (2.0 * PI * i) / steps
                    val wave = cos(lobes * angle)
                    val rad = baseR + r * amp * wave
                    val px = (cx + rad * cos(angle)).toFloat()
                    val py = (cy + rad * sin(angle)).toFloat()
                    if (i == 0) out.moveTo(px, py) else out.lineTo(px, py)
                }
                out.close()
            }
            4 -> {
                val steps = 64
                for (i in 0..steps) {
                    val angle = (2.0 * PI * i) / steps
                    val wave = cos(4.0 * angle + PI)
                    val rad = r * (0.84 + 0.15 * wave)
                    val px = (cx + rad * cos(angle)).toFloat()
                    val py = (cy + rad * sin(angle)).toFloat()
                    if (i == 0) out.moveTo(px, py) else out.lineTo(px, py)
                }
                out.close()
            }
            7, 8 -> {
                val sides = if (shape == 7) 5 else 6
                val offset = if (sides == 5) -PI / 2.0 else -PI / 6.0
                val step = 2.0 * PI / sides
                val radius = r * 0.96
                val blend = 0.22f
                var prevX = (cx + radius * cos(offset - step)).toFloat()
                var prevY = (cy + radius * sin(offset - step)).toFloat()
                var x = (cx + radius * cos(offset)).toFloat()
                var y = (cy + radius * sin(offset)).toFloat()
                for (i in 0 until sides) {
                    val a = offset + step * (i + 1)
                    val nextX = (cx + radius * cos(a)).toFloat()
                    val nextY = (cy + radius * sin(a)).toFloat()
                    val p1x = x + (prevX - x) * blend
                    val p1y = y + (prevY - y) * blend
                    if (i == 0) out.moveTo(p1x, p1y) else out.lineTo(p1x, p1y)
                    out.quadTo(x, y, x + (nextX - x) * blend, y + (nextY - y) * blend)
                    prevX = x
                    prevY = y
                    x = nextX
                    y = nextY
                }
                out.close()
            }
            else -> {
                out.addOval(rect, Path.Direction.CW)
            }
        }

        if (rotate && shape > 0) {
            val m = scratch.get()!!.matrix
            m.setRotate(MawAvatarFrames.angle(), cx, cy)
            out.transform(m)
        }
        return out
    }

    @JvmStatic
    @JvmOverloads
    fun scallopedCookiePath(
        rect: RectF,
        lobes: Int,
        amplitude: Double = 0.085,
        rotationDeg: Double = 0.0,
        out: Path = Path()
    ): Path {
        out.reset()
        if (rect.isEmpty || lobes < 3) return out
        val cx = rect.centerX().toDouble()
        val cy = rect.centerY().toDouble()
        val r = min(rect.width(), rect.height()) / 2.0
        val rot = rotationDeg * PI / 180.0
        val baseR = r * (1.0 - amplitude)
        val steps = lobes * 8
        for (i in 0..steps) {
            val a = (2.0 * PI * i) / steps
            val rad = baseR + r * amplitude * cos(lobes * a)
            val px = (cx + rad * cos(a + rot)).toFloat()
            val py = (cy + rad * sin(a + rot)).toFloat()
            if (i == 0) out.moveTo(px, py) else out.lineTo(px, py)
        }
        out.close()
        return out
    }

    @JvmStatic
    @JvmOverloads
    fun organicBlobPath(
        rect: RectF,
        lobes: Int = 5,
        amp1: Double = 0.14,
        amp2: Double = 0.06,
        phaseDeg: Double = 0.0,
        out: Path = Path()
    ): Path {
        out.reset()
        if (rect.isEmpty) return out
        val cx = rect.centerX().toDouble()
        val cy = rect.centerY().toDouble()
        val rx = rect.width() / 2.0
        val ry = rect.height() / 2.0
        val phase = phaseDeg * PI / 180.0
        val steps = 80
        for (i in 0..steps) {
            val a = (2.0 * PI * i) / steps
            val wave = 1.0 - amp1 - amp2 +
                amp1 * cos(lobes * a + phase) +
                amp2 * sin((lobes - 2) * a - phase * 0.7)
            val px = (cx + rx * wave * cos(a)).toFloat()
            val py = (cy + ry * wave * sin(a)).toFloat()
            if (i == 0) out.moveTo(px, py) else out.lineTo(px, py)
        }
        out.close()
        return out
    }
}
