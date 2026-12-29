package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.widget.FrameLayout
import kotlin.math.roundToInt

/** Keep the wallpaper in the ordinary chat hierarchy for clipping, transitions and overlays. */
open class MawStudioBackdrop(context: Context) : FrameLayout(context) {
    companion object {
        private val backdrops = java.util.WeakHashMap<MawStudioBackdrop, Boolean>()

        internal fun trimMemory(background: Boolean) {
            for (view in backdrops.keys.toList()) {
                if ((background || !view.isShown) && view.texture != null) {
                    view.requested = false
                    view.texture?.let { view.removeView(it) }
                    view.texture = null
                    view.invalidate()
                }
            }
        }
    }

    private var requested = false
    private var changing = false
    private var failed = false
    private var texture: MawStudioTexture? = null
    private var lastWidth = 0
    private var fullHeight = 0
    var studioPaused = false
        set(value) {
            field = value
            if (!value) invalidate()
        }

    init {
        setWillNotDraw(false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        backdrops[this] = true
    }

    override fun onDetachedFromWindow() {
        backdrops.remove(this)
        super.onDetachedFromWindow()
    }

    protected fun useStudioTexture(canvas: Canvas, enabled: Boolean): Boolean {
        if (!canvas.isHardwareAccelerated) return false
        requested = enabled && !failed && MawGlass.studioBackground()
        if (requested != (texture != null) && !changing) {
            changing = true
            post {
                changing = false
                if (requested && texture == null && isAttachedToWindow) {
                    val layer = MawStudioTexture(context) {
                        failed = true
                        invalidate()
                    }
                    texture = layer
                    addView(layer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                } else if (!requested) {
                    texture?.let { removeView(it) }
                    texture = null
                }
            }
        }
        if (requested) {
            texture?.refresh()
            if (texture?.ready != true) canvas.drawColor(MawGlass.accentSurfaceColor(MawGlass.isDarkTheme()))
        }
        return requested
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (requested && canvas.isHardwareAccelerated) super.dispatchDraw(canvas)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val layer = texture ?: return
        // Match the local chat bounds. getLocationInWindow() includes the parent
        // transition, which can leave the final frame shifted after navigation.
        // Keep the same vertical crop while the keyboard shortens the viewport.
        if (width != lastWidth) fullHeight = 0
        lastWidth = width
        fullHeight = maxOf(fullHeight, rootView.height, height)
        layer.layout(0, 0, width, fullHeight)
    }
}

internal class MawStudioTexture(context: Context, private val failed: () -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private var window: MawStudioGl.Window? = null
    private val resolution = StudioResolution()
    var ready = false
        private set

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun refresh() {
        if (window != null) MawStudio.invalidateOnFrame(this)
    }

    fun render() {
        val style = MawStudio.style()
        val output = window ?: return
        if (style == 0 || !MawGlass.studioBackground()) {
            (parent as? MawStudioBackdrop)?.invalidate()
            return
        }
        if (width <= 0 || height <= 0) return
        val scale = resolution.scale
        output.draw((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1),
            style, MawStudio.accent(MawGlass.accentColor()), MawStudio.dark(MawGlass.isDarkTheme()), MawStudio.phase())
        if (MawStudio.moving()) refresh()
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        if (visible) refresh()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        window = MawStudioGl.Window(texture, failed)
        refresh()
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = refresh()

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        resolution.presented(System.nanoTime(), MawStudio.frameRate())
        if (!ready) {
            ready = true
            (parent as? MawStudioBackdrop)?.invalidate()
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        ready = false
        window?.close()
        window = null
        return false // The EGL thread releases the texture after the last possible swap.
    }
}
