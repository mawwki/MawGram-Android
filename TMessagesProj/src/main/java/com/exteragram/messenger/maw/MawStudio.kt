package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import android.view.Choreographer
import android.view.Display
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.random.Random
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.NotificationCenter

/** Shared state for the direct chat surface, accelerated window layers and previews. */
internal object MawStudio {
    private val randomStyle = Random.nextInt(1, 7)
    private val clock = StudioClock()
    private val paint = Paint()
    private val fallbackPalette = StudioPalette()
    private var fallbackColor = Color.BLACK
    private var lastAccentOption = ""
    private var customAccent: Int? = null
    private val commonSource by lazy { readSource("common") }
    private val effects = Array(6) { i -> lazy { readSource((i + 1).toString()) } }

    private fun readSource(name: String): String =
        ApplicationLoader.applicationContext.assets.open("shaders/maw_studio/$name.glsl")
            .bufferedReader().use { it.readText() }

    internal fun source(style: Int, agsl: Boolean, window: Boolean = false): String =
        StudioShader.source(commonSource, effects[style - 1].value, agsl, window)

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

    fun moving() = motionAllowed() && (!active() || speed() > 0)

    fun frameRate() = MawConfig.intValue("maw_studio_bg_fps").coerceIn(10, 60)
    fun frameMs(): Long = 1000L / frameRate()

    fun phase(): Float {
        val now = SystemClock.uptimeMillis()
        return clock.phase(now, if (motionAllowed()) speed() else 0)
    }

    private val visibleRect = Rect()
    private val callbacks = WeakHashMap<View, Frame>()
    private val quality = Array(3) { StudioResolution() }

    fun canRender(view: View): Boolean {
        if (!view.isAttachedToWindow || !view.isShown || view.windowVisibility != View.VISIBLE ||
            !view.hasWindowFocus() || !ApplicationLoader.isScreenOn || view.display?.state != Display.STATE_ON ||
            !view.getGlobalVisibleRect(visibleRect)) return false
        var current: View? = view
        while (current != null) {
            if (current.alpha <= 0f || (current is MawStudioBackdrop && current.studioPaused)) return false
            current = current.parent as? View
        }
        return true
    }

    // A single outstanding callback per view. Re-arm on focus or screen wake even if
    // Android reuses a display list and never calls onDraw after dismissing a dialog.
    fun invalidateOnFrame(view: View) {
        if (!view.isAttachedToWindow) return
        callbacks.getOrPut(view) { Frame(view) }.request()
    }

    private class Frame(view: View) : Choreographer.FrameCallback, View.OnAttachStateChangeListener,
        ViewTreeObserver.OnWindowFocusChangeListener, ViewTreeObserver.OnPreDrawListener,
        NotificationCenter.NotificationCenterDelegate {
        private val target = WeakReference(view)
        private val choreographer = Choreographer.getInstance()
        private val pacing = StudioFramePacer()
        private var scheduled = false
        private var awaitingVisibility = false

        init {
            view.addOnAttachStateChangeListener(this)
            view.viewTreeObserver.addOnWindowFocusChangeListener(this)
            NotificationCenter.getGlobalInstance().addWeakObserver(this, NotificationCenter.screenStateChanged)
        }

        fun request() {
            if (scheduled) return
            scheduled = true
            choreographer.postFrameCallback(this)
        }

        override fun doFrame(time: Long) {
            scheduled = false
            val view = target.get() ?: return
            if (!canRender(view)) {
                // A transition can make the parent temporarily transparent without
                // triggering a new child draw. Observe existing traversals, never poll.
                if (!awaitingVisibility && view.isAttachedToWindow && view.viewTreeObserver.isAlive) {
                    awaitingVisibility = true
                    view.viewTreeObserver.addOnPreDrawListener(this)
                }
                return
            }
            stopWaiting(view)
            if (!pacing.due(time, frameRate())) {
                request()
            } else if (view is MawStudioTexture) {
                view.render()
            } else {
                view.invalidate()
            }
        }

        private fun stopWaiting(view: View) {
            if (!awaitingVisibility) return
            awaitingVisibility = false
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnPreDrawListener(this)
        }

        override fun onPreDraw(): Boolean {
            val view = target.get() ?: return true
            if (canRender(view)) {
                stopWaiting(view)
                request()
            }
            return true
        }

        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) =
            onWindowFocusChanged(ApplicationLoader.isScreenOn)

        override fun onWindowFocusChanged(focused: Boolean) {
            if (focused) request() else {
                choreographer.removeFrameCallback(this)
                scheduled = false
            }
        }

        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) {
            onWindowFocusChanged(false)
            stopWaiting(view)
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.screenStateChanged)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(this)
            view.removeOnAttachStateChangeListener(this)
            callbacks.remove(view)
        }
    }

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
        val resolution = quality[stream]
        val live = view == null || canRender(view)
        val scale = if (stream == MawStudioGl.SNAPSHOT) 1f else resolution.scale
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated &&
            CanvasShader.draw(canvas, w, h, accent, dark, style, phase, scale, view, resolution, live)
        ) return
        if (MawStudioGl.draw(canvas, w, h, accent, dark, style, phase, view, stream, resolution, live)) return
        if (fallbackPalette.update(accent, dark)) {
            val p = fallbackPalette.colors
            fallbackColor = Color.rgb(
                (p[0] * 255f).roundToInt(), (p[1] * 255f).roundToInt(), (p[2] * 255f).roundToInt()
            )
        }
        paint.color = fallbackColor
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    fun trimMemory(background: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) CanvasShader.trimMemory(background)
        if (background) MawStudioGl.trimMemory()
    }

    @RequiresApi(33)
    private object CanvasShader {
        private val entries = arrayOfNulls<Entry>(6)
        private val failed = BooleanArray(6)
        private val layers = WeakHashMap<View, Layer>()
        private val rotation = StudioRotation()

        fun trimMemory(background: Boolean) {
            val iterator = layers.entries.iterator()
            while (iterator.hasNext()) {
                val (view, layer) = iterator.next()
                if (background || !view.isAttachedToWindow || !view.isShown) {
                    layer.node.discardDisplayList()
                    view.invalidate()
                    iterator.remove()
                }
            }
            if (background || layers.isEmpty()) {
                entries.fill(null)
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
            scale: Float, view: View?, resolution: StudioResolution, live: Boolean
        ): Boolean {
            val i = style - 1
            if (failed[i]) return false
            try {
                val layer = view?.let { layers.getOrPut(it) { Layer() } }
                val width = maxOf(1, (w * scale).roundToInt())
                val height = maxOf(1, (h * scale).roundToInt())
                if (layer != null && layer.node.hasDisplayList() && layer.design == style &&
                    layer.color == accent && layer.night == dark && layer.node.width == width &&
                    layer.node.height == height && (!live || layer.time == phase)) {
                    canvas.drawRenderNode(layer.node)
                    return true
                }
                val entry = entries[i] ?: Entry(style).also { entries[i] = it }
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
                        layer.time = phase
                        layer.color = accent
                        layer.night = dark
                        if (live) resolution.presented(System.nanoTime(), frameRate())
                        canvas.drawRenderNode(node)
                    }
                }
                return true
            } catch (error: Exception) {
                failed[i] = true
                entries[i] = null
                FileLog.e(error)
                return false
            }
        }
    }
}
