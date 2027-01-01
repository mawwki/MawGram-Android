package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import java.util.WeakHashMap

/** A chat samples the window producer, just like every other screen. There is no second EGL queue. */
open class MawStudioBackdrop(context: Context) : FrameLayout(context), ViewTreeObserver.OnPreDrawListener {
    companion object {
        private val backdrops = WeakHashMap<MawStudioBackdrop, Boolean>()

        internal fun trimMemory(background: Boolean) {
            for (view in backdrops.keys) {
                if (background || !view.isShown) MawFrameClock.cancel(view)
            }
        }
    }

    private var released = false
    private val waiting = linkedSetOf<Runnable>()
    private val clip = Rect()
    private val deliver = Runnable {
        if (waiting.isNotEmpty() && (!usesStudioSurface() || MawStudio.prepareFrame(this))) {
            val callbacks = waiting.toList()
            waiting.clear()
            for (callback in callbacks) callback.run()
        }
    }

    var studioPaused = false
        set(value) {
            if (field == value) return
            field = value
            if (value) MawFrameClock.cancel(this)
            else {
                rendererPrepared()
                invalidate()
            }
        }

    init { setWillNotDraw(false) }

    /** Kept as the navigation readiness contract; rendering now belongs to the window. */
    open fun usesStudioSurface(): Boolean = !released && MawGlass.studioBackground() &&
        (!isAttachedToWindow || isHardwareAccelerated)

    /** Warm the shared producer even while an incoming container has zero alpha. */
    open fun awaitStudioFrame(callback: Runnable): Boolean {
        if (!usesStudioSurface() || rootView.width > 0 && rootView.height > 0 && MawStudio.prepareFrame(this)) return false
        waiting.add(callback)
        return true
    }

    open fun cancelStudioFrame(callback: Runnable) { waiting.remove(callback) }

    // Existing navigation hosts can call these while migrating; snapshots must not
    // replace a live frame with an asynchronous sample from another phase.
    fun awaitTransitionSnapshot(callback: Runnable): Boolean = false
    fun cancelTransitionSnapshot(callback: Runnable) {}

    internal fun rendererPrepared() {
        if (waiting.isEmpty()) return
        removeCallbacks(deliver)
        post(deliver)
    }

    fun releaseStudioSurface() {
        released = true
        waiting.clear()
        removeCallbacks(deliver)
        MawFrameClock.cancel(this)
    }

    protected fun useStudioTexture(canvas: Canvas, enabled: Boolean): Boolean {
        if (!enabled || !canvas.isHardwareAccelerated || !usesStudioSurface()) return false
        clip.set(0, 0, width, height)
        MawGlass.paintWallpaperSlice(canvas, this, clip, false)
        if (!studioPaused) MawGlass.scheduleBackdrop(this)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        released = false
        backdrops[this] = true
        viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onDetachedFromWindow() {
        backdrops.remove(this)
        if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(this)
        releaseStudioSurface()
        super.onDetachedFromWindow()
    }

    override fun onPreDraw(): Boolean {
        if (waiting.isNotEmpty()) rendererPrepared()
        return true
    }
}
