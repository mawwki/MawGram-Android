package com.exteragram.messenger.maw

import kotlin.math.roundToLong

/** Android-independent timing and geometry for navigation and modal transitions. */
object MawTransition {
    fun duration(opening: Boolean, intensity: Int, speedPercent: Int, reduced: Boolean): Long {
        if (reduced || intensity <= 0) return 0L
        val base = if (opening) 340 else 320
        val extra = if (intensity > 1) 20 else 0
        return ((base + extra) * 100.0 / speedPercent.coerceIn(50, 180)).roundToLong()
    }

    fun progress(@Suppress("UNUSED_PARAMETER") opening: Boolean, elapsed: Float): Float =
        cubicBezier(0.22, 1.0, 0.36, 1.0, elapsed.toDouble()).toFloat()

    @JvmStatic fun scale(visible: Float) = 0.97f + 0.03f * visible

    // One surface at a time, also when a finger reverses a swipe.
    @JvmStatic fun tabAlpha(progress: Float, incoming: Boolean): Float {
        val split = .32f
        val t = if (incoming) (progress - split) / (1f - split) else 1f - progress / split
        return t.coerceIn(0f, 1f)
    }

    // Slightly enlarge the page underneath so the opposite edge stays covered.
    @JvmStatic fun backgroundScale(visible: Float) = 1f + 0.04f * visible
    @JvmStatic fun parallax(width: Int, visible: Float) = width * 0.018f * visible

    @JvmStatic
    fun cubicBezier(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        fun coord(a: Double, b: Double, t: Double): Double {
            val u = 1.0 - t
            return 3.0 * u * u * t * a + 3.0 * u * t * t * b + t * t * t
        }
        var lo = 0.0
        var hi = 1.0
        var t = x
        for (i in 0 until 20) {
            t = (lo + hi) * 0.5
            if (coord(x1, x2, t) < x) {
                lo = t
            } else {
                hi = t
            }
        }
        return coord(y1, y2, t)
    }
}
