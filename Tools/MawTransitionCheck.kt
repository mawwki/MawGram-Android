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

    // Source-over opacity, including the exact old fade-through split and a reversed swipe.
    val drag = listOf(0f, .12f, .32f, .5f, .88f, .54f, .32f, .01f, 0f)
    val animation = (0..240).map { MawTransition.progress(true, it / 240f) }
    for (p in drag + animation + animation.reversed()) {
        val under = MawTransition.pageAlpha(p, false)
        val over = MawTransition.pageAlpha(p, true)
        val coverage = over + (1f - over) * under
        check(coverage == 1f) { "Wallpaper exposed at progress=$p, under=$under over=$over coverage=$coverage" }
        check(under == 1f && over == p)
        // Preview headers are mutually exclusive within a single surface.
        check(MawTransition.tabAlpha(p, false) * MawTransition.tabAlpha(p, true) == 0f)
    }
    check(MawTransition.pageAlpha(-.1f, true) == 0f)
    check(MawTransition.pageAlpha(1.1f, true) == 1f)
    check(MawTransition.scale(0f) == .98f)
    check(MawTransition.scale(.5f) == .99f)
    check(MawTransition.scale(1f) == 1f)

    // Outgoing content recedes; the navigation owner supplies the opaque floor
    // around the scaled page. Central content must remain covered on phones/tablets.
    check(MawTransition.backgroundScale(0f) == 1f)
    check(MawTransition.backgroundScale(.5f) == .99f)
    check(MawTransition.backgroundScale(1f) == .98f)
    for (width in listOf(320, 411, 1024)) {
        var previousScale = 1f
        for (frame in 0..120) {
            val p = frame / 120f
            val scale = MawTransition.backgroundScale(p)
            val offset = MawTransition.parallax(width, p)
            check(scale in .98f..previousScale)
            previousScale = scale
            val left = width * (1f - scale) / 2f + offset
            val right = width * (1f + scale) / 2f - offset
            check(left < width * .1f && right > width * .9f)
        }
    }
    println("Material transition checks passed")
}
