package com.exteragram.messenger.maw

import java.io.File
import kotlin.math.PI
import kotlin.math.abs

// Run together with MawStudioModel.kt. Optional output folder for check_maw_studio.py.
fun main(args: Array<String>) {
    val clock = StudioClock()
    var now = 1_000_000_000L
    check(clock.phaseNanos(now, 100) == 0f)
    fun advance(ms: Long, speed: Int): Float {
        now += ms * 1_000_000L
        return clock.phaseNanos(now, speed)
    }
    // At 1x a quarter loop takes 3.5s. Multiple layers on the same frame share time.
    repeat(175) { advance(20, 100) }
    check(abs(clock.phaseNanos(now, 100) - PI / 2) < 1e-6)
    val paused = advance(16, 0)
    check(advance(500_000, 0) == paused)
    check(clock.phaseNanos(now, 200) == paused)
    repeat(70) { advance(25, 200) }
    check(abs(clock.phaseNanos(now, 200) - PI) < 1e-6)
    repeat(350) { advance(20, 100) }
    check(abs(clock.phaseNanos(now, 100)) < 1e-5)
    // A blocked traversal must not seek ahead. Clamp elapsed time before applying speed.
    val beforeJank = clock.phaseNanos(now, 100)
    val afterJank = advance(500, 100)
    check(abs(afterJank - beforeJank - .033 * PI / 7) < 1e-6) {
        "A 500ms stall advanced the wallpaper by ${(afterJank - beforeJank) * 7000 / PI} ms"
    }
    val afterLongFrame = advance(4500, 220)
    check(abs(afterLongFrame - afterJank - .0726 * PI / 7) < 1e-6)
    check(clock.phaseNanos(now, 220) == afterLongFrame)
    // A delayed sample from a second layer cannot rewind the clock's time origin.
    check(clock.phaseNanos(now - 20_000_000L, 100) == afterLongFrame)
    check(abs(advance(8, 100) - afterLongFrame - .008 * PI / 7) < 1e-6)
    val beforePause = clock.phaseNanos(now, 100)
    clock.pause()
    check(advance(10_000, 100) == beforePause)
    val before = clock.phaseNanos(now, 100)
    check(advance(16, -1) == before)
    check(advance(10000, 100) == before) { "Movement resumed with elapsed time from speed zero" }
    check(abs(advance(16, 100) - before - .016 * PI / 7) < 1e-6)
    for (hz in listOf(60, 90, 120, 144)) {
        val timed = StudioClock()
        timed.phaseNanos(0, 100)
        for (i in 1..hz * 7) timed.phaseNanos(i * 1_000_000_000L / hz, 100)
        check(abs(timed.phaseNanos(7_000_000_000L, 100) - PI) < 1e-5) { "Different speed at $hz Hz" }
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
    check(quality.scale == .75f)
    frames(90, 30)
    check(quality.scale < .75f)
    frames(100, 15)
    check(quality.scale == .5f)
    ns += 10_000_000_000L
    frames(240, 15, 15)
    check(quality.scale == .75f)
    frames(600, 60)
    check(quality.scale == .75f)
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
    println("Studio adaptive resolution, nanosecond clock at 60/90/120/144 Hz and palette checks passed")
}
