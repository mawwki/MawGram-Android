package com.exteragram.messenger.maw

import java.io.File
import kotlin.math.PI
import kotlin.math.abs

// Run together with MawStudioModel.kt. Optional output folder for check_maw_studio.py.
fun main(args: Array<String>) {
    val clock = StudioClock()
    var now = 1000L
    check(clock.phase(now, 100) == 0f)
    fun advance(ms: Long, speed: Int): Float {
        now += ms
        return clock.phase(now, speed)
    }
    // At 1x a quarter loop takes 3.5s. Multiple layers on the same frame share time.
    repeat(35) { advance(100, 100) }
    check(abs(clock.phase(now, 100) - PI / 2) < 1e-6)
    val paused = advance(16, 0)
    check(advance(500_000, 0) == paused)
    repeat(35) { advance(50, 200) }
    check(abs(clock.phase(now, 200) - PI) < 1e-6)
    repeat(70) { advance(100, 100) }
    check(abs(clock.phase(now, 100)) < 1e-5)
    // No large jump after wake-up. Out-of-range imported speeds are clamped.
    check(abs(advance(10_000, 700) - PI * 2 * 220 / 14000) < 1e-6)
    val before = clock.phase(now, 100)
    check(advance(16, -1) == before)

    // Choreographer can run at a multiple of the selected wallpaper rate.
    for (hz in listOf(60, 90, 120)) for (fps in listOf(15, 24, 30, 45, 60)) {
        val pacing = StudioFramePacer()
        val ticks = (0 until 5 * hz).count { pacing.due(it * 1_000_000_000L / hz, fps) }
        check(abs(ticks - 5 * fps) <= 1) { "$ticks at $fps/$hz" }
    }
    val quality = StudioResolution()
    var ns = 0L
    fun frames(count: Int, actual: Int, requested: Int = 60) {
        repeat(count) {
            ns += 1_000_000_000L / actual
            quality.presented(ns, requested)
        }
    }
    frames(180, 60)
    check(quality.scale == .8f)
    frames(90, 30)
    check(quality.scale < .8f)
    frames(100, 15)
    check(quality.scale == .5f)
    ns += 10_000_000_000L
    frames(240, 15, 15)
    check(quality.scale == .8f)
    frames(600, 60)
    check(quality.scale == .8f)
    val palette = StudioPalette()
    palette.update(0xff7cc6e8.toInt(), true)
    check(palette.colors[0] < palette.colors[2])
    check(palette.colors[12] > 0.9f)
    palette.update(0xff808080.toInt(), false)
    check(abs(palette.colors[0] - 0.94f) < 1e-6)
    for (i in 0 until 18 step 3) check(palette.colors[i] == palette.colors[i + 2])
    if (args.isNotEmpty()) {
        val out = File(args[0]).apply { mkdirs() }
        val src = File("TMessagesProj/src/main/assets/shaders/maw_studio")
        val shared = File(src, "common.glsl").readText()
        for (style in 1..6) {
            val body = File(src, "$style.glsl").readText()
            File(out, "$style.window").writeText(StudioShader.source(shared, body, false, window = true))
            for (agsl in listOf(true, false)) {
                val suffix = if (agsl) "agsl" else "glsl"
                File(out, "$style.$suffix").writeText(StudioShader.source(shared, body, agsl))
            }
        }
        for (color in listOf("7CC6E8", "E88B6A")) for (mode in 0..1) {
            palette.update(color.toInt(16), mode == 1)
            File(out, "$color-$mode").writeText(palette.colors.joinToString(" "))
        }
    }
    println("Studio pacing, adaptive resolution, clock and palette checks passed")
}
