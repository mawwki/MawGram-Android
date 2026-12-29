package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES20.*
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.View
import org.telegram.messenger.FileLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Direct EGL chat surfaces plus a separate offscreen renderer for snapshots and legacy views. */
internal object MawStudioGl {
    const val WALLPAPER = 0
    const val PREVIEW = 1
    const val SNAPSHOT = 2
    private const val IDLE_MS = 5000L
    private val main = Handler(Looper.getMainLooper())
    private var worker: Handler? = null
    private val local = ThreadLocal<Renderer>()
    private val streams = Array(3) { Stream() }
    private val filtering = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()

    // Only the main thread swaps front and back. There is at most one queued frame per stream.
    private class Stream : Runnable {
        var front: Bitmap? = null
        var back: Bitmap? = null
        var shownStyle = 0
        var shownAccent = 0
        var shownDark = false
        var pending = false
        var dropPending = false
        var width = 0
        var height = 0
        var style = 0
        var accent = 0
        var dark = false
        var phase = -1f
        var failedAt = -IDLE_MS
        val targets = java.util.WeakHashMap<View, Boolean>()
        var touched = 0L
        var quality: StudioResolution? = null

        private val present = Runnable {
            pending = false
            if (dropPending) {
                dropPending = false
                back = null
                for (view in targets.keys) view.invalidate()
            } else if (back == null) {
                failedAt = SystemClock.uptimeMillis()
                style = 0
            } else {
                val old = front
                shownStyle = style
                shownAccent = accent
                shownDark = dark
                front = back
                back = old
                quality?.presented(System.nanoTime(), MawStudio.frameRate())
                for (view in targets.keys) MawStudio.invalidateOnFrame(view)
            }
            targets.clear()
        }

        override fun run() {
            try {
                val gl = local.get() ?: Renderer().also { local.set(it) }
                back = gl.render(this)
            } catch (e: Exception) {
                FileLog.e(e)
                back = null
                releaseGl()
            } catch (e: OutOfMemoryError) {
                back = null
                releaseGl()
            }
            main.post(present)
        }
    }

    fun trimMemory() {
        // A pending back buffer belongs to the EGL thread until present() runs.
        for (stream in streams) {
            stream.front = null
            if (stream.pending) stream.dropPending = true else stream.back = null
            stream.targets.clear()
            stream.touched = -IDLE_MS
        }
        worker?.post { releaseGl() }
    }

    private fun releaseGl() {
        local.get()?.close()
        local.remove()
    }

    private val idle = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            var busy = false
            for (s in streams) {
                if (s.pending || now - s.touched < IDLE_MS) {
                    busy = true
                } else {
                    s.front = null
                    s.back = null
                    s.targets.clear()
                }
            }
            if (busy) main.postDelayed(this, IDLE_MS)
            else {
                worker?.apply {
                    post { releaseGl() }
                    looper.quitSafely()
                }
                worker = null
            }
        }
    }

    fun draw(canvas: Canvas, w: Float, h: Float, accent: Int, dark: Boolean, style: Int,
             phase: Float, view: View?, stream: Int, quality: StudioResolution, live: Boolean): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) return false
        val scale = if (stream == SNAPSHOT) 1f else minOf(.65f, quality.scale)
        val width = (w * scale).roundToInt()
        val height = (h * scale).roundToInt()
        if (width <= 0 || height <= 0 || width.toLong() * height > 12_000_000L) return false
        val s = streams[stream]
        val now = SystemClock.uptimeMillis()
        s.touched = now
        val matches = s.width == width && s.height == height && s.style == style &&
            s.accent == accent && s.dark == dark
        val frame = s.front
        val usable = frame != null && kotlin.math.abs(frame.width * h - frame.height * w) < w + h &&
            style == s.shownStyle && accent == s.shownAccent && dark == s.shownDark
        if (usable) {
            destination.set(0f, 0f, w, h)
            canvas.drawBitmap(frame, null, destination, filtering)
        }
        if (!live && usable) return true
        if (!s.pending && (!matches || s.phase != phase || !usable) && now - s.failedAt >= IDLE_MS) {
            val thread = worker ?: Handler(HandlerThread("MawStudioGL").apply { start() }.looper).also {
                worker = it
                main.postDelayed(idle, IDLE_MS)
            }
            s.quality = quality
            s.width = width
            s.height = height
            s.style = style
            s.accent = accent
            s.dark = dark
            s.phase = phase
            s.pending = true
            thread.post(s)
        }
        if (s.pending && view != null) s.targets[view] = true
        return usable
    }

    /** One small, immutable blur input on the backdrop worker, independent of the animated front buffer. */
    fun snapshot(w: Int, h: Int, design: Int, color: Int, night: Boolean, time: Float): Bitmap? {
        val renderer = Renderer()
        return try {
            renderer.render(Stream().apply {
                width = w
                height = h
                style = design
                accent = color
                dark = night
                phase = time
            })
        } catch (e: Exception) {
            FileLog.e(e)
            null
        } finally {
            renderer.close()
        }
    }

    private class Program(val id: Int) {
        val res = glGetUniformLocation(id, "u_res")
        val phase = glGetUniformLocation(id, "u_phase")
        val rotation = glGetUniformLocation(id, "u_rotation")
        val dark = glGetUniformLocation(id, "u_dark")
        val palette = glGetUniformLocation(id, "u_palette[0]")
    }

    /** EGL producer with backpressure. The UI never waits for a swap or reads its pixels. */
    class Window(private val texture: SurfaceTexture, private val failed: () -> Unit) {
        private val thread = Handler(HandlerThread("MawStudioSurface").apply { start() }.looper)
        private val renderer = Renderer(texture)
        private val frame = Stream()
        private var closed = false
        private val done = Runnable { frame.pending = false }
        private val submit = Runnable {
            try {
                renderer.swap(frame)
                main.post(done)
            } catch (e: Exception) {
                FileLog.e(e)
                main.post { if (!closed) failed() }
            }
        }

        fun draw(width: Int, height: Int, style: Int, accent: Int, dark: Boolean, phase: Float) {
            if (closed || frame.pending) return
            if (width == frame.width && height == frame.height && style == frame.style &&
                accent == frame.accent && dark == frame.dark && phase == frame.phase) return
            frame.width = width
            frame.height = height
            frame.style = style
            frame.accent = accent
            frame.dark = dark
            frame.phase = phase
            frame.pending = true
            thread.post(submit)
        }

        fun close() {
            if (closed) return
            closed = true
            thread.post {
                renderer.close()
                texture.release()
                thread.looper.quitSafely()
            }
        }
    }

    private class Renderer(private val texture: SurfaceTexture? = null) {
        private var display = EGL_NO_DISPLAY
        private var context = EGL_NO_CONTEXT
        private var surface = EGL_NO_SURFACE
        private lateinit var config: EGLConfig
        private var width = 0
        private var height = 0
        private var surfaceWidth = 0
        private var surfaceHeight = 0
        private var pixels: ByteBuffer? = null
        private val palette = StudioPalette()
        private val rotation = StudioRotation()
        private val programs = arrayOfNulls<Program>(6)
        private val vertices = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)); position(0) }

        private fun init() {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
            check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0))
            val attrs = intArrayOf(EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE,
                if (texture == null) EGL_PBUFFER_BIT else EGL_WINDOW_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE)
            val choices = arrayOfNulls<EGLConfig>(1)
            check(eglChooseConfig(display, attrs, 0, choices, 0, 1, IntArray(1), 0))
            config = checkNotNull(choices[0])
            context = eglCreateContext(display, config, EGL_NO_CONTEXT,
                intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE), 0)
            check(context != EGL_NO_CONTEXT)
        }

        private fun resize(w: Int, h: Int) {
            if (width == w && height == h) return
            // A smaller preview shares the full-size surface, even when both streams animate.
            if (texture != null) {
                if (surface != EGL_NO_SURFACE) {
                    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
                    eglDestroySurface(display, surface)
                }
                texture.setDefaultBufferSize(w, h)
                surface = eglCreateWindowSurface(display, config, texture, intArrayOf(EGL_NONE), 0)
                check(surface != EGL_NO_SURFACE && eglMakeCurrent(display, surface, surface, context))
            } else if (w > surfaceWidth || h > surfaceHeight) {
                if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface)
                surface = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, w, EGL_HEIGHT, h, EGL_NONE), 0)
                check(surface != EGL_NO_SURFACE && eglMakeCurrent(display, surface, surface, context))
                surfaceWidth = w
                surfaceHeight = h
            }
            width = w
            height = h
            glViewport(0, 0, w, h)
            if (texture == null && (pixels?.capacity() ?: 0) < w * h * 4) pixels = ByteBuffer.allocateDirect(w * h * 4)
        }

        private fun program(style: Int): Program {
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
            attach(GL_FRAGMENT_SHADER, MawStudio.source(style, false, texture != null))
            glBindAttribLocation(id, 0, "p")
            glLinkProgram(id)
            glGetProgramiv(id, GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { glGetProgramInfoLog(id) }
            return Program(id)
        }

        private fun draw(s: Stream) {
            if (display == EGL_NO_DISPLAY) init()
            resize(s.width, s.height)
            val p = programs[s.style - 1] ?: program(s.style).also { programs[s.style - 1] = it }
            glUseProgram(p.id)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, vertices)
            glUniform2f(p.res, width.toFloat(), height.toFloat())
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

        fun swap(s: Stream) {
            draw(s)
            check(eglSwapBuffers(display, surface))
        }

        fun render(s: Stream): Bitmap {
            draw(s)
            val output = s.back?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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
            if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface)
            if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
            eglTerminate(display)
            eglReleaseThread()
        }
    }
}
