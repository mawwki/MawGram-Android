package com.exteragram.messenger.maw.style

import android.graphics.*
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import com.exteragram.messenger.maw.AsyncRenderEngine
import com.exteragram.messenger.maw.MawBackdropAnchor
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import java.util.WeakHashMap
import kotlin.math.ceil

/** Window texture in, local bubble optics out. Never captures or blurs a cell.
 * Rounded-box SDF / normal refraction adapted from QWEA0/Liquid-Glass-Android
 * GlassLensRenderer (MIT, copyright 2025-2026 pandadog); license in assets/licenses.
 * The exact Telegram path clips tails; the four corners describe the lens body.
 */
internal object GlassLens {
    @Volatile private var compiled: Any? = null
    private var preparing = false
    private var unavailable = false

    @JvmStatic @Synchronized fun prepare() {
        if (Build.VERSION.SDK_INT < 33 || compiled != null || preparing || unavailable) return
        preparing = true
        AsyncRenderEngine.execute {
            val result = try { Optics() } catch (error: Exception) { FileLog.e(error); null }
            AndroidUtilities.runOnUIThread {
                compiled = result
                preparing = false
                unavailable = result == null
                if (result != null) com.exteragram.messenger.maw.MawGlass.onLensPrepared()
            }
        }
    }

    @JvmStatic fun ready() = compiled != null

    /** Called at producer publication, never from a cell's onDraw. */
    @JvmStatic fun updateSource(bitmap: Bitmap) {
        if (Build.VERSION.SDK_INT >= 33 && !bitmap.isRecycled) (compiled as? Optics)?.updateSource(bitmap)
    }

    fun trim() {
        if (Build.VERSION.SDK_INT >= 33) (compiled as? Optics)?.clear()
    }

    fun drawLive(canvas: Canvas, view: View, source: RenderNode, anchor: MawBackdropAnchor.Geometry,
                 path: Path, body: RectF, tl: Float, tr: Float, br: Float, bl: Float, alpha: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val optics = compiled as? Optics ?: run { prepare(); return false }
        optics.drawLive(canvas, view, source, anchor, path, body, tl, tr, br, bl, alpha)
        return true
    }

    fun draw(canvas: Canvas, bitmap: Bitmap, bitmapToLocal: Matrix, rect: RectF, path: Path,
             tl: Float, tr: Float, br: Float, bl: Float, alpha: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated || bitmap.isRecycled || rect.isEmpty) return false
        val optics = compiled as? Optics ?: run { prepare(); return false }
        if (!optics.hasSource(bitmap)) return false
        optics.draw(canvas, bitmap, bitmapToLocal, rect, path, tl, tr, br, bl, alpha)
        return true
    }

    @RequiresApi(33)
    private class Optics {
        private val shader = RuntimeShader("""
            uniform shader backdrop;
            uniform float4 bounds;
            uniform float4 corners;
            uniform float bevel;
            uniform float strength;
            float3 distanceNormal(float2 point) {
                float2 p = point - (bounds.xy + bounds.zw) * .5;
                float2 halfSize = (bounds.zw - bounds.xy) * .5;
                float r = p.x > 0. ? (p.y > 0. ? corners.z : corners.y)
                                   : (p.y > 0. ? corners.w : corners.x);
                r = min(r, min(halfSize.x, halfSize.y));
                float2 q = abs(p) - halfSize + r;
                float2 outside = max(q, float2(0.));
                float len = length(outside);
                float2 n = len > .0001 ? outside / len
                           : (q.x > q.y ? float2(1., 0.) : float2(0., 1.));
                n *= float2(p.x < 0. ? -1. : 1., p.y < 0. ? -1. : 1.);
                return float3(len + min(max(q.x, q.y), 0.) - r, n);
            }
            half4 main(float2 point) {
                float3 geometry = distanceNormal(point);
                float edge = clamp(1. + geometry.x / bevel, 0., 1.);
                // A smooth finite lens profile: flat centre, compressed image at the bevel.
                float slope = edge * edge * (3. - 2. * edge);
                float2 offset = -geometry.yz * (slope * strength);
                half4 green = backdrop.eval(point + offset);
                if (slope < .001) return green;
                half4 red = backdrop.eval(point + offset * (1. - .035 * slope));
                half4 blue = backdrop.eval(point + offset * (1. + .035 * slope));
                // Keep premultiplied alpha; the material above owns tint and rim.
                return half4(red.r, green.g, blue.b, green.a);
            }
        """.trimIndent())
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var source: Bitmap? = null
        private var sampler: BitmapShader? = null
        private val empty = LinearGradient(0f, 0f, 1f, 1f, Color.TRANSPARENT, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        private val live = WeakHashMap<View, LensPool>()

        // A cell can draw several bubbles (and a capture can traverse it twice).
        // Stable slots retain their optics, without a View or bitmap per message.
        private class LensPool {
            val nodes = ArrayList<LiveLens>()
            val bounds = RectF()
            var frame = -1L
            var used = 0
            fun next(time: Long): LiveLens {
                if (frame != time) { frame = time; used = 0 }
                return if (used < nodes.size) nodes[used++] else LiveLens().also { nodes.add(it); used++ }
            }
        }

        private class LiveLens {
            val node = RenderNode("MawLiveLens")
            val transform = Matrix()
            val shape = FloatArray(10) { Float.NaN }
            var source: RenderNode? = null
            var x = Float.NaN
            var y = Float.NaN
            var scaleX = 0f
            var scaleY = 0f
        }

        fun hasSource(bitmap: Bitmap) = source === bitmap

        fun clear() {
            source = null
            sampler = null
            shader.setInputShader("backdrop", empty)
            paint.shader = null
            for ((view, pool) in live) {
                for (lens in pool.nodes) lens.node.discardDisplayList()
                // The cell's retained display list still references these nodes.
                // Rebuild it after eviction, including on the next foreground.
                view.invalidate()
            }
            live.clear()
        }

        fun drawLive(canvas: Canvas, view: View, source: RenderNode, anchor: MawBackdropAnchor.Geometry,
                     path: Path, body: RectF, tl: Float, tr: Float, br: Float, bl: Float, alpha: Float) {
            val pool = live.getOrPut(view) { LensPool() }
            val lens = pool.next(view.drawingTime)
            path.computeBounds(pool.bounds, true)
            val bounds = pool.bounds
            // Only the common blur input is downsampled. Rasterising the lens
            // itself at that size would filter the image a second time and soften
            // the flat centre. The optical pass is bounded to this bubble's tile.
            val sx = 1f
            val sy = 1f
            val scale = minOf(sx, sy)
            val width = maxOf(1, ceil(bounds.width() * sx).toInt())
            val height = maxOf(1, ceil(bounds.height() * sy).toInt())
            val shape = lens.shape
            val short = minOf(body.width(), body.height())
            val bevel = minOf(AndroidUtilities.dpf2(10f), short * .22f).coerceAtLeast(1f)
            val strength = minOf(AndroidUtilities.dpf2(7f), bevel * .7f)
            val l = (body.left - bounds.left) * sx
            val t = (body.top - bounds.top) * sy
            val r = (body.right - bounds.left) * sx
            val b = (body.bottom - bounds.top) * sy
            if (shape[0] != l || shape[1] != t || shape[2] != r || shape[3] != b ||
                shape[4] != tl * scale || shape[5] != tr * scale || shape[6] != br * scale || shape[7] != bl * scale ||
                shape[8] != bevel * scale || shape[9] != strength * scale) {
                shader.setFloatUniform("bounds", l, t, r, b)
                shader.setFloatUniform("corners", tl * scale, tr * scale, br * scale, bl * scale)
                shader.setFloatUniform("bevel", bevel * scale)
                shader.setFloatUniform("strength", strength * scale)
                // RenderEffect snapshots these uniforms. The input is a live child
                // RenderNode, so changing Studio never recreates an effect or cell.
                lens.node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "backdrop"))
                shape[0] = l; shape[1] = t; shape[2] = r; shape[3] = b
                shape[4] = tl * scale; shape[5] = tr * scale; shape[6] = br * scale; shape[7] = bl * scale
                shape[8] = bevel * scale; shape[9] = strength * scale
            }
            val node = lens.node
            if (!node.hasDisplayList() || node.width != width || node.height != height || lens.source !== source ||
                lens.x != bounds.left || lens.y != bounds.top || lens.scaleX != sx || lens.scaleY != sy ||
                lens.transform != anchor.fromWindow) {
                node.setPosition(0, 0, width, height)
                val recording = node.beginRecording()
                try {
                    recording.scale(sx, sy)
                    recording.translate(-bounds.left, -bounds.top)
                    recording.concat(anchor.fromWindow)
                    recording.scale(anchor.width.toFloat() / source.width, anchor.height.toFloat() / source.height)
                    recording.drawRenderNode(source)
                } finally { node.endRecording() }
                lens.source = source; lens.x = bounds.left; lens.y = bounds.top; lens.scaleX = sx; lens.scaleY = sy
                lens.transform.set(anchor.fromWindow)
            }
            node.alpha = alpha.coerceIn(0f, 1f)
            val save = canvas.save()
            canvas.clipPath(path)
            canvas.translate(bounds.left, bounds.top)
            canvas.scale(1f / sx, 1f / sy)
            canvas.drawRenderNode(node)
            canvas.restoreToCount(save)
        }

        fun updateSource(bitmap: Bitmap) {
            if (source === bitmap) return
            source = bitmap
            sampler = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            }
        }

        fun draw(canvas: Canvas, bitmap: Bitmap, matrix: Matrix, rect: RectF, path: Path,
                 tl: Float, tr: Float, br: Float, bl: Float, alpha: Float) {
            sampler!!.setLocalMatrix(matrix)
            shader.setInputShader("backdrop", sampler!!)
            shader.setFloatUniform("bounds", rect.left, rect.top, rect.right, rect.bottom)
            shader.setFloatUniform("corners", tl, tr, br, bl)
            val short = minOf(rect.width(), rect.height())
            val bevel = minOf(AndroidUtilities.dpf2(10f), short * .22f).coerceAtLeast(1f)
            shader.setFloatUniform("bevel", bevel)
            shader.setFloatUniform("strength", minOf(AndroidUtilities.dpf2(7f), bevel * .7f))
            paint.shader = shader
            paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()
            canvas.drawPath(path, paint)
        }
    }
}
