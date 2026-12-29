package com.exteragram.messenger.maw

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Ultra-lightweight hardware-accelerated Video Wallpaper view (1:1 feature parity with maw_video_bg.h/.cpp).
 *
 * Performance & Smooth Looping architecture:
 * - Single TextureView + single MediaPlayer (50% less RAM, zero dual-decoder GPU contention!)
 * - Extracts a lightweight first-frame Bitmap ONCE off the UI thread.
 * - ~420ms before clip end, smoothly crossfades the cached first-frame over the tail, seamlessly
 *   seeks the single player back to 0ms behind it, then crossfades back to live video — ZERO abrupt
 *   cuts AND silky 60-120fps scrolling!
 * - Auto-pauses when view is hidden or window loses focus.
 */
class MawVideoBgView @JvmOverloads constructor(
    context: Context,
    private val blurredBackdropMode: Boolean = false,
    private val account: Int = -1,
    private val dialogId: Long = 0L
) : FrameLayout(context), TextureView.SurfaceTextureListener {

    private val textureView = TextureView(context).apply { isOpaque = false }
    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var durationMs = 0
    private var currentPath: String = ""
    private var videoW = 0
    private var videoH = 0
    private var isPausedExternally = false
    private val profile = MawChatVideoActivity.profile(account, dialogId)
    private val profileListener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
        if (isAttachedToWindow && (changed == null || changed == profile?.key)) syncFromConfig()
    }

    // Lightweight cached first-frame bitmap for zero-cost seamless crossfade looping
    @Volatile private var loopBridgeBmp: Bitmap? = null
    @Volatile private var loopBridgePath: String = ""
    private var bridgeAlpha = 0f
    private var bridging = false
    private var bridgeAnimator: ValueAnimator? = null

    private val bridgePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bridgeRect = RectF()
    private val scrimPaint = Paint()
    private val tintPaint = Paint()

    private var cachedTintPct: Int = 0
    private var cachedDimPct: Int = 35

    private val loopWatcher = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || isPausedExternally || visibility != VISIBLE || !shouldPlayNow()) return
            checkSeamlessBridge()
            postDelayed(this, 140L)
        }
    }

    private val configListener = MawConfig.ChangeListener { key ->
        if (key.startsWith("maw_video_bg_") || key == "maw_accent_color" || key == "maw_live_wallpaper" || key.startsWith("maw_glass")) {
            invalidateCachedFrame()
            MawGlass.invalidateCache()
            AndroidUtilities.runOnUIThread { if (isAttachedToWindow) syncFromConfig() }
        }
    }

    init {
        setWillNotDraw(false)
        textureView.surfaceTextureListener = this
        addView(textureView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MawConfig.addListener(configListener)
        if (profile != null) MawChatVideoActivity.preferences.registerOnSharedPreferenceChangeListener(profileListener)
        syncFromConfig()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(loopWatcher)
        cancelBridge()
        MawConfig.removeListener(configListener)
        if (profile != null) MawChatVideoActivity.preferences.unregisterOnSharedPreferenceChangeListener(profileListener)
        loopBridgePath = ""
        loopBridgeBmp = null
        releasePlayer(keepSurface = false)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) updatePlayback()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) updatePlayback()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        updatePlayback()
    }

    fun setPaused(paused: Boolean) {
        isPausedExternally = paused
        updatePlayback()
    }

    private fun updatePlayback() {
        val mp = mediaPlayer ?: return
        if (!prepared) return
        try {
            if (!shouldPlayNow()) {
                removeCallbacks(loopWatcher)
                cancelBridge()
                if (mp.isPlaying) mp.pause()
            } else {
                applySpeed()
                if (!mp.isPlaying) mp.start()
                startLoopWatcher()
            }
        } catch (_: Throwable) {}
    }

    private fun shouldPlayNow(): Boolean {
        return isAttachedToWindow && isShown && windowVisibility == VISIBLE &&
            !isPausedExternally && currentPath.isNotEmpty() &&
            (!MawConfig.boolValue("maw_video_bg_pause_inactive") || hasWindowFocus())
    }

    private fun startLoopWatcher() {
        removeCallbacks(loopWatcher)
        if (isAttachedToWindow && !isPausedExternally && visibility == VISIBLE && shouldPlayNow()) {
            postDelayed(loopWatcher, 160L)
        }
    }

    fun syncFromConfig() {
        val local = profile?.takeIf { it.key == MawChatVideoActivity.profile(account, dialogId)?.key }
            ?.let(MawChatVideoActivity::resolve)
        val path = when {
            blurredBackdropMode && !MawGlass.unifiedBackground() -> ""
            local != null -> local
            // A chat never downloads a wallpaper or changes the global selection.
            account >= 0 -> resolveActiveVideoPath()
            MawConfig.boolValue("maw_video_bg_enabled") -> resolveActivePathAndDownloadIfNeeded()
            else -> ""
        }
        if (path.isEmpty()) {
            visibility = GONE
            removeCallbacks(loopWatcher)
            cancelBridge()
            currentPath = ""
            loopBridgePath = ""
            loopBridgeBmp = null
            releasePlayer(keepSurface = true)
            return
        }
        // Per-chat frames must never reach the global glass preview cache.
        if (local == null) getCachedVideoFrame(null)
        ensureLoopBridgeFrame(path)
        applyVisualParams()
        if (path != currentPath || mediaPlayer == null) {
            currentPath = path
            startPlaybackIfSurfaceReady()
        } else {
            applyTransform()
        }
        visibility = VISIBLE
        updatePlayback()
        invalidate()
    }

    private fun resolveActivePathAndDownloadIfNeeded(): String {
        val resolved = resolveActiveVideoPath()
        if (resolved.isNotEmpty()) return resolved
        val preset = MawConfig.intValue("maw_live_wallpaper")
        if (preset in 1..MawLiveWallpapers.COUNT) {
            MawLiveWallpapers.downloadVideo(preset) { downloaded ->
                if (!downloaded.isNullOrEmpty()) {
                    MawConfig.setString("maw_video_bg_path", downloaded)
                }
            }
        }
        return ""
    }

    private fun ensureLoopBridgeFrame(path: String) {
        if (loopBridgePath == path && loopBridgeBmp?.isRecycled == false) return
        loopBridgePath = path
        loopBridgeBmp = null
        Utilities.globalQueue.postRunnable {
            var retriever: MediaMetadataRetriever? = null
            try {
                retriever = MediaMetadataRetriever()
                retriever.setDataSource(path)
                val raw = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (raw != null) {
                    val scale = min(1f, 540f / max(raw.width, raw.height).toFloat())
                    val sw = max(64, (raw.width * scale).toInt())
                    val sh = max(64, (raw.height * scale).toInt())
                    val scaled = Bitmap.createScaledBitmap(raw, sw, sh, true)
                    val software = if (scaled.config != Bitmap.Config.ARGB_8888) {
                        scaled.copy(Bitmap.Config.ARGB_8888, false)
                    } else {
                        scaled
                    }
                    if (raw !== scaled && raw !== software) raw.recycle()
                    if (scaled !== software) scaled.recycle()
                    if (loopBridgePath == path) {
                        loopBridgeBmp = software
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { retriever?.release() } catch (_: Throwable) {}
            }
        }
    }

    private fun applyVisualParams() {
        cachedTintPct = MawConfig.intValue("maw_video_bg_tint").coerceIn(0, 80)
        cachedDimPct = MawConfig.intValue("maw_video_bg_dim").coerceIn(0, 90)
        val flip = MawConfig.boolValue("maw_video_bg_flip")
        textureView.scaleX = if (flip) -1f else 1f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val userBlur = MawConfig.intValue("maw_video_bg_blur").coerceIn(0, 48)
            // Cap live video RenderEffect blur radius so mobile GPUs stay locked at 60-120 FPS!
            val blurDp = if (blurredBackdropMode) min(14f, max(userBlur * 0.45f, 10f)) else min(userBlur * 0.55f, 18f)
            val satPct = MawConfig.intValue("maw_video_bg_saturation").coerceIn(0, 200)
            var effect: RenderEffect? = null
            if (blurDp > 0.5f) {
                val r = AndroidUtilities.dpf2(blurDp).coerceIn(1f, 48f)
                effect = RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
            }
            if (satPct != 100) {
                val cm = ColorMatrix().apply { setSaturation(satPct / 100f) }
                val satEffect = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
                effect = if (effect != null) RenderEffect.createChainEffect(satEffect, effect) else satEffect
            }
            textureView.setRenderEffect(effect)
        }
    }

    private fun applySpeed() {
        val mp = mediaPlayer ?: return
        if (!prepared) return
        try {
            val speed = (MawConfig.intValue("maw_video_bg_speed").coerceIn(25, 250) / 100f)
            val params = mp.playbackParams
            if (params.speed != speed) {
                params.speed = speed
                mp.playbackParams = params
            }
        } catch (_: Throwable) {}
    }

    private fun applyTransform() {
        val vw = textureView.width.toFloat()
        val vh = textureView.height.toFloat()
        if (vw <= 0f || vh <= 0f || videoW <= 0 || videoH <= 0) return

        val fit = MawConfig.intValue("maw_video_bg_fit").coerceIn(0, 2)
        val zoom = MawConfig.intValue("maw_video_bg_zoom").coerceIn(80, 200) / 100f
        val videoAspect = videoW.toFloat() / videoH.toFloat()
        val viewAspect = vw / vh

        var sx = 1f
        var sy = 1f
        when (fit) {
            0 -> { // Cover
                if (videoAspect > viewAspect) sx = videoAspect / viewAspect else sy = viewAspect / videoAspect
            }
            1 -> { // Contain
                if (videoAspect > viewAspect) sy = viewAspect / videoAspect else sx = videoAspect / viewAspect
            }
        }
        sx *= zoom
        sy *= zoom

        val matrix = Matrix()
        matrix.setScale(sx, sy, vw * 0.5f, vh * 0.5f)
        textureView.setTransform(matrix)
    }

    private fun startPlaybackIfSurfaceReady() {
        val surf = surface ?: return
        val path = currentPath
        if (path.isEmpty() || !File(path).isFile || !isAttachedToWindow) return
        cancelBridge()
        removeCallbacks(loopWatcher)
        textureView.alpha = 0f
        releasePlayer(keepSurface = true)
        var mp: MediaPlayer? = null
        try {
            mp = MediaPlayer()
            mp.apply {
                setSurface(surf)
                setDataSource(path)
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { player, w, h ->
                    if (player !== mediaPlayer) return@setOnVideoSizeChangedListener
                    videoW = w
                    videoH = h
                    applyTransform()
                }
                setOnPreparedListener { player ->
                    if (player !== mediaPlayer) return@setOnPreparedListener
                    prepared = true
                    durationMs = try { player.duration } catch (_: Throwable) { 0 }
                    applyTransform()
                    updatePlayback()
                }
                setOnInfoListener { player, event, _ ->
                    if (player === mediaPlayer && event == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        textureView.alpha = 1f
                    }
                    false
                }
                setOnErrorListener { player, _, _ ->
                    if (player === mediaPlayer) {
                        removeCallbacks(loopWatcher)
                        cancelBridge()
                        releasePlayer(keepSurface = true)
                        visibility = GONE
                    }
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        } catch (e: Throwable) {
            try { mp?.release() } catch (_: Throwable) {}
            FileLog.e("MawVideoBgView start error", e)
        }
    }

    private fun checkSeamlessBridge() {
        if (bridging || !prepared || durationMs < 2200) return
        val bmp = loopBridgeBmp
        if (bmp == null || bmp.isRecycled) return
        val mp = mediaPlayer ?: return
        val pos = try {
            if (!mp.isPlaying) return
            mp.currentPosition
        } catch (_: Throwable) {
            return
        }
        val remaining = durationMs - pos
        if (remaining in 1..480) {
            startSeamlessBridge(remaining.toLong().coerceIn(220L, 460L))
        }
    }

    private fun startSeamlessBridge(fadeInMs: Long) {
        bridging = true
        cancelBridge(resetFlag = false)
        var seekDone = false
        bridgeAnimator = ValueAnimator.ofFloat(0f, 1f, 0f).apply {
            duration = fadeInMs + 340L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val v = (anim.animatedValue as Float).coerceIn(0f, 1f)
                bridgeAlpha = v
                if (!seekDone && anim.animatedFraction >= 0.52f) {
                    seekDone = true
                    try {
                        mediaPlayer?.seekTo(0)
                    } catch (_: Throwable) {}
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    bridgeAlpha = 0f
                    bridging = false
                    invalidate()
                }
                override fun onAnimationCancel(animation: Animator) {
                    bridgeAlpha = 0f
                    bridging = false
                    invalidate()
                }
            })
            start()
        }
    }

    private fun cancelBridge(resetFlag: Boolean = true) {
        val anim = bridgeAnimator
        bridgeAnimator = null
        if (anim != null) {
            anim.removeAllListeners()
            anim.cancel()
        }
        bridgeAlpha = 0f
        if (resetFlag) bridging = false
    }

    private fun releasePlayer(keepSurface: Boolean = false) {
        val old = mediaPlayer
        mediaPlayer = null
        prepared = false
        durationMs = 0
        if (old != null) {
            try { old.setOnPreparedListener(null) } catch (_: Throwable) {}
            try { old.setOnVideoSizeChangedListener(null) } catch (_: Throwable) {}
            try { old.setOnErrorListener(null) } catch (_: Throwable) {}
            try { old.setOnInfoListener(null) } catch (_: Throwable) {}
            try { old.stop() } catch (_: Throwable) {}
            try { old.release() } catch (_: Throwable) {}
        }
        if (!keepSurface) {
            try { surface?.release() } catch (_: Throwable) {}
            surface = null
            currentPath = ""
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (visibility != VISIBLE) return
        val w = width.toFloat()
        val h = height.toFloat()

        // Zero-cost smooth crossfade loop bridge over the last 450ms -> seek 0 -> fade out
        if (bridgeAlpha > 0.01f) {
            val bmp = loopBridgeBmp
            if (bmp != null && !bmp.isRecycled && w > 0f && h > 0f) {
                val scale = max(w / bmp.width.toFloat(), h / bmp.height.toFloat())
                val sw = bmp.width * scale
                val sh = bmp.height * scale
                bridgeRect.set((w - sw) * 0.5f, (h - sh) * 0.5f, (w + sw) * 0.5f, (h + sh) * 0.5f)
                bridgePaint.alpha = (bridgeAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(bmp, null, bridgeRect, bridgePaint)
            }
        }

        if (cachedTintPct > 0) {
            tintPaint.color = MawGlass.withAlphaF(MawGlass.accentColor(), cachedTintPct / 100f)
            canvas.drawRect(0f, 0f, w, h, tintPaint)
        }
        if (blurredBackdropMode) {
            val dark = MawGlass.isDarkTheme()
            val alpha = ((MawGlass.panelOpacity() / 100f) * 0.50f + 0.22f).coerceIn(0.26f, 0.56f)
            scrimPaint.color = MawGlass.withAlphaF(if (dark) Color.rgb(16, 15, 22) else Color.rgb(246, 244, 250), alpha)
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
        } else if (cachedDimPct > 0) {
            scrimPaint.color = Color.argb((cachedDimPct * 255 / 100).coerceIn(0, 230), 0, 0, 0)
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
        }
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        try { surface?.release() } catch (_: Throwable) {}
        surface = Surface(st)
        startPlaybackIfSurfaceReady()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        applyTransform()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        removeCallbacks(loopWatcher)
        cancelBridge()
        releasePlayer(keepSurface = true)
        try { surface?.release() } catch (_: Throwable) {}
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        if (prepared && textureView.alpha == 0f) textureView.alpha = 1f
    }

    companion object {
        private val frameLock = Any()
        @Volatile private var cachedFramePath: String = ""
        @Volatile private var cachedFrameBmp: Bitmap? = null
        @Volatile private var extractingFrame: Boolean = false

        @JvmStatic
        fun resolveActiveVideoPath(): String {
            if (!MawConfig.boolValue("maw_video_bg_enabled")) return ""
            val custom = MawConfig.stringValue("maw_video_bg_path").trim()
            if (custom.isNotEmpty() && File(custom).exists()) {
                return custom
            }
            val preset = MawConfig.intValue("maw_live_wallpaper")
            if (preset in 1..MawLiveWallpapers.COUNT) {
                MawLiveWallpapers.getCachedVideoPath(preset)?.let { return it }
            }
            return ""
        }

        @JvmStatic
        fun invalidateCachedFrame() {
            synchronized(frameLock) {
                cachedFramePath = ""
                cachedFrameBmp = null
            }
        }

        @JvmStatic
        fun getCachedVideoFrame(onReady: (() -> Unit)?): Bitmap? {
            val path = resolveActiveVideoPath()
            if (path.isEmpty()) return null
            val existing = cachedFrameBmp
            if (existing != null && !existing.isRecycled && cachedFramePath == path) {
                return existing
            }
            val shouldStart = synchronized(frameLock) {
                if (extractingFrame) false else {
                    extractingFrame = true
                    true
                }
            }
            if (shouldStart) {
                Utilities.globalQueue.postRunnable {
                    var retriever: MediaMetadataRetriever? = null
                    try {
                        retriever = MediaMetadataRetriever()
                        retriever.setDataSource(path)
                        val raw = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.getFrameAtTime(0L)
                        if (raw != null) {
                            val scale = min(1f, 360f / max(raw.width, raw.height).toFloat())
                            val sw = max(48, (raw.width * scale).toInt())
                            val sh = max(48, (raw.height * scale).toInt())
                            val scaled = Bitmap.createScaledBitmap(raw, sw, sh, true)
                            val software = if (scaled.config != Bitmap.Config.ARGB_8888) {
                                scaled.copy(Bitmap.Config.ARGB_8888, false)
                            } else {
                                scaled
                            }
                            if (raw !== scaled && raw !== software) raw.recycle()
                            if (scaled !== software) scaled.recycle()
                            synchronized(frameLock) {
                                cachedFramePath = path
                                cachedFrameBmp = software
                                extractingFrame = false
                            }
                            MawGlass.invalidateCache()
                            if (onReady != null) {
                                AndroidUtilities.runOnUIThread(onReady)
                            }
                        } else {
                            synchronized(frameLock) { extractingFrame = false }
                        }
                    } catch (_: Throwable) {
                        synchronized(frameLock) { extractingFrame = false }
                    } finally {
                        try { retriever?.release() } catch (_: Throwable) {}
                    }
                }
            }
            return existing?.takeIf { !it.isRecycled }
        }

        @JvmStatic
        fun isActive(): Boolean {
            if (!MawConfig.boolValue("maw_video_bg_enabled")) return false
            val path = MawConfig.stringValue("maw_video_bg_path").trim()
            if (path.isNotEmpty() && File(path).exists()) return true
            return MawConfig.intValue("maw_live_wallpaper") in 1..MawLiveWallpapers.COUNT
        }
    }
}
