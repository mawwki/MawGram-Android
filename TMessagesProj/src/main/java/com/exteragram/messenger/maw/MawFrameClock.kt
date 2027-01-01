package com.exteragram.messenger.maw

import kotlin.math.roundToInt
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Looper
import android.view.Choreographer
import android.view.Display
import android.view.View
import android.view.ViewTreeObserver
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.NotificationCenter

/** Draw-driven vsync requests. No timer, FPS division, or background polling. */
object MawFrameClock {
    interface Renderer { fun renderFrame(frameTimeNanos: Long) }
    internal interface Timeline {
        fun onResume()
        fun onFrame(frameTimeNanos: Long)
    }

    private val main = android.os.Handler(Looper.getMainLooper())
    private var frameNanos = 0L
    private val clearFrame = Runnable { frameNanos = 0L }

    @JvmStatic fun beginFrame(time: Long) {
        if (frameNanos == 0L) main.post(clearFrame)
        frameNanos = time
    }

    @JvmStatic fun nowNanos(): Long =
        if (Looper.myLooper() == Looper.getMainLooper() && frameNanos != 0L) frameNanos else System.nanoTime()

    @JvmStatic fun phase(periodMillis: Long): Float =
        (nowNanos() % (periodMillis * 1_000_000L)).toDouble().div(periodMillis * 1_000_000L).toFloat()

    @JvmStatic fun refreshRate(view: View? = null): Int {
        val display = view?.display ?: (ApplicationLoader.applicationContext
            .getSystemService(android.content.Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)
        return (display?.refreshRate ?: 60f).roundToInt().coerceAtLeast(1)
    }

    @JvmStatic fun request(view: View) = invalidateOnFrame(view)
    private val visibleRect = Rect()
    private val coveringRect = Rect()
    private val callbacks = WeakHashMap<View, Frame>()
    // A translucent popup borrows the activity's scene. Focus moves to that
    // window, but the source is still visible and must retain its live timeline.
    private val backdropWindows = WeakHashMap<View, WeakHashMap<View, Boolean>>()

    @JvmStatic fun attachWindowBackdrop(source: View, consumer: View) {
        backdropWindows.getOrPut(source.rootView) { WeakHashMap() }[consumer] = true
        for ((view, callback) in callbacks) if (view.rootView === source.rootView) callback.request()
    }

    @JvmStatic fun detachWindowBackdrop(source: View, consumer: View) {
        val consumers = backdropWindows[source.rootView] ?: return
        consumers.remove(consumer)
        if (consumers.isEmpty()) backdropWindows.remove(source.rootView)
    }

    private fun sceneHasFocus(view: View): Boolean {
        if (view.hasWindowFocus()) return true
        val consumers = backdropWindows[view.rootView] ?: return false
        return consumers.keys.any { it.isAttachedToWindow && it.isShown && it.hasWindowFocus() }
    }

    // Surface lifetimes can be shorter than the lifetime of their attached View.
    @JvmStatic fun cancel(view: View) {
        callbacks.remove(view)?.dispose(view)
    }

    fun canRender(view: View): Boolean {
        if (!view.isAttachedToWindow || !view.isShown || view.windowVisibility != View.VISIBLE ||
            !sceneHasFocus(view) || !ApplicationLoader.isScreenOn || view.display?.state != Display.STATE_ON ||
            !view.getGlobalVisibleRect(visibleRect)) return false
        var current: View? = view
        while (current != null) {
            if (current.alpha <= 0f || (current is MawStudioBackdrop && current.studioPaused)) return false
            val parent = current.parent as? android.view.ViewGroup
            if (parent != null) {
                val index = parent.indexOfChild(current)
                for (i in 0 until parent.childCount) {
                    val sibling = parent.getChildAt(i)
                    val above = sibling.z > current.z || sibling.z == current.z && i > index
                    // A rotated or rounded outline has transparent corners even when
                    // its axis-aligned bounds happen to contain the wallpaper.
                    if (above && sibling.isShown && sibling.alpha >= 1f && sibling.isOpaque &&
                        sibling.rotation == 0f && sibling.rotationX == 0f && sibling.rotationY == 0f && !sibling.clipToOutline &&
                        sibling.getGlobalVisibleRect(coveringRect) && coveringRect.contains(visibleRect)) return false
                }
            }
            current = current.parent as? View
        }
        return true
    }

    // A single outstanding callback per view. Re-arm on focus or screen wake even if
    // Android reuses a display list and never calls onDraw after dismissing a dialog.
    fun invalidateOnFrame(view: View) = invalidateOnFrame(view, null)

    internal fun invalidateOnFrame(view: View, timeline: Timeline?) {
        if (!view.isAttachedToWindow) return
        callbacks.getOrPut(view) { Frame(view) }.request(timeline)
    }

    private class Frame(view: View) : Choreographer.FrameCallback, View.OnAttachStateChangeListener,
        ViewTreeObserver.OnWindowFocusChangeListener, ViewTreeObserver.OnPreDrawListener,
        NotificationCenter.NotificationCenterDelegate {
        private val target = WeakReference(view)
        private val choreographer = Choreographer.getInstance()
        private var timeline: Timeline? = null
        private var scheduled = false
        private var awaitingVisibility = false

        init {
            view.addOnAttachStateChangeListener(this)
            view.viewTreeObserver.addOnWindowFocusChangeListener(this)
            NotificationCenter.getGlobalInstance().addWeakObserver(this, NotificationCenter.screenStateChanged)
        }

        fun request(source: Timeline? = timeline) {
            // A view can also request a regular invalidate for an unrelated animation.
            if (source != null || !scheduled) timeline = source
            if (scheduled || target.get() == null) return
            scheduled = true
            choreographer.postFrameCallback(this)
        }

        override fun doFrame(time: Long) {
            // Choreographer may have dequeued this callback before cancellation.
            if (!scheduled) return
            scheduled = false
            val view = target.get() ?: return
            beginFrame(time)
            if (!canRender(view)) {
                // A transition can make the parent temporarily transparent without
                // triggering a new child draw. Observe existing traversals, never poll.
                if (!awaitingVisibility && view.isAttachedToWindow && view.viewTreeObserver.isAlive) {
                    awaitingVisibility = true
                    view.viewTreeObserver.addOnPreDrawListener(this)
                }
                return
            }
            if (awaitingVisibility) {
                stopWaiting(view)
                timeline?.onResume()
            }
            timeline?.onFrame(time)
            if (view is Renderer) view.renderFrame(time) else view.invalidate()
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
                timeline?.onResume()
                request()
            }
            return true
        }

        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) =
            onWindowFocusChanged(ApplicationLoader.isScreenOn)

        override fun onWindowFocusChanged(focused: Boolean) {
            if (focused) {
                timeline?.onResume()
                request()
            } else {
                choreographer.removeFrameCallback(this)
                scheduled = false
                // Resolve focus ownership on the next VSYNC, once Android has
                // handed focus to the attached popup. Hidden sources then wait.
                request()
            }
        }

        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) = cancel(view)

        fun dispose(view: View) {
            target.clear()
            choreographer.removeFrameCallback(this)
            scheduled = false
            stopWaiting(view)
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.screenStateChanged)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(this)
            view.removeOnAttachStateChangeListener(this)
        }
    }

}
