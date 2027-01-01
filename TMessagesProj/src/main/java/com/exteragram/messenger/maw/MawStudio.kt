package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.random.Random
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog

/** Shared state for the direct chat surface, accelerated window layers and previews. */
internal object MawStudio : MawFrameClock.Timeline {
    private val randomStyle = Random.nextInt(1, 7)
    private val clock = StudioClock()
    private class Fallback {
        val paint = Paint()
        val palette = StudioPalette()
        var color = Color.BLACK
    }
    private val fallbacks = ThreadLocal.withInitial { Fallback() }
    private var lastAccentOption = ""
    private var customAccent: Int? = null
    private val commonSource by lazy { readSource("common") }
    private val effects = Array(6) { i -> lazy { readSource((i + 1).toString()) } }

    private fun readSource(name: String): String =
        ApplicationLoader.applicationContext.assets.open("shaders/maw_studio/$name.glsl")
            .bufferedReader().use { it.readText() }

    internal fun source(style: Int, agsl: Boolean, window: Boolean = false): String =
        StudioShader.source(commonSource, effects[style - 1].value, agsl, window)

    /** Snapshot and offscreen EGL workers prepare the corresponding hardware Canvas program. */
    fun prepare(style: Int) {
        if (Build.VERSION.SDK_INT >= 33) CanvasShader.prepare(style)
    }

    /** A cached blur layer must not record a temporary fallback as its final static frame. */
    fun prepared(style: Int) = Build.VERSION.SDK_INT >= 33 && style in 1..6 && CanvasShader.prepared(style)

    fun style(): Int {
        val selected = MawConfig.intValue("maw_studio_bg_style")
        if (selected == 0 || MawVideoBgView.isActive()) return 0
        return when (selected) {
            -1 -> randomStyle
            in 1..6 -> selected
            else -> 0
        }
    }

    fun active() = style() != 0

    private fun motionAllowed() = !MawConfig.boolValue("maw_opt_static_md3e") &&
        !MawMotion.systemReducedMotion() && MawMotion.enabled()

    private fun speed() = MawConfig.intValue("maw_studio_bg_speed").coerceIn(0, 220)

    // Navigation shares the live window frame; it neither freezes the clock nor
    // swaps in an asynchronous screenshot. Keep the host callbacks source-compatible.
    fun snapshotRevision() = 0L
    fun hasTransitionFrame() = false
    fun transitionFrozen() = false
    @JvmStatic fun beginTransition(owner: Any) {}
    @JvmStatic fun endTransition(owner: Any) {}

    fun moving() = motionAllowed() && (!active() || speed() > 0)

    fun frameRate() = MawFrameClock.refreshRate()

    override fun onResume() = clock.pause()

    override fun onFrame(frameTimeNanos: Long) {
        clock.phaseNanos(frameTimeNanos, if (motionAllowed()) speed() else 0)
    }

    fun phase(): Float = clock.phase

    // Quality feedback belongs to the producer, just like its shader and buffers.
    // A settings preview must never change the resolution of another surface.
    private val qualities = WeakHashMap<View, Array<StudioResolution>>()
    private val standaloneQualities = ThreadLocal.withInitial { Array(3) { StudioResolution() } }
    fun canRender(view: View) = MawFrameClock.canRender(view)
    fun invalidateOnFrame(view: View) = MawFrameClock.invalidateOnFrame(view, this)

    fun accent(follow: Int): Int {
        val option = MawConfig.stringValue("maw_studio_bg_accent")
        if (option != lastAccentOption) {
            lastAccentOption = option
            customAccent = if (option.isEmpty()) null else {
                if (option.length == 7 && option[0] == '#') {
                    option.substring(1).toIntOrNull(16)?.or(Color.BLACK)
                } else null
            }
        }
        return customAccent ?: (if (lastAccentOption.isNotEmpty() || Color.alpha(follow) == 0) {
            0xff7cc6e8.toInt()
        } else follow)
    }

    fun dark(follow: Boolean) = when (MawConfig.intValue("maw_studio_bg_theme")) {
        1 -> true
        2 -> false
        else -> follow
    }

    private fun previewStyle(style: Int) = if (style == -1) randomStyle else style.coerceIn(1, 6)

    fun paint(canvas: Canvas, w: Float, h: Float, accent: Int, dark: Boolean, view: View? = null) {
        val design = style()
        if (design == 0) return
        draw(
            canvas, w, h, accent(accent), dark(dark), design, phase(), view,
            if (canvas.isHardwareAccelerated || view != null) MawStudioGl.WALLPAPER else MawStudioGl.SNAPSHOT
        )
    }

    /** Readiness belongs to the same root, palette and producer used by drawing. */
    fun prepareFrame(view: View): Boolean {
        val design = style()
        if (design == 0 || prepared(design)) return true
        val anchor = MawBackdropAnchor.of(view)
        val owner = view.rootView
        val quality = qualities.getOrPut(owner) { Array(3) { StudioResolution() } }[MawStudioGl.WALLPAPER]
        return MawStudioGl.draw(null, anchor.width.toFloat(), anchor.height.toFloat(),
            accent(MawGlass.accentColor()), dark(MawGlass.isDarkTheme()), design, phase(), view,
            MawStudioGl.WALLPAPER, quality, false)
    }

    fun paintPreview(canvas: Canvas, view: View, style: Int) {
        if (style == 0) return
        paintPreview(
            canvas, view.width.toFloat(), view.height.toFloat(),
            MawGlass.accentColor(), MawGlass.isDarkTheme(), style, phase(), view
        )
        if (motionAllowed() && speed() > 0) invalidateOnFrame(view)
    }

    fun paintPreview(
        canvas: Canvas, width: Float, height: Float, accent: Int, dark: Boolean,
        style: Int, phase: Float, view: View? = null
    ) {
        draw(canvas, width, height, accent(accent), dark(dark), previewStyle(style), phase, view, MawStudioGl.PREVIEW)
    }

    private fun draw(
        canvas: Canvas, w: Float, h: Float, accent: Int, dark: Boolean, style: Int,
        phase: Float, view: View?, stream: Int
    ) {
        if (w <= 0f || h <= 0f) return
        val owner = if (stream == MawStudioGl.WALLPAPER) view?.rootView else view
        val resolution = if (owner == null) standaloneQualities.get()!![stream]
            else qualities.getOrPut(owner) { Array(3) { StudioResolution() } }[stream]
        val live = view == null || canRender(view)
        val scale = if (stream == MawStudioGl.SNAPSHOT) 1f else resolution.scale
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated &&
            CanvasShader.draw(canvas, w, h, accent, dark, style, phase, scale, view, resolution, live,
                stream == MawStudioGl.WALLPAPER)
        ) return
        if (MawStudioGl.draw(canvas, w, h, accent, dark, style, phase, view, stream, resolution, live)) return
        val fallback = fallbacks.get()!!
        if (fallback.palette.update(accent, dark)) {
            val p = fallback.palette.colors
            fallback.color = Color.rgb(
                (p[0] * 255f).roundToInt(), (p[1] * 255f).roundToInt(), (p[2] * 255f).roundToInt()
            )
        }
        fallback.paint.color = fallback.color
        canvas.drawRect(0f, 0f, w, h, fallback.paint)
    }

    fun trimMemory(background: Boolean) {
        if (background) clock.pause()
        qualities.keys.removeAll { background || !it.isAttachedToWindow || !it.isShown }
        if (Build.VERSION.SDK_INT >= 33) CanvasShader.trimMemory(background)
        MawStudioGl.trimMemory(background)
    }

    @RequiresApi(33)
    private object CanvasShader {
        private val layers = WeakHashMap<View, Layer>()
        private val previews = WeakHashMap<View, Layer>()
        private val rotation = StudioRotation()
        private val programs = Array(6) { i ->
            lazy {
                try {
                    Entry(i + 1)
                } catch (error: Exception) {
                    FileLog.e(error)
                    null
                }
            }
        }

        fun prepare(style: Int) {
            programs[style - 1].value
        }

        fun prepared(style: Int) = program(style) != null

        private fun program(style: Int): Entry? {
            val program = programs[style - 1]
            return if (program.isInitialized()) program.value else null
        }

        fun trimMemory(background: Boolean) {
            trim(layers, background)
            trim(previews, background)
        }

        private fun trim(targets: WeakHashMap<View, Layer>, background: Boolean) {
            val iterator = targets.entries.iterator()
            while (iterator.hasNext()) {
                val (view, layer) = iterator.next()
                if (background || !view.isAttachedToWindow || !view.isShown) {
                    layer.node.discardDisplayList()
                    view.invalidate()
                    iterator.remove()
                }
            }
        }

        private class Layer {
            val node = RenderNode("MawStudio").apply {
                setUseCompositingLayer(true, Paint(Paint.FILTER_BITMAP_FLAG))
            }
            var time = Float.NaN
            var color = 0
            var night = false
            var design = 0
            var outputWidth = 0f
            var outputHeight = 0f
        }

        private class Entry(style: Int) {
            val shader = RuntimeShader(source(style, agsl = true))
            val palette = StudioPalette()
            val dimensions = FloatArray(2)
            val paint = Paint().also { it.shader = shader }
            var lastPhase = Float.NaN
            var lastDark = -1
        }

        fun draw(
            canvas: Canvas, w: Float, h: Float, accent: Int, dark: Boolean, style: Int, phase: Float,
            scale: Float, view: View?, resolution: StudioResolution, live: Boolean, window: Boolean
        ): Boolean {
            // Never wait for compilation in a traversal. The fallback EGL request
            // also prepares the program and invalidates its owner on completion.
            val entry = program(style) ?: return false
            try {
                val owner = view?.let { if (window) it.rootView else it }
                val targets = if (window) layers else previews
                val layer = owner?.let { targets.getOrPut(it) { Layer() } }
                val width = maxOf(1, (w * scale).roundToInt())
                val height = maxOf(1, (h * scale).roundToInt())
                if (layer != null && layer.node.hasDisplayList() && layer.design == style &&
                    layer.color == accent && layer.night == dark && layer.node.width == width &&
                    layer.node.height == height && layer.outputWidth == w && layer.outputHeight == h &&
                    (!live || layer.time == phase)) {
                    canvas.drawRenderNode(layer.node)
                    return true
                }
                val advancing = layer != null && layer.time.isFinite() && layer.time != phase
                // Uniforms are set on the UI thread. HWUI records the current native
                // shader in each draw, so owners retain independent display lists.
                with(entry) {
                    if (width.toFloat() != dimensions[0] || height.toFloat() != dimensions[1]) {
                        dimensions[0] = width.toFloat()
                        dimensions[1] = height.toFloat()
                        shader.setFloatUniform("u_res", dimensions)
                    }
                    if (phase != lastPhase) {
                        shader.setFloatUniform("u_phase", phase)
                        rotation.update(phase)
                        shader.setFloatUniform("u_rotation", rotation.values)
                        lastPhase = phase
                    }
                    val darkValue = if (dark) 1 else 0
                    if (darkValue != lastDark) {
                        shader.setFloatUniform("u_dark", darkValue.toFloat())
                        lastDark = darkValue
                    }
                    if (palette.update(accent, dark)) shader.setFloatUniform("u_palette", palette.colors)
                    if (layer == null) {
                        val save = canvas.save()
                        canvas.scale(w / width, h / height)
                        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                        canvas.restoreToCount(save)
                    } else {
                        val node = layer.node
                        node.setPosition(0, 0, width, height)
                        node.pivotX = 0f
                        node.pivotY = 0f
                        node.scaleX = w / width
                        node.scaleY = h / height
                        val recording = node.beginRecording(width, height)
                        try {
                            recording.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                        } finally {
                            node.endRecording()
                        }
                        layer.design = style
                        layer.outputWidth = w
                        layer.outputHeight = h
                        layer.time = phase
                        layer.color = accent
                        layer.night = dark
                        if (live && advancing) resolution.presented(System.nanoTime(), frameRate())
                        canvas.drawRenderNode(node)
                    }
                }
                return true
            } catch (error: Exception) {
                val owner = if (window) view?.rootView else view
                owner?.let { (if (window) layers else previews).remove(it)?.node?.discardDisplayList() }
                FileLog.e(error)
                return false
            }
        }
    }
}
