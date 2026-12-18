package com.exteragram.messenger.maw

import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1:1 exact port of style::Md3Palette & style::ComputeMd3Palette(seed, dark)
 * from Telegram/lib_ui/ui/style/style_core.h & style_core.cpp (lines 51-216).
 *
 * Uses exact Qt QColor::getHslF / QColor::fromHslF math so muted seeds like
 * #A6979C produce identical tonal surfaces with zero artificial oversaturation.
 */
data class Md3Palette(
    val surface: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val secondaryContainer: Int,
    val tertiary: Int,
    val tertiaryContainer: Int,
    val outline: Int,
    val outlineVariant: Int
)

object MawPalette {

    @JvmField
    val DEFAULT_SEED: Int = Color.rgb(166, 151, 156) // #A6979C Dusty Mauve

    @Volatile
    private var currentAccent: Int = DEFAULT_SEED

    @Volatile
    private var expressiveSurface: Boolean = false

    private class CacheSlot {
        var rgba: Int = 0
        var valid: Boolean = false
        var palette: Md3Palette? = null
    }

    private val cache = arrayOf(CacheSlot(), CacheSlot())

    private data class FastPalette(val seed: Int, val palette: Md3Palette)

    // Seed + palette must be published as one immutable reference. Separate
    // volatile fields could mix the old palette with the new seed during a
    // theme/accent switch and briefly paint the wrong tonal colours.
    @Volatile private var fastLight: FastPalette? = null
    @Volatile private var fastDark: FastPalette? = null

    @JvmStatic
    fun setAccent(color: Int) {
        currentAccent = color
    }

    @JvmStatic
    fun getAccent(): Int = currentAccent

    @JvmStatic
    fun setExpressiveSurface(enabled: Boolean) {
        expressiveSurface = enabled
    }

    @JvmStatic
    fun isExpressiveSurface(): Boolean = expressiveSurface

    @JvmStatic
    fun invalidateCache() {
        fastLight = null
        fastDark = null
        synchronized(cache) {
            cache[0].valid = false
            cache[1].valid = false
        }
    }

    @JvmStatic
    fun current(dark: Boolean): Md3Palette = compute(currentAccent, dark)

    @JvmStatic
    fun compute(seed: Int, dark: Boolean): Md3Palette {
        val validSeed = if (Color.alpha(seed) == 0) DEFAULT_SEED else seed
        val fast = if (dark) fastDark else fastLight
        if (fast != null && fast.seed == validSeed) return fast.palette
        val slotIdx = if (dark) 1 else 0
        synchronized(cache) {
            val slot = cache[slotIdx]
            if (slot.valid && slot.rgba == validSeed && slot.palette != null) {
                val p = slot.palette!!
                if (dark) fastDark = FastPalette(validSeed, p) else fastLight = FastPalette(validSeed, p)
                return p
            }
        }

        val hslArr = FloatArray(3)
        rgbToQtHslF(validSeed, hslArr)
        var h = hslArr[0]
        val s = hslArr[1]
        if (h < 0f) {
            h = 0.76f
        }

        val primarySat = (s * 1.05f + 0.06f).coerceIn(0.14f, 0.72f)
        val surfSat = (s * 0.34f + 0.04f).coerceIn(0.06f, 0.24f)
        val h2 = wrapHue(h + 18f / 360f)
        val h3 = wrapHue(h + 36f / 360f)

        val pal = if (dark) {
            Md3Palette(
                surface = fromQtHslF(h, surfSat, 0.095f),
                surfaceContainerLow = fromQtHslF(h, surfSat * 1.05f, 0.125f),
                surfaceContainer = fromQtHslF(h, surfSat * 1.10f, 0.155f),
                surfaceContainerHigh = fromQtHslF(h, surfSat * 1.15f, 0.195f),
                surfaceContainerHighest = fromQtHslF(h, surfSat * 1.20f, 0.24f),
                primary = fromQtHslF(h, (primarySat * 1.15f).coerceIn(0.20f, 0.78f), 0.76f),
                onPrimary = fromQtHslF(h, primarySat * 0.55f, 0.14f),
                primaryContainer = fromQtHslF(h, (s * 0.80f + 0.08f).coerceIn(0.14f, 0.52f), 0.27f),
                onPrimaryContainer = fromQtHslF(h, min(primarySat, 0.55f), 0.93f),
                secondary = fromQtHslF(h2, primarySat * 0.65f, 0.72f),
                secondaryContainer = fromQtHslF(h2, (s * 0.55f + 0.05f).coerceIn(0.10f, 0.36f), 0.22f),
                tertiary = fromQtHslF(h3, primarySat * 0.78f, 0.74f),
                tertiaryContainer = fromQtHslF(h3, (s * 0.65f + 0.06f).coerceIn(0.12f, 0.42f), 0.24f),
                outline = fromQtHslF(h, surfSat * 1.15f, 0.46f),
                outlineVariant = fromQtHslF(h, surfSat * 1.10f, 0.34f, 0.40f)
            )
        } else {
            val lightPrimary = fromQtHslF(h, (primarySat * 1.12f).coerceIn(0.22f, 0.76f), 0.44f)
            val lightOnPrimary = if (contrastRatio(lightPrimary, Color.WHITE) >= 4.5f) {
                Color.WHITE
            } else {
                fromQtHslF(h, primarySat * 0.55f, 0.14f)
            }
            Md3Palette(
                surface = fromQtHslF(h, (surfSat * 1.10f).coerceIn(0.08f, 0.32f), 0.965f),
                surfaceContainerLow = fromQtHslF(h, (surfSat * 1.18f).coerceIn(0.10f, 0.36f), 0.94f),
                surfaceContainer = fromQtHslF(h, (surfSat * 1.24f).coerceIn(0.12f, 0.40f), 0.912f),
                surfaceContainerHigh = fromQtHslF(h, (surfSat * 1.30f).coerceIn(0.14f, 0.44f), 0.88f),
                surfaceContainerHighest = fromQtHslF(h, (surfSat * 1.36f).coerceIn(0.16f, 0.48f), 0.845f),
                primary = lightPrimary,
                onPrimary = lightOnPrimary,
                primaryContainer = fromQtHslF(h, (s * 0.85f + 0.10f).coerceIn(0.16f, 0.58f), 0.87f),
                onPrimaryContainer = fromQtHslF(h, primarySat * 0.75f, 0.16f),
                secondary = fromQtHslF(h2, primarySat * 0.60f, 0.46f),
                secondaryContainer = fromQtHslF(h2, (s * 0.60f + 0.08f).coerceIn(0.12f, 0.44f), 0.89f),
                tertiary = fromQtHslF(h3, primarySat * 0.72f, 0.46f),
                tertiaryContainer = fromQtHslF(h3, (s * 0.68f + 0.08f).coerceIn(0.14f, 0.48f), 0.88f),
                outline = fromQtHslF(h, surfSat * 1.15f, 0.52f),
                outlineVariant = fromQtHslF(h, surfSat * 1.20f, 0.68f, 0.40f)
            )
        }

        synchronized(cache) {
            val slot = cache[slotIdx]
            slot.rgba = validSeed
            slot.palette = pal
            slot.valid = true
        }
        if (dark) fastDark = FastPalette(validSeed, pal) else fastLight = FastPalette(validSeed, pal)
        return pal
    }

    private fun wrapHue(hue: Float): Float {
        val v = hue % 1f
        return if (v < 0f) v + 1f else v
    }

    /** WCAG relative luminance used to pick a readable onPrimary for bright accents. */
    private fun relativeLuminance(color: Int): Float {
        fun channel(value: Int): Float {
            val c = value / 255f
            return if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
        return 0.2126f * channel(Color.red(color)) + 0.7152f * channel(Color.green(color)) + 0.0722f * channel(Color.blue(color))
    }

    private fun contrastRatio(a: Int, b: Int): Float {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
    }

    /**
     * Exact Qt QColor::getHslF implementation:
     * out[0] = hue in [0..1) or -1f for achromatic colors
     * out[1] = saturation in [0..1]
     * out[2] = lightness in [0..1]
     */
    @JvmStatic
    fun rgbToQtHslF(color: Int, out: FloatArray) {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        val cMax = max(r, max(g, b))
        val cMin = min(r, min(g, b))
        val delta = cMax - cMin
        val l = (cMax + cMin) * 0.5f

        val h: Float
        val s: Float
        if (delta < 1e-6f) {
            h = -1f
            s = 0f
        } else {
            s = if (l <= 0.5f) {
                delta / (cMax + cMin)
            } else {
                delta / (2f - cMax - cMin)
            }
            var rawH = when (cMax) {
                r -> ((g - b) / delta) % 6f
                g -> ((b - r) / delta) + 2f
                else -> ((r - g) / delta) + 4f
            } / 6f
            if (rawH < 0f) rawH += 1f
            h = rawH
        }
        out[0] = h
        out[1] = s.coerceIn(0f, 1f)
        out[2] = l.coerceIn(0f, 1f)
    }

    /**
     * Exact Qt QColor::fromHslF(hh, ss, ll, aa) implementation.
     */
    @JvmStatic
    @JvmOverloads
    fun fromQtHslF(hh: Float, ss: Float, ll: Float, aa: Float = 1f): Int {
        val h = hh.coerceIn(0f, 1f)
        val s = ss.coerceIn(0f, 1f)
        val l = ll.coerceIn(0f, 1f)
        val a = (aa.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

        if (s <= 1e-6f) {
            val v = (l * 255f).roundToInt().coerceIn(0, 255)
            return Color.argb(a, v, v, v)
        }

        val c = (1f - abs(2f * l - 1f)) * s
        val h6 = (h * 6f) % 6f
        val x = c * (1f - abs((h6 % 2f) - 1f))
        val m = l - c * 0.5f

        val r1: Float
        val g1: Float
        val b1: Float
        when {
            h6 < 1f -> { r1 = c; g1 = x; b1 = 0f }
            h6 < 2f -> { r1 = x; g1 = c; b1 = 0f }
            h6 < 3f -> { r1 = 0f; g1 = c; b1 = x }
            h6 < 4f -> { r1 = 0f; g1 = x; b1 = c }
            h6 < 5f -> { r1 = x; g1 = 0f; b1 = c }
            else -> { r1 = c; g1 = 0f; b1 = x }
        }
        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }
}
