package com.exteragram.messenger.maw.style

import android.graphics.*
import android.os.Build
import android.view.SurfaceView
import android.view.View
import androidx.annotation.RequiresApi
import com.exteragram.messenger.maw.MawBackdropAnchor
import com.exteragram.messenger.maw.MawFrameClock
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawGlass.blendColors
import com.exteragram.messenger.maw.MawGlass.withAlpha
import com.exteragram.messenger.maw.MawStudio
import java.util.WeakHashMap
import android.util.SparseArray
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object GlassBackdrop {
    // The source owns colour; the material owns its tint. Applying a palette
    // curve here changes brightness only when the asynchronous front arrives.
    fun filter(@Suppress("UNUSED_PARAMETER") dark: Boolean): ColorFilter? = null

    private val clip = Path()
    private val bounds = Rect()
    private val sampling = Paint(Paint.FILTER_BITMAP_FLAG)

    fun clear(background: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 31) Layers.trim(background)
    }

    fun trimInactive() {
        if (Build.VERSION.SDK_INT >= 31) Layers.trim(false)
    }

    fun update(view: View, anchor: MawBackdropAnchor.Geometry? = null) {
        if (Build.VERSION.SDK_INT >= 31) Layers.update(view, anchor)
    }

    fun drawLens(canvas: Canvas, view: View, path: Path, body: RectF,
                 tl: Float, tr: Float, br: Float, bl: Float, alpha: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated) return false
        val anchor = MawBackdropAnchor.of(view)
        val source = Layers.source(view, anchor) ?: return false
        return GlassLens.drawLive(canvas, view, source, anchor, path, body, tl, tr, br, bl, alpha)
    }

    /** Sampling and clipping use local view coordinates. Never paint a fallback
     * colour over a still-visible scene while its first texture is being built. */
    fun draw(canvas: Canvas, view: View, rect: RectF?, radius: Float, path: Path?, alpha: Float,
             darkOverride: Boolean): Boolean {
        val style = MawGlass.styleSelection()
        if (!style.engine.glass || !style.settings.unified || style.settings.blur == 0 || alpha <= 0f) return false
        val anchor = MawBackdropAnchor.of(view)
        val opacity = (alpha.coerceAtMost(1f) * 255f).roundToInt()
        if (opacity == 0) return false
        val save = canvas.save()
        try {
            val visible = when {
                path != null -> canvas.clipPath(path)
                radius <= 0f -> canvas.clipRect(rect!!)
                else -> {
                    clip.rewind()
                    clip.addRoundRect(rect!!, radius, radius, Path.Direction.CW)
                    canvas.clipPath(clip)
                }
            }
            if (!visible) return false
            if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) {
                return Layers.draw(canvas, view, anchor, opacity, darkOverride)
            }
            val sample = MawGlass.getCachedWallpaperOrSchedule(anchor.width, anchor.height, true, null, view)
                ?: return false
            sampling.alpha = opacity
            sampling.colorFilter = filter(darkOverride)
            if (!canvas.getClipBounds(bounds)) return false
            MawBackdropAnchor.draw(canvas, sample, bounds, anchor, sampling)
            if (MawStudio.active() && MawStudio.moving()) MawFrameClock.request(view)
            return true
        } finally {
            canvas.restoreToCount(save)
        }
    }

    /** One small blur pass for an entire window. The recorded node is shared
     * by rows, bubbles and panels, including those whose display lists HWUI reuses. */
    @RequiresApi(31)
    private object Layers {
        private val windows = WeakHashMap<View, Layer>()

        fun trim(all: Boolean) {
            val iterator = windows.entries.iterator()
            while (iterator.hasNext()) {
                val (root, layer) = iterator.next()
                if (all || !root.isAttachedToWindow || !root.isShown || root.windowVisibility != View.VISIBLE) {
                    layer.discard()
                    if (!root.isAttachedToWindow) iterator.remove()
                }
            }
        }

        fun update(view: View, anchor: MawBackdropAnchor.Geometry?) {
            val layer = windows[view.rootView] ?: return
            layer.record(view, anchor ?: MawBackdropAnchor.of(view))
        }

        fun draw(canvas: Canvas, view: View, anchor: MawBackdropAnchor.Geometry, opacity: Int,
                 darkOverride: Boolean): Boolean {
            val layer = windows.getOrPut(view.rootView) { Layer() }
            if (!layer.record(view, anchor)) return false
            val node = layer.sample(opacity)
            canvas.concat(anchor.fromWindow)
            canvas.scale(anchor.width.toFloat() / node.width, anchor.height.toFloat() / node.height)
            canvas.drawRenderNode(node)
            return true
        }

        fun source(view: View, anchor: MawBackdropAnchor.Geometry): RenderNode? {
            val layer = windows.getOrPut(view.rootView) { Layer() }
            return if (layer.record(view, anchor)) layer.sample(255) else null
        }

        private class Layer {
            private val node = RenderNode("MawGlassWallpaper")
            // Fixed-alpha wrappers share the same blur. Unlike saveLayerAlpha,
            // drawing a fading row does not allocate an offscreen layer per cell.
            // At most 254 tiny display lists per window; trim releases them all.
            private val fades = SparseArray<RenderNode>()
            private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            private val target = RectF()
            private var revision = 0
            private var design = 0
            private var directShader = false
            private var night = false
            private var blurRadius = 0f
            private var frame = 0L
            private var generation = 0L

            fun discard() {
                node.discardDisplayList()
                for (i in 0 until fades.size()) fades.valueAt(i).discardDisplayList()
            }

            fun sample(opacity: Int): RenderNode {
                if (opacity == 255) return node
                val mapped = fades[opacity] ?: RenderNode("MawGlassFade").also {
                    it.alpha = opacity / 255f
                    fades.put(opacity, it)
                }
                if (!mapped.hasDisplayList() || mapped.width != node.width || mapped.height != node.height) {
                    mapped.setPosition(0, 0, node.width, node.height)
                    val recording = mapped.beginRecording(node.width, node.height)
                    try {
                        recording.drawRenderNode(node)
                    } finally {
                        mapped.endRecording()
                    }
                }
                return mapped
            }

            fun record(view: View, anchor: MawBackdropAnchor.Geometry): Boolean {
                val style = MawGlass.styleSelection()
                val studio = MawStudio.style()
                val dark = MawGlass.isDarkTheme()
                val direct = studio > 0 && MawStudio.prepared(studio)
                val time = when {
                    studio > 0 -> MawStudio.phase().toRawBits().toLong()
                    MawGlass.figuresAnimated() -> view.drawingTime
                    else -> 0L
                }
                val scale = min(1f, MawGlass.BACKDROP_SIZE / max(anchor.width, anchor.height).toFloat())
                val w = max(1, (anchor.width * scale).roundToInt())
                val h = max(1, (anchor.height * scale).roundToInt())
                val radius = (style.settings.blur * scale).coerceAtLeast(.5f)
                val changed = revision != style.revision || design != studio || night != dark || directShader != direct ||
                    node.width != w || node.height != h || blurRadius != radius || !node.hasDisplayList()
                if (!changed && time == frame && (direct || generation == MawGlass.wallpaperGeneration())) return true

                val source = if (direct) null else MawGlass.getCachedWallpaperOrSchedule(
                    anchor.width, anchor.height, studio > 0, null, view
                ) ?: return !changed
                // On pre-AGSL devices, the worker can still be drawing the next
                // sample. Keep the existing node until its texture really changes.
                if (!changed && studio > 0 && !direct && generation == MawGlass.wallpaperGeneration()) {
                    frame = time
                    return true
                }
                if (changed) {
                    val effect = if (studio > 0 && !direct) null
                        else RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                    node.setRenderEffect(effect)
                    node.setPosition(0, 0, w, h)
                }
                val recording = node.beginRecording(w, h)
                try {
                    if (source == null) {
                        // A separate recording must not resize a view's sharp wallpaper node.
                        MawStudio.paint(recording, w.toFloat(), h.toFloat(), style.settings.accent, dark)
                    } else {
                        val zoom = max(w.toFloat() / source.width, h.toFloat() / source.height)
                        val dx = (w - source.width * zoom) * .5f
                        val dy = (h - source.height * zoom) * .5f
                        target.set(dx, dy, w - dx, h - dy)
                        recording.drawBitmap(source, null, target, paint)
                        if (studio == 0) {
                            MawGlass.paintMd3eAnimatedShapes(recording, w.toFloat(), h.toFloat(),
                                style.settings.accent, dark, if (dark) 1.16f else 1.30f, if (dark) .22f else .30f)
                        }
                    }
                } finally {
                    node.endRecording()
                }
                revision = style.revision
                design = studio
                directShader = direct
                night = dark
                blurRadius = radius
                frame = time
                generation = MawGlass.wallpaperGeneration()
                // Retained child display lists still reference these identities
                // after trim or resize, even when the child itself is not redrawn.
                if (changed) for (i in 0 until fades.size()) sample(fades.keyAt(i))
                // Direct SurfaceView swaps need a window traversal to sync the
                // changed node even if no chat child has invalidated itself.
                if (view is SurfaceView) view.rootView.invalidate()
                return true
            }
        }
    }

    @JvmStatic
    fun generateAtmosphericBase(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap {
        val w = max(32, width)
        val h = max(32, height)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val wf = w.toFloat()
        val hf = h.toFloat()

        // Rich bokeh atmospheric base matching desktop MawGram screenshots 1, 3, 4, 5
        val c0: Int
        val c5: Int
        val c1: Int
        if (dark) {
            c0 = blendColors(Color.rgb(22, 20, 30), accent, 0.24)
            c5 = blendColors(Color.rgb(42, 36, 48), accent, 0.38)
            c1 = blendColors(Color.rgb(18, 17, 24), accent, 0.20)
        } else {
            c0 = blendColors(Color.rgb(235, 228, 232), accent, 0.25)
            c5 = blendColors(Color.rgb(245, 235, 240), accent, 0.35)
            c1 = blendColors(Color.rgb(225, 218, 228), accent, 0.22)
        }
        paint.shader = LinearGradient(0f, 0f, wf, hf, intArrayOf(c0, c5, c1), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, wf, hf, paint)

        val maxDim = max(wf, hf)
        run {
            val c = withAlpha(blendColors(accent, Color.rgb(232, 174, 192), 0.45), if (dark) 128 else 145)
            paint.shader = RadialGradient(wf * 0.72f, hf * 0.24f, max(1f, maxDim * 0.52f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        run {
            val c = withAlpha(blendColors(accent, Color.rgb(112, 152, 196), 0.55), if (dark) 108 else 125)
            paint.shader = RadialGradient(wf * 0.22f, hf * 0.68f, max(1f, maxDim * 0.48f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        run {
            val c = withAlpha(blendColors(accent, Color.rgb(224, 186, 130), 0.48), if (dark) 92 else 110)
            paint.shader = RadialGradient(wf * 0.84f, hf * 0.82f, max(1f, maxDim * 0.42f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        return bmp
    }

}
