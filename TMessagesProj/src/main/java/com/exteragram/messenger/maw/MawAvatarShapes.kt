package com.exteragram.messenger.maw

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.util.LruCache
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 port of AvatarShapePath, ScallopedCookiePath, OrganicBlobPath, and RoundedCornerPath
 * from Telegram/SourceFiles/extera/maw_glass.cpp (lines 342-707).
 *
 * Includes zero-allocation LRU caching for static avatar clip paths during 120fps scrolling.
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

    // Cached unit/sized paths centered at (0,0) keyed by (shape << 24) | (wPx << 12) | hPx
    private val shapeCache = LruCache<Long, Path>(48)
    private val tlsRect = object : ThreadLocal<RectF>() { override fun initialValue(): RectF = RectF() }
    private val tlsPath = object : ThreadLocal<Path>() { override fun initialValue(): Path = Path() }
    private val tlsMatrix = object : ThreadLocal<Matrix>() { override fun initialValue(): Matrix = Matrix() }

    /**
     * Zero-allocation fast path for BackupImageView / AvatarDrawable draw calls.
     * Reuses cached geometry centered at (0,0) and translates/rotates into a ThreadLocal Path.
     */
    @JvmStatic
    fun getFastAvatarPath(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        shape: Int,
        rotate: Boolean
    ): Path {
        val w = (right - left).coerceAtLeast(1f)
        val h = (bottom - top).coerceAtLeast(1f)
        val wi = w.roundToInt().coerceIn(1, 2048)
        val hi = h.roundToInt().coerceIn(1, 2048)
        val key = (shape.toLong() shl 28) or (wi.toLong() shl 14) or hi.toLong()

        var base = shapeCache.get(key)
        if (base == null) {
            val r = tlsRect.get()!!
            r.set(-wi * 0.5f, -hi * 0.5f, wi * 0.5f, hi * 0.5f)
            base = avatarShapePath(r, shape, false, Path())
            shapeCache.put(key, base)
        }

        val out = tlsPath.get()!!
        out.rewind()
        val m = tlsMatrix.get()!!
        m.reset()
        if (rotate && shape > 0) {
            val angle = ((SystemClock.uptimeMillis() % 8000L) * 360.0 / 8000.0).toFloat()
            m.postRotate(angle)
        }
        m.postTranslate((left + right) * 0.5f, (top + bottom) * 0.5f)
        base.transform(m, out)
        return out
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
                val pts = Array(sides) { i ->
                    val a = offset + (2.0 * PI * i) / sides
                    PointF((cx + r * 0.96 * cos(a)).toFloat(), (cy + r * 0.96 * sin(a)).toFloat())
                }
                val blend = 0.22f
                for (i in 0 until sides) {
                    val prev = pts[(i + sides - 1) % sides]
                    val curr = pts[i]
                    val next = pts[(i + 1) % sides]
                    val p1x = curr.x + (prev.x - curr.x) * blend
                    val p1y = curr.y + (prev.y - curr.y) * blend
                    val p2x = curr.x + (next.x - curr.x) * blend
                    val p2y = curr.y + (next.y - curr.y) * blend
                    if (i == 0) out.moveTo(p1x, p1y) else out.lineTo(p1x, p1y)
                    out.quadTo(curr.x, curr.y, p2x, p2y)
                }
                out.close()
            }
            else -> {
                out.addOval(rect, Path.Direction.CW)
            }
        }

        if (rotate && shape > 0) {
            val angle = ((SystemClock.uptimeMillis() % 8000L) * 360.0 / 8000.0).toFloat()
            val m = tlsMatrix.get()!!
            m.setRotate(angle, cx, cy)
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
