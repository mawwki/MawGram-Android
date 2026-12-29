// JVM checks. Compile together with MawTransition.kt, no Android dependencies.
package com.exteragram.messenger.maw

fun main() {
    for (opening in listOf(false, true)) {
        check(MawTransition.duration(opening, 0, 100, false) == 0L)
        check(MawTransition.duration(opening, 2, 100, true) == 0L)
        for (intensity in 1..2) {
            val normal = MawTransition.duration(opening, intensity, 100, false)
            check(normal in 320L..360L)
            check(MawTransition.duration(opening, intensity, 50, false) > normal)
            check(MawTransition.duration(opening, intensity, 180, false) < normal)
        }
        var last = 0f
        for (frame in 0..240) {
            val p = MawTransition.progress(opening, frame / 240f)
            check(p in last..1f)
            if (frame == 0) check(p == 0f)
            if (frame == 120) check(p > .85f)
            last = p
        }
        check(last == 1f)
    }

    // Parallax must not expose a blank edge, including on tablets.
    check(MawTransition.scale(0f) == .97f)
    check(MawTransition.scale(1f) == 1f)
    for (width in listOf(320, 411, 1024)) {
        for (frame in 0..120) {
            val opacity = frame / 120f
            val a = MawTransition.tabAlpha(opacity, false)
            val b = MawTransition.tabAlpha(opacity, true)
            check(a * b == 0f && a in 0f..1f && b in 0f..1f)
            if (frame == 0) check(a == 1f)
            if (frame == 120) check(b == 1f)
            val offset = MawTransition.parallax(width, opacity)
            val margin = (MawTransition.backgroundScale(opacity) - 1f) * width / 2f
            check(offset in 0f..(margin + 0.001f))
            if (frame == 0) check(offset == 0f && margin == 0f)
            if (frame == 60) check(offset > 0f)
        }
    }
    println("Material transition checks passed")
}
