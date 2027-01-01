package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.WeakHashMap
import java.lang.ref.WeakReference
import kotlin.math.max

/** One coordinate space per actual window. Drawing never quantizes a tiny source crop to whole pixels. */
internal object MawBackdropAnchor {
    class Geometry {
        var width = 1
        var height = 1
        val safe = RectF()
        val toWindow = Matrix()
        val fromWindow = Matrix()
        private val rootMatrix = Matrix()
        private val rootInverse = Matrix()
        private val windows = WeakHashMap<View, WindowSize>()
        internal val bitmapMatrix = Matrix()

        fun update(view: View): Geometry {
            val root = view.rootView
            val state = windows.getOrPut(root) { WindowSize(root) }
            state.update(root)
            width = state.width
            height = state.height
            safe.set(state.safe)
            toWindow.reset()
            rootMatrix.reset()
            // Public on API 29+, with a hierarchy equivalent for the supported older releases.
            if (Build.VERSION.SDK_INT >= 29) {
                view.transformMatrixToGlobal(toWindow)
                root.transformMatrixToGlobal(rootMatrix)
                if (rootMatrix.invert(rootInverse)) toWindow.postConcat(rootInverse)
            } else mapToRoot(view, root, toWindow)
            if (!toWindow.invert(fromWindow)) fromWindow.reset()
            state.observe(view, toWindow)
            return this
        }
    }

    // All cards in a traversal share insets and window size. The transform above
    // stays per view, even when a parent is animated between two draws.
    private class WindowSize(root: View) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private val owner = WeakReference(root)
        private class Projection {
            val matrix = Matrix()
            var width = 0
            var height = 0
        }
        private val projections = WeakHashMap<View, Projection>()
        private val current = Matrix()
        private val rootMatrix = Matrix()
        private val rootInverse = Matrix()
        var width = 0
        var height = 0
        val safe = RectF()
        private var frame = 0L
        private var measuredHeight = 0
        private var preImeHeight = 0

        init {
            root.addOnAttachStateChangeListener(this)
            if (root.isAttachedToWindow) root.viewTreeObserver.addOnPreDrawListener(this)
        }

        fun observe(view: View, matrix: Matrix) {
            if (!view.isAttachedToWindow) return
            val projection = projections.getOrPut(view) { Projection() }
            projection.matrix.set(matrix)
            projection.width = width
            projection.height = height
        }

        override fun onPreDraw(): Boolean {
            val root = owner.get() ?: return true
            update(root)
            rootMatrix.reset()
            rootInverse.reset()
            if (Build.VERSION.SDK_INT >= 29) {
                root.transformMatrixToGlobal(rootMatrix)
                rootMatrix.invert(rootInverse)
            }
            val iterator = projections.entries.iterator()
            while (iterator.hasNext()) {
                val (view, projection) = iterator.next()
                if (!view.isAttachedToWindow || view.rootView !== root) {
                    iterator.remove()
                    continue
                }
                if (!view.isShown) continue
                current.reset()
                if (Build.VERSION.SDK_INT >= 29) {
                    view.transformMatrixToGlobal(current)
                    current.postConcat(rootInverse)
                } else mapToRoot(view, root, current)
                // Property animations reuse child display lists. Their window-space
                // samples must be recorded again when an ancestor transform changes,
                // even with Studio paused. Observe existing traversals; never tick.
                if (current != projection.matrix || width != projection.width || height != projection.height) {
                    projection.matrix.set(current)
                    projection.width = width
                    projection.height = height
                    view.invalidate()
                }
            }
            return true
        }

        override fun onViewAttachedToWindow(view: View) {
            view.viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onViewDetachedFromWindow(view: View) {
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnPreDrawListener(this)
            projections.clear()
        }

        fun update(root: View) {
            val time = root.drawingTime
            val w = max(1, root.width)
            val h = max(1, root.height)
            if (time != 0L && frame == time && width == w && measuredHeight == h) return
            frame = time
            measuredHeight = h
            val ime: Boolean
            if (Build.VERSION.SDK_INT >= 30) {
                val insets = root.rootWindowInsets
                val bars = insets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                ime = insets?.isVisible(WindowInsets.Type.ime()) == true
                safe.set((bars?.left ?: 0).toFloat(), (bars?.top ?: 0).toFloat(),
                    (bars?.right ?: 0).toFloat(), (bars?.bottom ?: 0).toFloat())
            } else {
                val insets = ViewCompat.getRootWindowInsets(root)
                val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                ime = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
                safe.set((bars?.left ?: 0).toFloat(), (bars?.top ?: 0).toFloat(),
                    (bars?.right ?: 0).toFloat(), (bars?.bottom ?: 0).toFloat())
            }
            // Forget the pre-IME height on rotation or a change of window width.
            if (!ime || width != w || preImeHeight == 0) preImeHeight = h
            width = w
            height = max(h, preImeHeight)
            safe.right = width - safe.right
            safe.bottom = height - safe.bottom
        }
    }
    private val storage = object : ThreadLocal<Geometry>() { override fun initialValue() = Geometry() }

    private fun mapToRoot(view: View, root: View, matrix: Matrix) {
        if (view === root) return
        val parent = view.parent as? View ?: return
        mapToRoot(parent, root, matrix)
        matrix.preTranslate((view.left - parent.scrollX).toFloat(), (view.top - parent.scrollY).toFloat())
        if (!view.matrix.isIdentity) matrix.preConcat(view.matrix)
    }

    fun of(view: View): Geometry = storage.get()!!.update(view)

    fun draw(canvas: Canvas, bitmap: Bitmap, rect: Rect, geometry: Geometry, paint: Paint) {
        // A center crop preserves aspect ratio during resize while a new cache entry is generated.
        val bitmapMatrix = bitmapToLocal(bitmap, geometry)
        val save = canvas.save()
        canvas.clipRect(rect)
        canvas.drawBitmap(bitmap, bitmapMatrix, paint)
        canvas.restoreToCount(save)
    }

    fun bitmapToLocal(bitmap: Bitmap, geometry: Geometry): Matrix {
        val bitmapMatrix = geometry.bitmapMatrix
        val scale = max(geometry.width.toFloat() / bitmap.width, geometry.height.toFloat() / bitmap.height)
        bitmapMatrix.setScale(scale, scale)
        bitmapMatrix.postTranslate((geometry.width - bitmap.width * scale) * .5f,
            (geometry.height - bitmap.height * scale) * .5f)
        bitmapMatrix.postConcat(geometry.fromWindow)
        return bitmapMatrix
    }
}
