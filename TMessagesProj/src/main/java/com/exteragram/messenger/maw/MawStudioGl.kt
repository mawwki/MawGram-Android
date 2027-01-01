package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLSurface
import android.opengl.GLES20.*
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import android.view.View
import org.telegram.messenger.FileLog
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import kotlin.math.roundToInt

/** EGL contexts and linked programs belong to the wallpaper, not to a particular chat. */
internal object MawStudioGl {
    const val WALLPAPER = 0
    const val PREVIEW = 1
    const val SNAPSHOT = 2
    private const val IDLE_MS = 5000L
    private val main = Handler(Looper.getMainLooper())
    private var worker: Worker? = null
    private val local = ThreadLocal<Renderer>()
    private val streams = Array(3) { Stream() }
    private val owners = java.util.WeakHashMap<View, Array<Stream>>()
    private fun allStreams(): List<Stream> = streams.toList() + owners.values.flatMap { it.toList() }
    private val filtering = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()

    private data class Frame(
        val width: Int, val height: Int, val style: Int, val accent: Int, val dark: Boolean, val phase: Float
    )

    private data class Image(val frame: Frame, val bitmap: Bitmap) {
        fun matches(style: Int, accent: Int, dark: Boolean, w: Float, h: Float) =
            frame.style == style && frame.accent == accent && frame.dark == dark &&
                fits(bitmap, w, h)
    }

    private fun fits(bitmap: Bitmap, w: Float, h: Float) = !bitmap.isRecycled &&
        kotlin.math.abs(bitmap.width * h - bitmap.height * w) < w + h

    // Borrow a completed front without pinning the recording view or keeping its pixels past trim.
    private var wallpaper: WeakReference<Image>? = null

    private fun cachedFrame(style: Int, accent: Int, dark: Boolean, width: Int, height: Int): Bitmap? {
        val w = width.toFloat()
        val h = height.toFloat()
        return wallpaper?.get()?.takeIf { it.matches(style, accent, dark, w, h) }?.bitmap
            ?: MawGlass.cachedStudioFrame(style, accent, dark)?.takeIf { fits(it, w, h) }
    }

    private class Worker {
        val handler = Handler(HandlerThread("MawStudioGL", Process.THREAD_PRIORITY_DISPLAY)
            .apply { start() }.looper)
        var windows = 0
        var lastReadback = -1L

        fun discardBuffer(keepSnapshot: Boolean = false) {
            handler.post { cleanup { if (!keepSnapshot || !compactBuffer()) releaseBuffer() } }
        }

        fun stop() {
            handler.post { releaseGl() }
            handler.looper.quitSafely()
        }
    }

    @Synchronized private fun acquireWindow(): Worker =
        (worker ?: Worker().also { worker = it }).also { it.windows++ }

    @Synchronized private fun releaseWindow(owner: Worker) {
        if (--owner.windows == 0 && owner !== worker) owner.stop()
    }

    // Snapshots arrive from the blur worker. Serialize submission with shutdown so
    // any accepted task, including a pending snapshot, is drained before EGL teardown.
    @Synchronized private fun dispatch(task: Runnable) {
        val owner = worker ?: Worker().also { worker = it }
        owner.handler.post(task)
        if (owner.lastReadback < 0L) main.postDelayed(idle, IDLE_MS)
        owner.lastReadback = SystemClock.uptimeMillis()
    }

    // A window shares its wallpaper front; previews keep their own stream. Neither
    // views nor mutable request fields are read on the EGL thread.
    private class Stream {
        val frames = AsyncRenderEngine.Frames<Image>(::dispatch)
        val quality = StudioResolution()
        val consumers = java.util.WeakHashMap<View, Boolean>()
        var requested: Frame? = null
        var failedAt = -IDLE_MS
        var touched = -IDLE_MS

        fun clear() {
            frames.clear()
            requested = null
            touched = -IDLE_MS
            consumers.clear()
        }
    }

    private val ownerLifecycle = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            v.removeOnAttachStateChangeListener(this)
            owners.remove(v)?.forEach { it.clear() }
        }
    }

    fun trimMemory(background: Boolean) {
        wallpaper = null
        streams.forEach { it.clear() }
        for ((view, layers) in owners) {
            if (background || !view.isAttachedToWindow || !view.isShown) layers.forEach { it.clear() }
        }
        trimWorker(background)
    }

    @Synchronized private fun trimWorker(background: Boolean) {
        val owner = worker ?: return
        if (background) {
            main.removeCallbacks(idle)
            worker = null
            // Surface callbacks may still owe Android a synchronous detach.
            if (owner.windows == 0) owner.stop()
        } else {
            // Navigation also trims foreground bitmaps after closing a chat.
            // The next surface still needs this context's linked programs.
            owner.discardBuffer(keepSnapshot = owner.windows > 0)
        }
    }

    private fun renderer() = local.get() ?: Renderer().also { local.set(it) }

    private fun releaseGl() {
        local.get()?.close()
        local.remove()
    }

    private inline fun cleanup(action: Renderer.() -> Unit) {
        try {
            local.get()?.action()
        } catch (error: Exception) {
            // The native window or context may have been lost during teardown.
            FileLog.e(error)
            releaseGl()
        }
    }

    private val idle = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            var busy = false
            for (s in allStreams()) {
                if (s.frames.pending || now - s.touched < IDLE_MS) busy = true else s.clear()
            }
            synchronized(this@MawStudioGl) {
                val owner = worker ?: return
                if (busy || now - owner.lastReadback < IDLE_MS) main.postDelayed(this, IDLE_MS)
                else {
                    owner.lastReadback = -1L
                    owner.discardBuffer()
                }
            }
        }
    }

    private fun render(frame: Frame): Image? {
        try {
            return Image(frame, renderer().render(frame))
        } catch (e: Exception) {
            FileLog.e(e)
        } catch (_: OutOfMemoryError) {
            // Discard the pbuffer and pixel storage before another request.
        }
        releaseGl()
        return null
    }

    /** With no canvas, stage the same image for an imminent transition. */
    fun draw(canvas: Canvas?, w: Float, h: Float, accent: Int, dark: Boolean, style: Int,
             phase: Float, view: View?, stream: Int, quality: StudioResolution, live: Boolean): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        if (w <= 0f || h <= 0f) return false
        val owner = if (stream == WALLPAPER) view?.rootView else view
        val s = if (owner == null) streams[stream] else owners.getOrPut(owner) {
            owner.addOnAttachStateChangeListener(ownerLifecycle)
            Array(3) { Stream() }
        }[stream]
        val resolution = if (stream == WALLPAPER) s.quality else quality
        val scale = if (stream == SNAPSHOT) 1f else resolution.scale
        val width = (w * scale).roundToInt()
        val height = (h * scale).roundToInt()
        if (width <= 0 || height <= 0 || width.toLong() * height > 12_000_000L) return false
        if (view != null) s.consumers[view] = true
        val now = SystemClock.uptimeMillis()
        s.touched = now
        val image = s.frames.front?.takeIf { it.matches(style, accent, dark, w, h) }
        val front = image?.bitmap ?: if (canvas != null && stream == WALLPAPER) {
            cachedFrame(style, accent, dark, w.roundToInt(), h.roundToInt())
        } else null
        if (canvas != null && front != null) {
            destination.set(0f, 0f, w, h)
            canvas.drawBitmap(front, null, destination, filtering)
            if (image != null && !live) return true
        }
        val request = Frame(width, height, style, accent, dark, phase)
        if (request != s.requested && now - s.failedAt >= IDLE_MS) {
            val previousPhase = if (canvas == null) null else image?.frame?.phase
            s.requested = request
            s.frames.submit({ render(request) }) { result ->
                if (result == null) {
                    s.failedAt = SystemClock.uptimeMillis()
                    if (request == s.requested) s.requested = null
                    // An EGL failure does not invalidate a prepared Canvas shader.
                    if (Build.VERSION.SDK_INT >= 33) {
                        for (consumer in s.consumers.keys) {
                            if (consumer is MawStudioBackdrop) consumer.rendererPrepared()
                            MawStudio.invalidateOnFrame(consumer)
                        }
                    }
                } else {
                    if (stream == WALLPAPER) wallpaper = WeakReference(result)
                    if (previousPhase != null && previousPhase != request.phase) {
                        resolution.presented(System.nanoTime(), MawStudio.frameRate())
                    }
                    for (consumer in s.consumers.keys) {
                            if (consumer is MawStudioBackdrop) consumer.rendererPrepared()
                            MawStudio.invalidateOnFrame(consumer)
                        }
                }
            }
        }
        return front != null
    }

    /** One small, immutable blur input on the backdrop worker, independent of the animated front buffer. */
    fun snapshot(w: Int, h: Int, design: Int, color: Int, night: Boolean, time: Float): Bitmap? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val result = FutureTask {
            val image = render(Frame(w, h, design, color, night, time))
            image?.bitmap
        }
        dispatch(result)
        return try {
            result.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (e: Exception) {
            FileLog.e(e)
            null
        }
    }

    private class Program(val id: Int) {
        val res = glGetUniformLocation(id, "u_res")
        val phase = glGetUniformLocation(id, "u_phase")
        val rotation = glGetUniformLocation(id, "u_rotation")
        val dark = glGetUniformLocation(id, "u_dark")
        val palette = glGetUniformLocation(id, "u_palette[0]")
    }

    /** SurfaceHolder owns the native window. A window leases the shared context until close. */
    class Window(
        private val surface: Surface,
        private val failed: () -> Unit,
        private val presented: (Int, Int, Int, Int, Boolean, Float) -> Unit
    ) {
        private val owner = acquireWindow()
        private val frames = AsyncRenderEngine.Frames<Frame> { owner.handler.post(it) }
        private var requested: Frame? = null
        private var closed = false

        fun bufferChanged() {
            // A -> B -> A can supersede B before its first swap. Stationary A must
            // still be delivered for the new buffer, even with identical uniforms.
            frames.clear()
            requested = null
        }

        fun draw(width: Int, height: Int, style: Int, accent: Int, dark: Boolean, phase: Float) {
            if (closed || width <= 0 || height <= 0) return
            val request = Frame(width, height, style, accent, dark, phase)
            if (request == requested) return
            requested = request
            frames.submit({ renderer().swap(surface, request) }) { result ->
                if (result == null) {
                    close()
                    failed()
                } else {
                    if (requested === request) requested = result
                    presented(result.width, result.height, result.style, result.accent, result.dark, result.phase)
                }
            }
        }

        fun close() {
            if (closed) return
            closed = true
            frames.clear()
            // surfaceDestroyed must return with no producer touching this window.
            // Drain just this binding, ahead of unrelated previews and snapshots.
            val detached = CountDownLatch(1)
            owner.handler.postAtFrontOfQueue {
                try {
                    cleanup { detach(surface) }
                } finally {
                    detached.countDown()
                }
            }
            var interrupted = false
            while (detached.count != 0L) {
                try {
                    detached.await()
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            releaseWindow(owner)
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private class Renderer {
        private class Target(val egl: EGLSurface, val width: Int, val height: Int)
        private val targets = java.util.IdentityHashMap<Surface, Target>()
        private val extent = IntArray(2)
        private var display = EGL_NO_DISPLAY
        private var context = EGL_NO_CONTEXT
        private var current = EGL_NO_SURFACE
        private var pbuffer = EGL_NO_SURFACE
        private lateinit var config: EGLConfig
        private var surfaceWidth = 0
        private var surfaceHeight = 0
        private var pixels: ByteBuffer? = null
        private val palette = StudioPalette()
        private val rotation = StudioRotation()
        private val programs = arrayOfNulls<Program>(6)
        private val windowPrograms = arrayOfNulls<Program>(6)
        private val vertices = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)); position(0) }

        private fun init() {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
            check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0))
            val attrs = intArrayOf(EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE,
                EGL_PBUFFER_BIT or EGL_WINDOW_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE)
            val choices = arrayOfNulls<EGLConfig>(1)
            check(eglChooseConfig(display, attrs, 0, choices, 0, 1, IntArray(1), 0))
            config = checkNotNull(choices[0])
            context = eglCreateContext(display, config, EGL_NO_CONTEXT,
                intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE), 0)
            check(context != EGL_NO_CONTEXT)
        }

        private fun bind(surface: EGLSurface) {
            if (surface == current) return
            check(eglMakeCurrent(display, surface, surface, if (surface == EGL_NO_SURFACE) EGL_NO_CONTEXT else context))
            current = surface
        }

        fun detach(window: Surface) {
            val target = targets[window] ?: return
            if (current == target.egl) bind(EGL_NO_SURFACE)
            eglDestroySurface(display, target.egl)
            targets.remove(window)
        }

        fun releaseBuffer() {
            if (pbuffer == EGL_NO_SURFACE) return
            if (current == pbuffer) bind(EGL_NO_SURFACE)
            eglDestroySurface(display, pbuffer)
            pbuffer = EGL_NO_SURFACE
            surfaceWidth = 0
            surfaceHeight = 0
            pixels = null
        }

        // Keep the small live glass readback across foreground navigation. A
        // larger preview buffer still yields its memory immediately on trim.
        fun compactBuffer() = surfaceWidth <= MawGlass.BACKDROP_SIZE && surfaceHeight <= MawGlass.BACKDROP_SIZE

        private fun windowTarget(window: Surface, request: Frame): Target {
            targets[window]?.let {
                if (it.width == request.width && it.height == request.height) {
                    bind(it.egl)
                    return it
                }
                detach(window)
            }
            check(window.isValid)
            val surface = eglCreateWindowSurface(display, config, window, intArrayOf(EGL_NONE), 0)
            check(surface != EGL_NO_SURFACE)
            try {
                bind(surface)
                // SurfaceHolder and EGL have independent resize notifications. The bound
                // drawable is authoritative for both projection and first-frame readiness.
                check(eglQuerySurface(display, surface, EGL_WIDTH, extent, 0))
                check(eglQuerySurface(display, surface, EGL_HEIGHT, extent, 1))
                check(extent[0] > 0 && extent[1] > 0)
                return Target(surface, extent[0], extent[1]).also { targets[window] = it }
            } catch (e: Exception) {
                if (surface == current) bind(EGL_NO_SURFACE)
                eglDestroySurface(display, surface)
                throw e
            }
        }

        private fun program(style: Int, window: Boolean): Program {
            val cache = if (window) windowPrograms else programs
            cache[style - 1]?.let { return it }
            val id = glCreateProgram()
            val ok = IntArray(1)
            fun attach(type: Int, code: String) {
                val shader = glCreateShader(type)
                glShaderSource(shader, code)
                glCompileShader(shader)
                glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { glGetShaderInfoLog(shader) }
                glAttachShader(id, shader)
                glDeleteShader(shader)
            }
            attach(GL_VERTEX_SHADER, "attribute vec2 p; void main(){ gl_Position=vec4(p,0.,1.); }")
            attach(GL_FRAGMENT_SHADER, MawStudio.source(style, false, window))
            glBindAttribLocation(id, 0, "p")
            glLinkProgram(id)
            glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { glGetProgramInfoLog(id) }
            return Program(id).also { cache[style - 1] = it }
        }

        fun prepareWindow(style: Int) {
            program(style, true)
        }

        private fun draw(s: Frame, window: Boolean) {
            val p = program(s.style, window)
            glViewport(0, 0, s.width, s.height)
            glUseProgram(p.id)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, vertices)
            glUniform2f(p.res, s.width.toFloat(), s.height.toFloat())
            glUniform1f(p.phase, s.phase)
            if (p.rotation >= 0) {
                rotation.update(s.phase)
                glUniform4fv(p.rotation, 1, rotation.values, 0)
            }
            glUniform1f(p.dark, if (s.dark) 1f else 0f)
            palette.update(s.accent, s.dark)
            glUniform3fv(p.palette, 6, palette.colors, 0)
            glDrawArrays(GL_TRIANGLES, 0, 3)
        }

        fun swap(window: Surface, request: Frame): Frame {
            MawStudio.prepare(request.style)
            if (display == EGL_NO_DISPLAY) init()
            val target = windowTarget(window, request)
            val actual = if (target.width == request.width && target.height == request.height) request
                else request.copy(width = target.width, height = target.height)
            draw(actual, true)
            // EGL can enqueue a buffer even when the GLES draw itself failed.
            check(glGetError() == GL_NO_ERROR)
            check(eglSwapBuffers(display, target.egl))
            return actual
        }

        fun render(s: Frame): Bitmap {
            MawStudio.prepare(s.style)
            if (display == EGL_NO_DISPLAY) init()
            val width = s.width
            val height = s.height
            // Previews and snapshots share storage, but each draw sets its own viewport.
            if (width > surfaceWidth || height > surfaceHeight) {
                releaseBuffer()
                pbuffer = eglCreatePbufferSurface(display, config,
                    intArrayOf(EGL_WIDTH, width, EGL_HEIGHT, height, EGL_NONE), 0)
                check(pbuffer != EGL_NO_SURFACE)
                surfaceWidth = width
                surfaceHeight = height
                pixels = ByteBuffer.allocateDirect(width * height * 4)
            }
            bind(pbuffer)
            draw(s, false)
            // HWUI may retain old fronts in recorded display lists after the atomic swap.
            val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val buffer = checkNotNull(pixels)
            buffer.clear()
            glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, buffer)
            check(glGetError() == GL_NO_ERROR)
            buffer.rewind()
            output.copyPixelsFromBuffer(buffer)
            return output
        }

        fun close() {
            if (display == EGL_NO_DISPLAY) return
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
            for (target in targets.values) eglDestroySurface(display, target.egl)
            targets.clear()
            if (pbuffer != EGL_NO_SURFACE) eglDestroySurface(display, pbuffer)
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
            eglTerminate(display)
            eglReleaseThread()
            current = EGL_NO_SURFACE
            pbuffer = EGL_NO_SURFACE
            context = EGL_NO_CONTEXT
            display = EGL_NO_DISPLAY
            pixels = null
            programs.fill(null)
            windowPrograms.fill(null)
        }
    }
}
