package com.exteragram.messenger.maw

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.cos
import kotlin.math.sin

/** Carry the remainder between vsyncs, including 24/45 fps on a 60 Hz display. */
internal class StudioFramePacer {
    private var next = 0L
    private var rate = 0

    fun due(now: Long, fps: Int): Boolean {
        val interval = 1_000_000_000L / fps
        if (fps != rate || now - next >= interval) {
            next = now
            rate = fps
        }
        if (now + 500_000L < next) return false
        next += interval
        return true
    }
}

/** Count presented frames, not refreshes. Ignore pauses and allow slow recovery after sustained headroom. */
internal class StudioResolution {
    private var start = 0L
    private var last = 0L
    private var rate = 0
    private var frames = 0
    private var stable = 0
    private var level = 0
    val scale get() = (8 - level) / 10f

    fun presented(now: Long, fps: Int) {
        if (fps != rate || now - last > 500_000_000L) {
            start = now
            frames = 0
            rate = fps
            stable = 0
        } else {
            frames++
        }
        if (now - start >= 1_000_000_000L) {
            val ratio = frames * 1e9 / ((now - start) * fps)
            if (ratio < .916) {
                level = min(3, level + 1)
                stable = 0
            } else if (ratio >= .97) {
                if (++stable == 4) {
                    level = maxOf(0, level - 1)
                    stable = 0
                }
            } else stable = 0
            start = now
            frames = 0
        }
        last = now
    }
}

/** The phase-only rotations are shared by millions of fragments. */
internal class StudioRotation {
    val values = FloatArray(4)
    private var last = Float.NaN

    fun update(phase: Float) {
        if (phase == last) return
        last = phase
        values[0] = cos(phase)
        values[1] = sin(phase)
        values[2] = cos(2f * phase + 1.1f)
        values[3] = sin(2f * phase + 1.1f)
    }
}

/** Accumulate elapsed time so changing speed or pausing never seeks through the 14-second loop. */
internal class StudioClock {
    private var lastTime = -1L
    private var position = 0L

    fun phase(nowMs: Long, speed: Int): Float {
        if (lastTime >= 0) {
            val delta = (nowMs - lastTime).coerceIn(0, 100)
            position = (position + delta * speed.coerceIn(0, 220)) % PERIOD
        }
        lastTime = nowMs
        return (position * (2 * PI / PERIOD)).toFloat()
    }

    private companion object {
        const val PERIOD = 14_000L * 100
    }
}

/** Calculate the six material colours once per accent/theme change, outside the fragment shader. */
internal class StudioPalette {
    val colors = FloatArray(18)
    private var lastAccent = 0L
    private var lastDark = false

    fun update(accent: Int, dark: Boolean): Boolean {
        val rgb = (accent and 0xffffff).toLong() + 1L
        if (lastAccent == rgb && lastDark == dark) return false
        lastAccent = rgb
        lastDark = dark
        val r = (accent shr 16 and 255) / 255f
        val g = (accent shr 8 and 255) / 255f
        val b = (accent and 255) / 255f
        val hi = maxOf(r, g, b)
        val lo = minOf(r, g, b)
        val range = hi - lo
        val hue = when {
            range == 0f -> 0f
            hi == r -> (g - b) / range + if (g < b) 6f else 0f
            hi == g -> (b - r) / range + 2f
            else -> (r - g) / range + 4f
        } / 6f
        val sat = when {
            range == 0f -> 0f
            hi + lo > 1f -> range / (2f - hi - lo)
            else -> range / (hi + lo)
        }
        val x = ((sat - .08f) / .37f).coerceIn(0f, 1f)
        val s = sat * .85f + (min(sat * 1.10f, .84f) - sat * .85f) * x * x * (3f - 2f * x)
        if (dark) {
            hsl(0, hue, s * .45f, .022f)
            hsl(1, hue, s * .68f, .095f)
            hsl(2, hue, s * .80f, .34f)
            hsl(3, hue + .02f, s * .64f, .77f)
            hsl(4, hue, s * .24f, .96f)
            hsl(5, hue - .08f, s * .74f, .46f)
        } else {
            hsl(0, hue, s * .22f, .94f)
            hsl(1, hue, s * .42f, .81f)
            hsl(2, hue, s * .64f, .56f)
            hsl(3, hue + .02f, s * .58f, .32f)
            hsl(4, hue, s * .14f, .99f)
            hsl(5, hue - .08f, s * .60f, .66f)
        }
        return true
    }

    private fun hsl(slot: Int, hue: Float, saturation: Float, light: Float) {
        val q = light + saturation * min(light, 1f - light)
        val p = 2f * light - q
        colors[3 * slot] = channel(p, q, hue + 1f / 3)
        colors[3 * slot + 1] = channel(p, q, hue)
        colors[3 * slot + 2] = channel(p, q, hue - 1f / 3)
    }

    private fun channel(p: Float, q: Float, hue: Float): Float {
        val t = (hue + 1f) % 1f
        return p + (q - p) * min(6f * t, 4f - 6f * t).coerceIn(0f, 1f)
    }
}

internal object StudioShader {
    // Bitmaps and RuntimeShader start at the top. EGL window surfaces already have GL orientation.
    fun source(common: String, effect: String, agsl: Boolean, window: Boolean = false): String {
        val origin = if (window) "pixel" else "vec2(pixel.x, u_res.y - pixel.y)"
        val code = common + "\n" + effect + """
            vec4 studioPixel(vec2 pixel) {
                vec2 frag = $origin;
                vec2 uv = (frag - 0.5 * u_res) / min(u_res.x, u_res.y);
                return vec4(finalizeColor(studioColor(uv), frag), 1.0);
            }
        """
        return if (agsl) {
            code.replace("mediump ", "").replace("vec2", "float2").replace("vec3", "float3").replace("vec4", "float4")
                .replace("mat2", "float2x2") + "\nfloat4 main(float2 p) { return studioPixel(p); }"
        } else {
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n" + code + "\nvoid main() { gl_FragColor = studioPixel(gl_FragCoord.xy); }"
        }
    }
}
