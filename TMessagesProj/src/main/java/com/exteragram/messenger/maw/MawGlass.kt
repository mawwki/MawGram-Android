package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.Theme
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_glass.h & maw_glass.cpp.
 *
 * High-performance Android implementation:
 * - Lock-free @Volatile cached config primitives (ZERO map/string parsing on UI draw hot paths)
 * - Background async wallpaper generation & stackBlur on Utilities.globalQueue (NEVER blocks UI thread)
 * - Reusable Paint / Path / Rect / RectF / IntArray objects (ZERO per-frame GC churn)
 * - Captures current Telegram chat wallpaper (or atmospheric/MD3E wallpaper) for true Unified Blurred Glass
 *   across DialogsActivity, ChatActivity, Settings, Profiles, and MawGram preferences!
 */
object MawGlass {

    const val STYLE_GLASS_MD3E = 0
    const val STYLE_MD3E = 1
    const val STYLE_BASE_MD3 = 2
    const val STYLE_TELEGRAM = 3

    data class AccentPreset(val name: String, val hex: String)

    @JvmField
    val ACCENT_PRESETS: List<AccentPreset> = listOf(
        AccentPreset("Expressive Violet", "#9B72F2"),
        AccentPreset("Warm Peach", "#E89B82"),
        AccentPreset("Berry Rose", "#D48C9E"),
        AccentPreset("Sage Mint", "#7DAEA3"),
        AccentPreset("Ocean Sky", "#6BA3D6"),
        AccentPreset("Dusty Mauve", "#A6979C")
    )

    // --- Fast @Volatile cache (rebuilt only on config change) ---
    private val versionCounter = AtomicInteger(1)
    @Volatile private var fastGlass = true
    @Volatile private var fastMd3 = true
    @Volatile private var fastBaseMd3 = false
    @Volatile private var fastUnifiedBg = true
    @Volatile private var fastBlur = 30
    @Volatile private var fastPanelOpacity = 42
    @Volatile private var fastBubbleOpacity = 54
    @Volatile private var fastBorder = false
    @Volatile private var fastRadius = 18
    @Volatile private var fastAccent = MawPalette.DEFAULT_SEED
    @Volatile private var fastAvatarShape = 1
    @Volatile private var fastAvatarRotate = false
    /** 0 = the original mixed MD3E set, 1..9 = one of the nine [MawAvatarShapes] shapes for every figure. */
    @Volatile private var fastBgShape = 0
    /** Recolour the Telegram wallpaper toward the accent colour (see tintWallpaperToAccent). */
    @Volatile private var fastBgAccentTint = true
    @Volatile private var fastBgFiguresEnabled = true
    @Volatile private var fastBgGradientEnabled = false
    @Volatile private var fastBgGradientStart = Color.rgb(108, 92, 231)
    @Volatile private var fastBgGradientEnd = Color.rgb(0, 188, 212)
    @Volatile private var fastBgGradientAngle = 135
    private var cachedBackdropGradient: LinearGradient? = null
    private var cachedBackdropGradientKey: Long = 0L
    @Volatile private var fastExpressive = true
    @Volatile private var fastFrameless = true
    @Volatile private var fastCacheInit = false

    // --- Reusable UI-thread drawing primitives (0 allocations in onDraw) ---
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val tmpPath = Path()
    private val tmpRadii = FloatArray(8)
    private val tmpRect = Rect()
    private val tmpSrcRect = Rect()
    private val tmpRectF = RectF()
    private val tmpInsetF = RectF()
    private val tmpLoc = IntArray(2)

    private class BlurCache {
        @Volatile var width: Int = 0
        @Volatile var height: Int = 0
        /** Window size the bitmaps in this slot were generated for: the slice is mapped with it, not with the size asked now. */
        @Volatile var refWidth: Int = 0
        @Volatile var refHeight: Int = 0
        @Volatile var blurStrength: Int = -1
        @Volatile var nightMode: Boolean = false
        @Volatile var md3eMode: Boolean = false
        @Volatile var bgTint: Boolean = true
        @Volatile var accent: Int = 0
        @Volatile var sourceHash: Int = 0
        @Volatile var studioStyle: Int = 0
        @Volatile var crisp: Bitmap? = null
        @Volatile var blurred: Bitmap? = null
        @Volatile var generating: Boolean = false
        @Volatile var generation: Long = 0
    }

    @Volatile private var lastPhotoCheckHash: Int = 0
    @Volatile private var lastPhotoCheckResult: Boolean = false

    private val cache = BlurCache()
    private val cacheLock = Any()

    @JvmStatic fun wallpaperGeneration(): Long = cache.generation

    /**
     * The tallest window the backdrop was drawn for at the current width. The IME shrinks the window, and a backdrop
     * that follows the shrunk window is re-cropped on every keyboard toggle - which reads as the wallpaper jumping,
     * and, while the new one renders, as the flat surface colour showing at the top of the screen.
     */
    @Volatile private var backdropWidth: Int = 0
    @Volatile private var backdropHeight: Int = 0

    /** Every view that asked for the backdrop: all of them are redrawn when a new bitmap lands. */
    private val backdropRequesters = ArrayList<WeakReference<View>>()

    private const val MAX_BACKDROP_REQUESTERS = 8
    /** Repaint interval for animated figures on the unified glass backdrop (see paintUnifiedWindowBackground). */
    private const val UNIFIED_FIGURE_TICK_MS = 40L

    // Figures over the unified glass backdrop are lifted and accent-tinted (see bgFigureColor)
    private const val GLASS_FIGURE_ALPHA_SCALE_LIGHT = 1.30f
    private const val GLASS_FIGURE_ALPHA_SCALE_DARK = 1.16f
    private const val GLASS_FIGURE_TINT_LIGHT = 0.30f
    private const val GLASS_FIGURE_TINT_DARK = 0.22f

    @JvmStatic
    fun styleVersion(): Int {
        if (!fastCacheInit) refreshFastCache()
        return versionCounter.get()
    }

    @JvmStatic
    @Synchronized
    fun refreshFastCache() {
        fastGlass = MawConfig.boolValue("maw_glass")
        fastMd3 = MawConfig.boolValue("md3")
        fastBaseMd3 = MawConfig.boolValue("maw_base_md3")
        fastUnifiedBg = MawConfig.boolValue("maw_glass_unified_bg")
        fastBlur = MawConfig.intValue("maw_glass_blur").coerceIn(0, 48)
        fastPanelOpacity = MawConfig.intValue("maw_glass_opacity").coerceIn(15, 85)
        fastBubbleOpacity = MawConfig.intValue("maw_glass_bubble_opacity").coerceIn(20, 95)
        fastBorder = MawConfig.boolValue("maw_glass_border")
        fastRadius = MawConfig.intValue("maw_glass_radius").coerceIn(8, 28)
        fastAvatarShape = MawConfig.intValue("maw_avatar_shape").coerceIn(0, 8)
        fastAvatarRotate = MawConfig.boolValue("maw_avatar_rotate")
        fastBgShape = MawConfig.intValue("maw_bg_shape").coerceIn(0, 9)
        fastBgAccentTint = MawConfig.boolValue("maw_bg_accent_tint")
        fastBgFiguresEnabled = MawConfig.boolValue("maw_bg_figures_enabled")
        fastBgGradientEnabled = MawConfig.boolValue("maw_bg_gradient_enabled")
        fastBgGradientAngle = MawConfig.intValue("maw_bg_gradient_angle").coerceIn(0, 360)
        fastBgGradientStart = parseBackgroundColor(MawConfig.stringValue("maw_bg_gradient_start"), Color.rgb(108, 92, 231))
        fastBgGradientEnd = parseBackgroundColor(MawConfig.stringValue("maw_bg_gradient_end"), Color.rgb(0, 188, 212))
        fastExpressive = MawConfig.boolValue("md3_expressive")
        fastFrameless = MawConfig.boolValue("maw_frameless")

        val hex = MawConfig.stringValue("maw_accent_color").trim()
        fastAccent = if (hex.isNotEmpty()) {
            try {
                Color.parseColor(if (hex.startsWith("#")) hex else "#$hex")
            } catch (_: IllegalArgumentException) {
                MawPalette.DEFAULT_SEED
            }
        } else {
            MawPalette.DEFAULT_SEED
        }

        fastCacheInit = true
        cachedBackdropGradient = null
        versionCounter.incrementAndGet()
        MawThemeOverlay.invalidateCache()
    }

    // --- Style modes (O(1), zero locks) ---

    @JvmStatic fun enabled(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastGlass }
    @JvmStatic fun md3Enabled(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastMd3 }
    @JvmStatic fun baseMd3Mode(): Boolean { if (!fastCacheInit) refreshFastCache(); return !fastGlass && fastMd3 && fastBaseMd3 }
    @JvmStatic fun md3ExpressiveMode(): Boolean { if (!fastCacheInit) refreshFastCache(); return !fastGlass && fastMd3 && !fastBaseMd3 }
    @JvmStatic fun isTelegramMode(): Boolean { if (!fastCacheInit) refreshFastCache(); return !fastGlass && !fastMd3 }

    @JvmStatic
    fun currentStyleMode(): Int {
        if (!fastCacheInit) refreshFastCache()
        return when {
            fastGlass -> STYLE_GLASS_MD3E
            fastMd3 && fastBaseMd3 -> STYLE_BASE_MD3
            fastMd3 -> STYLE_MD3E
            else -> STYLE_TELEGRAM
        }
    }

    @JvmStatic
    fun setStyleMode(mode: Int) {
        val idx = if (mode in STYLE_GLASS_MD3E..STYLE_TELEGRAM) mode else STYLE_GLASS_MD3E
        val md3On = idx != STYLE_TELEGRAM
        MawConfig.setBool("maw_glass", idx == STYLE_GLASS_MD3E)
        MawConfig.setBool("maw_base_md3", idx == STYLE_BASE_MD3)
        MawConfig.setBool("md3", md3On)
        MawConfig.setBool("md3_rounded_selection", md3On)
        MawConfig.setBool("md3_floating_field", md3On)
        MawConfig.setBool("md3_expressive", md3On)
        refreshFastCache()
        syncMd3Palette()
        invalidateCache()
        notifyStyleChanged()
    }

    @JvmStatic
    fun syncMd3Palette() {
        refreshFastCache()
        MawPalette.setAccent(fastAccent)
        MawPalette.setExpressiveSurface(md3ExpressiveMode())
        MawPalette.invalidateCache()
        MawThemeOverlay.invalidateCache()
    }

    @JvmStatic
    fun notifyStyleChanged() {
        refreshFastCache()
        AndroidUtilities.runOnUIThread {
            NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.didSetNewTheme,
                false,
                false
            )
            // the style/accent/blur changed: the cached backdrop is stale, rebuild it now so no screen shows the
            // previous wallpaper (or the flat surface colour) for a frame after this
            prewarmBackdrop()
        }
    }

    // --- Fast parameter getters ---

    @JvmStatic fun frameless(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastFrameless }
    @JvmStatic fun blurStrength(): Int { if (!fastCacheInit) refreshFastCache(); return fastBlur }
    @JvmStatic fun panelOpacity(): Int { if (!fastCacheInit) refreshFastCache(); return fastPanelOpacity }
    @JvmStatic fun bubbleOpacity(): Int { if (!fastCacheInit) refreshFastCache(); return fastBubbleOpacity }
    @JvmStatic fun borderEnabled(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastGlass && fastBorder }
    @JvmStatic fun unifiedBackground(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastGlass && fastUnifiedBg }
    @JvmStatic fun shouldUseAtmosphericWallpaper(): Boolean = md3ExpressiveMode() || unifiedBackground()
    @JvmStatic fun cornerRadius(): Int { if (!fastCacheInit) refreshFastCache(); return fastRadius }
    @JvmStatic fun cornerRadiusPx(): Float = AndroidUtilities.dpf2(cornerRadius().toFloat())
    @JvmStatic fun accentColor(): Int { if (!fastCacheInit) refreshFastCache(); return fastAccent }
    @JvmStatic fun animIntensity(): Int = MawMotion.intensity()
    @JvmStatic fun avatarShape(): Int { if (!fastCacheInit) refreshFastCache(); return fastAvatarShape }
    @JvmStatic fun avatarRotate(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastAvatarRotate }
    /** 0 = the mixed MD3E figure set, 1..9 = [MawAvatarShapes] index 0..8 used for every backdrop figure. */
    @JvmStatic fun bgShape(): Int { if (!fastCacheInit) refreshFastCache(); return fastBgShape }
    /** -1 for the mixed set, 0..8 for a concrete [MawAvatarShapes] shape. */
    @JvmStatic fun bgShapeIndex(): Int { if (!fastCacheInit) refreshFastCache(); return fastBgShape - 1 }
    @JvmStatic fun bgAccentTint(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastBgAccentTint }
    @JvmStatic fun bgFiguresEnabled(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastBgFiguresEnabled }
    @JvmStatic fun bgGradientEnabled(): Boolean { if (!fastCacheInit) refreshFastCache(); return fastBgGradientEnabled }
    @JvmStatic fun bgGradientStart(): Int { if (!fastCacheInit) refreshFastCache(); return fastBgGradientStart }
    @JvmStatic fun bgGradientEnd(): Int { if (!fastCacheInit) refreshFastCache(); return fastBgGradientEnd }
    @JvmStatic fun bgGradientAngle(): Int { if (!fastCacheInit) refreshFastCache(); return fastBgGradientAngle }
    /** Whether the backdrop figures are drawn at all in the current style (MD3E or the unified glass backdrop). */
    @JvmStatic fun backdropFiguresEnabled(): Boolean {
        if (!fastCacheInit) refreshFastCache()
        return fastBgFiguresEnabled && (md3ExpressiveMode() || unifiedBackground())
    }
    /** Whether the backdrop figures are currently animating (and the views painting them must keep invalidating). */
    @JvmStatic fun figuresAnimated(): Boolean {
        if (!fastCacheInit) refreshFastCache()
        return (MawStudio.active() || (fastBgFiguresEnabled && fastExpressive)) &&
            (md3ExpressiveMode() || unifiedBackground()) && MawStudio.moving()
    }
    @JvmStatic fun scheduleBackdrop(view: View, fallback: Long) {
        if (!figuresAnimated() || !view.isShown || view.windowVisibility != View.VISIBLE) return
        if (MawStudio.active()) MawStudio.invalidateOnFrame(view)
        else view.postInvalidateDelayed(fallback)
    }

    @JvmStatic fun backdropFrameMs(fallback: Long): Long =
        if (MawStudio.active()) MawStudio.frameMs() else fallback

    @JvmStatic fun isDarkTheme(): Boolean = Theme.isCurrentThemeDark()

    /**
     * Keep floating surfaces in the same tonal family as the list behind them.
     */
    @JvmStatic
    @JvmOverloads
    fun accentSurfaceColor(dark: Boolean = isDarkTheme(), strength: Double = 1.0): Int {
        if (!md3Enabled()) return 0
        val accent = accentColor()
        val s = strength.coerceIn(0.0, 2.0)
        if (enabled() || md3ExpressiveMode()) {
            val palette = MawPalette.compute(accent, dark)
            return blendColors(palette.surface, palette.surfaceContainer, 0.5 * s)
        }
        return if (dark) {
            blendColors(accent, Color.BLACK, 0.40 * s)
        } else {
            blendColors(accent, Color.WHITE, 0.58 * s)
        }
    }

    /** [accentSurfaceColor] when the MawGram style is on, [fallback] (the stock theme colour) otherwise. */
    @JvmStatic
    @JvmOverloads
    fun accentSurfaceColorOr(fallback: Int, dark: Boolean = isDarkTheme(), strength: Double = 1.0): Int {
        val c = accentSurfaceColor(dark, strength)
        return if (c != 0) c else fallback
    }

    /**
     * The light/dark of the surface being drawn, not of the app: a chat with a theme of its own is light or dark by
     * itself (see ChatActivity.ThemeDelegate.isDark), so a panel drawn there with the app's darkness becomes a plate
     * of the wrong colour - a dark bar and a dark composer in a light chat, and the other way round.
     */
    @JvmStatic
    fun isDarkTheme(provider: Theme.ResourcesProvider?): Boolean {
        if (provider == null) return isDarkTheme()
        return try {
            provider.isDark()
        } catch (_: Throwable) {
            isDarkTheme()
        }
    }

    private fun parseBackgroundColor(value: String?, fallback: Int): Int {
        val hex = value?.trim().orEmpty()
        if (hex.isEmpty()) return fallback
        return try {
            Color.parseColor(if (hex.startsWith("#")) hex else "#$hex")
        } catch (_: IllegalArgumentException) {
            fallback
        }
    }

    @JvmStatic
    fun blendColors(a: Int, b: Int, tIn: Double): Int {
        val t = tIn.coerceIn(0.0, 1.0)
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt().coerceIn(0, 255)
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt().coerceIn(0, 255)
        val al = (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(al, r, g, bl)
    }

    @JvmStatic
    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    @JvmStatic
    fun withAlphaF(color: Int, alphaF: Float): Int =
        withAlpha(color, (alphaF.coerceIn(0f, 1f) * 255f).roundToInt())

    @JvmStatic
    fun glassBorderColor(dark: Boolean, active: Boolean = false): Int = RIM

    const val RIM = 0x1fffffff

    @JvmStatic fun expressivePanels(): Boolean = enabled() || md3ExpressiveMode()

    @JvmStatic fun drawActionCircle(canvas: Canvas, x: Float, y: Float, diameter: Float, alpha: Float) {
        if (!enabled() || alpha <= 0f || diameter <= 0f) return
        val r = min(AndroidUtilities.dpf2(21f), diameter / 2)
        val dark = isDarkTheme()
        fillPaint.color = withAlphaF(if (dark) Color.WHITE else accentSurfaceColor(false),
            (if (dark) 0.105f else 0.64f) * alpha)
        canvas.drawCircle(x, y, r, fillPaint)
        if (borderEnabled()) {
            setRim(alpha)
            canvas.drawCircle(x, y, r - rimPaint.strokeWidth / 2, rimPaint)
        }
    }

    @JvmStatic
    fun invalidateCache() {
        trimMemory()
        // An empty slot means the next draw paints the flat surface colour - a dark plate at the top of the screen
        // for as long as the new bitmap takes. Rebuild it right away, in the background, so that window is one frame.
        prewarmBackdrop()
    }

    /**
     * Drops the generated backdrop bitmaps but keeps the geometry and the style parameters.
     *
     * Called when the process is deliberately kept warm in the background: the crisp and the blurred slices are two
     * full-screen ARGB bitmaps, several megabytes each, and a fat cached process is the first one the low-memory
     * killer takes - which would defeat the whole point of staying warm. Handing them back is what lets the process
     * survive; [prewarmBackdrop] rebuilds them on the next foreground.
     *
     * The bitmaps are only dropped, never recycled: [paintWallpaperSlice] may still be holding one in a local for
     * the frame that is being drawn, and a use-after-recycle is a crash. On API 26+ the pixels live in the native
     * allocator and are released as soon as the last reference goes, so dropping the reference is the release.
     */
    @JvmStatic
    fun trimInactiveLayers(background: Boolean) {
        volumeState.remove()
        MawStudio.trimMemory(background)
        MawStudioBackdrop.trimMemory(background)
        if (background) trimMemory()
    }

    @JvmStatic
    fun trimMemory() {
        synchronized(cacheLock) {
            cache.generation++
            cache.crisp = null
            cache.blurred = null
            cache.width = 0
            cache.height = 0
            cache.blurStrength = -1
            cache.generating = false
        }
    }

    /**
     * Generates the backdrop for the whole screen ahead of time, so the first frame of a screen that is being opened
     * (and the first frame after a style, accent or wallpaper change) already has the wallpaper instead of the flat
     * colour. Runs the generation on [Utilities.globalQueue]; safe to call from the UI thread only.
     */
    @JvmStatic
    fun prewarmBackdrop() {
        if (!shouldUseAtmosphericWallpaper()) return
        val w = AndroidUtilities.displaySize.x
        val h = AndroidUtilities.displaySize.y
        if (w <= 0 || h <= 0) return
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread { prewarmBackdrop() }
            return
        }
        try {
            getCachedWallpaperOrSchedule(w, h, blurred = true, photoSource = null, invalidateView = null)
        } catch (_: Throwable) {
        }
    }

    /** Reference width of the bitmap currently in the slot (the window size it was generated for). */
    @JvmStatic
    fun cachedReferenceWidth(): Int = cache.refWidth

    /** Reference height of the bitmap currently in the slot (the window size it was generated for). */
    @JvmStatic
    fun cachedReferenceHeight(): Int = cache.refHeight

    @JvmStatic
    fun applyHardwareBlur(view: View?, radiusDp: Float) {
        if (view == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (radiusDp <= 0.5f || !enabled()) {
            view.setRenderEffect(null)
        } else {
            val r = AndroidUtilities.dpf2(radiusDp).coerceIn(1f, 80f)
            view.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        }
    }

    /**
     * Try to fetch the active video wallpaper keyframe first, otherwise current Telegram photo wallpaper.
     */
    private fun currentTelegramPhotoWallpaper(invalidateView: View? = null): Bitmap? {
        try {
            if (MawVideoBgView.isActive()) {
                val existing = MawVideoBgView.getCachedVideoFrame(null)
                if (existing != null && !existing.isRecycled) {
                    return existing
                }
                val viewRef = if (invalidateView != null) WeakReference(invalidateView) else null
                val vf = MawVideoBgView.getCachedVideoFrame { viewRef?.get()?.invalidate() }
                if (vf != null && !vf.isRecycled) {
                    return vf
                }
            }
        } catch (_: Throwable) {
        }
        return try {
            val d = Theme.getCachedWallpaper()
            if (d is BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled && isPhotoWallpaper(d.bitmap)) {
                d.bitmap
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    // --- Atmospheric & MD3E Wallpaper Generation (runs OFF UI thread!) ---

    @JvmStatic
    fun isPhotoWallpaper(bmp: Bitmap?): Boolean {
        if (bmp == null || bmp.isRecycled || bmp.width < 16 || bmp.height < 16) return false
        val h = System.identityHashCode(bmp)
        if (h == lastPhotoCheckHash) return lastPhotoCheckResult
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.config == Bitmap.Config.HARDWARE) {
            lastPhotoCheckHash = h
            lastPhotoCheckResult = false
            return false
        }
        val res = try {
            val c1 = bmp.getPixel(bmp.width / 4, bmp.height / 4)
            val c2 = bmp.getPixel(bmp.width * 3 / 4, bmp.height * 3 / 4)
            val c3 = bmp.getPixel(bmp.width / 2, bmp.height / 2)
            val diff = abs(Color.red(c1) - Color.red(c2)) +
                abs(Color.green(c1) - Color.green(c2)) +
                abs(Color.blue(c1) - Color.blue(c2)) +
                abs(Color.red(c1) - Color.red(c3)) +
                abs(Color.green(c1) - Color.green(c3)) +
                abs(Color.blue(c1) - Color.blue(c3))
            diff > 36
        } catch (_: Throwable) {
            false
        }
        lastPhotoCheckHash = h
        lastPhotoCheckResult = res
        return res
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

    @JvmStatic
    fun generateMd3eWallpaper(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap {
        val w = max(32, width)
        val h = max(32, height)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val pal = MawPalette.compute(accent, dark)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val maxDim = max(wf, hf)

        paint.shader = LinearGradient(
            0f, 0f, wf, hf,
            intArrayOf(
                pal.surface,
                blendColors(pal.surface, pal.surfaceContainerLow, 0.72),
                blendColors(pal.surface, pal.primaryContainer, if (dark) 0.16 else 0.14)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, wf, hf, paint)

        run {
            val c = withAlpha(pal.primaryContainer, if (dark) 64 else 82)
            paint.shader = RadialGradient(wf * 0.80f, hf * 0.24f, max(1f, maxDim * 0.48f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        run {
            val c = withAlpha(pal.secondaryContainer, if (dark) 54 else 70)
            paint.shader = RadialGradient(wf * 0.28f, hf * 0.78f, max(1f, maxDim * 0.44f), c, withAlpha(c, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, wf, hf, paint)
        }
        return bmp
    }

    private fun drawCustomBackdropGradient(canvas: Canvas, width: Float, height: Float) {
        val start = fastBgGradientStart
        val end = fastBgGradientEnd
        val angle = fastBgGradientAngle
        val key = (((width.toRawBits().toLong() * 31L + height.toRawBits()) * 31L + start) * 31L + end) * 31L + angle
        var shader = cachedBackdropGradient
        if (shader == null || cachedBackdropGradientKey != key) {
            val radians = Math.toRadians(angle.toDouble())
            val dx = kotlin.math.cos(radians).toFloat()
            val dy = kotlin.math.sin(radians).toFloat()
            val half = ((abs(width * dx) + abs(height * dy)) * 0.5f).coerceAtLeast(1f)
            val cx = width * 0.5f
            val cy = height * 0.5f
            shader = LinearGradient(
                cx - dx * half, cy - dy * half,
                cx + dx * half, cy + dy * half,
                start, end, Shader.TileMode.CLAMP
            )
            cachedBackdropGradient = shader
            cachedBackdropGradientKey = key
        }
        val previous = fillPaint.shader
        val previousAlpha = fillPaint.alpha
        fillPaint.shader = shader
        fillPaint.alpha = 255
        canvas.drawRect(0f, 0f, width, height, fillPaint)
        fillPaint.shader = previous
        fillPaint.alpha = previousAlpha
    }

    @JvmStatic
    @JvmOverloads
    fun paintMd3eAnimatedShapes(
        canvas: Canvas,
        width: Float,
        height: Float,
        accent: Int = accentColor(),
        dark: Boolean = isDarkTheme(),
        alphaScale: Float = 1f,
        tintMix: Float = 0f
    ) {
        if (width <= 1f || height <= 1f) return
        if (MawStudio.active()) {
            MawStudio.paint(canvas, width, height, accent, dark)
            return
        }
        if (fastBgGradientEnabled) drawCustomBackdropGradient(canvas, width, height)
        if (!fastBgFiguresEnabled) return
        val pal = MawPalette.compute(accent, dark)
        val minDim = min(width, height)
        val expressive = fastExpressive && MawStudio.moving()
        val t = if (expressive) ((SystemClock.uptimeMillis() % 600000L) / 1000.0) else 0.0
        val isWide = width > height * 1.15f
        val leftAnchor = if (isWide) width * 0.34f else width * 0.04f

        // The user can pick one shape for every figure in MawGram -> Оформление -> Фон. 0 is the original mixed set
        // (organic blob, cookies, clover); 1..9 maps to MawAvatarShapes 0..8 and draws the five figures in that shape,
        // each spinning at its own speed so the backdrop reads as one family instead of five unrelated blobs.
        val shapeIdx = bgShapeIndex()
        if (shapeIdx >= 0) {
            // 1. Top-right big figure
            run {
                val scale = (1.0 + 0.032 * sin(t * 0.65)).toFloat()
                val figR = minDim * 0.56f * scale
                val cx = width - figR * 0.14f + (10.0 * sin(t * 0.42)).toFloat()
                val cy = figR * 0.32f + (8.0 * cos(t * 0.38)).toFloat()
                fillPaint.color = bgFigureColor(pal.primaryContainer, accent, if (dark) 118 else 138, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (t * 6.5).toFloat(), fillPaint)
            }
            // 2. Lower-left figure
            run {
                val figR = minDim * 0.44f * (1.0 + 0.025 * cos(t * 0.55)).toFloat()
                val cx = leftAnchor + figR * 0.28f
                val cy = height - figR * 0.24f + (9.0 * sin(t * 0.48 + 1.2)).toFloat()
                fillPaint.color = bgFigureColor(pal.secondaryContainer, accent, if (dark) 112 else 132, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (12.0 + t * 5.2).toFloat(), fillPaint)
            }
            // 3. Upper-center small figure
            run {
                val figR = minDim * 0.26f * (1.0 + 0.03 * sin(t * 0.72 + 2.1)).toFloat()
                val cx = (if (isWide) width * 0.44f else width * 0.18f) + (8.0 * cos(t * 0.45)).toFloat() + figR * 0.5f
                val cy = height * 0.10f + (6.0 * sin(t * 0.52)).toFloat() + figR * 0.5f
                fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 105 else 124, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (22.0 - t * 6.0).toFloat(), fillPaint)
            }
            // 4. Mid-right figure
            run {
                val figR = minDim * 0.20f * (1.0 + 0.028 * cos(t * 0.68)).toFloat()
                val cx = width * 0.68f + (7.0 * sin(t * 0.5)).toFloat()
                val cy = height * 0.48f + (7.0 * cos(t * 0.44)).toFloat()
                fillPaint.color = bgFigureColor(pal.surfaceContainerHigh, accent, if (dark) 110 else 128, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (t * 7.5).toFloat(), fillPaint)
            }
            // 5. Bottom-right figure
            run {
                val figR = minDim * 0.24f * (1.0 + 0.024 * sin(t * 0.58 + 0.7)).toFloat()
                val cx = width - figR * 0.36f
                val cy = height - figR * 0.32f + (6.0 * cos(t * 0.46)).toFloat()
                fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 115 else 134, alphaScale, tintMix)
                drawBackdropFigure(canvas, shapeIdx, cx, cy, figR, (7.0 - t * 4.5).toFloat(), fillPaint)
            }
            return
        }

        // 1. Top-right organic amoeba blob
        run {
            val scale = (1.0 + 0.032 * sin(t * 0.65)).toFloat()
            val blobR = minDim * 0.56f * scale
            val dx = (10.0 * sin(t * 0.42)).toFloat()
            val dy = (8.0 * cos(t * 0.38)).toFloat()
            tmpRectF.set(width - blobR * 0.64f + dx, -blobR * 0.18f + dy, width + blobR * 0.36f + dx, blobR * 0.82f + dy)
            fillPaint.color = bgFigureColor(pal.primaryContainer, accent, if (dark) 118 else 138, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.organicBlobPath(tmpRectF, 5, 0.16, 0.06, 18.0 + t * 6.5, tmpPath), fillPaint)
        }
        // 2. Lower-left 10-lobe scalloped cookie
        run {
            val cookieR = minDim * 0.44f * (1.0 + 0.025 * cos(t * 0.55)).toFloat()
            val dy = (9.0 * sin(t * 0.48 + 1.2)).toFloat()
            val left = leftAnchor - cookieR * 0.22f
            val top = height - cookieR * 0.74f + dy
            tmpRectF.set(left, top, left + cookieR, top + cookieR)
            fillPaint.color = bgFigureColor(pal.secondaryContainer, accent, if (dark) 112 else 132, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 10, 0.088, 12.0 + t * 5.2, tmpPath), fillPaint)
        }
        // 3. Upper-center 8-lobe flower
        run {
            val starR = minDim * 0.26f * (1.0 + 0.03 * sin(t * 0.72 + 2.1)).toFloat()
            val dx = (8.0 * cos(t * 0.45)).toFloat()
            val dy = (6.0 * sin(t * 0.52)).toFloat()
            val left = (if (isWide) width * 0.44f else width * 0.18f) + dx
            val top = height * 0.10f + dy
            tmpRectF.set(left, top, left + starR, top + starR)
            fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 105 else 124, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 8, 0.095, 22.0 - t * 6.0, tmpPath), fillPaint)
        }
        // 4. Mid-right 4-leaf clover
        run {
            val cloverR = minDim * 0.20f * (1.0 + 0.028 * cos(t * 0.68)).toFloat()
            val cx = width * 0.68f + (7.0 * sin(t * 0.5)).toFloat()
            val cy = height * 0.48f + (7.0 * cos(t * 0.44)).toFloat()
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate((t * 7.5).toFloat())
            fillPaint.color = bgFigureColor(pal.surfaceContainerHigh, accent, if (dark) 110 else 128, alphaScale, tintMix)
            tmpRectF.set(-cloverR / 2f, -cloverR / 2f, cloverR / 2f, cloverR / 2f)
            canvas.drawPath(MawAvatarShapes.avatarShapePath(tmpRectF, 4, false, tmpPath), fillPaint)
            canvas.restore()
        }
        // 5. Bottom-right 12-lobe cookie
        run {
            val miniR = minDim * 0.24f * (1.0 + 0.024 * sin(t * 0.58 + 0.7)).toFloat()
            val left = width - miniR * 0.86f
            val top = height - miniR * 0.82f + (6.0 * cos(t * 0.46)).toFloat()
            tmpRectF.set(left, top, left + miniR, top + miniR)
            fillPaint.color = bgFigureColor(pal.tertiaryContainer, accent, if (dark) 115 else 134, alphaScale, tintMix)
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 12, 0.09, 7.0 - t * 4.5, tmpPath), fillPaint)
        }
    }

    /**
     * Colour of one backdrop figure. [alphaScale] lifts the opacity and [tintMix] pulls the pastel container colour
     * toward the accent: over the blurred glass backdrop the pure MD3E pastels have nearly the same value as the
     * wallpaper and read as a smudge, while the accent-tinted version keeps the figures recognisable as shapes.
     */
    private fun bgFigureColor(container: Int, accent: Int, alpha: Int, alphaScale: Float, tintMix: Float): Int {
        val a = (alpha * alphaScale).roundToInt().coerceIn(0, 255)
        val c = if (tintMix > 0f) blendColors(container, accent, tintMix.toDouble()) else container
        return withAlpha(c, a)
    }

    /**
     * Draws one backdrop figure of [shapeIdx] (a [MawAvatarShapes] index 0..8) centred at (cx, cy), [size] across,
     * spun by [rotationDeg] around its own centre. Shares the reusable [tmpRectF]/[tmpPath] with the rest of the
     * backdrop drawing so the 30fps repaint allocates nothing.
     */
    private fun drawBackdropFigure(
        canvas: Canvas,
        shapeIdx: Int,
        cx: Float,
        cy: Float,
        size: Float,
        rotationDeg: Float,
        paint: Paint
    ) {
        val half = size * 0.5f
        tmpRectF.set(cx - half, cy - half, cx + half, cy + half)
        MawAvatarShapes.avatarShapePath(tmpRectF, shapeIdx, false, tmpPath)
        if (shapeIdx == 0) {
            // a circle looks the same at any angle: skip the save/rotate/restore
            canvas.drawPath(tmpPath, paint)
            return
        }
        canvas.save()
        canvas.rotate(rotationDeg, cx, cy)
        canvas.drawPath(tmpPath, paint)
        canvas.restore()
    }

    @JvmStatic
    @JvmOverloads
    fun paintMd3eDecorations(canvas: Canvas, rect: RectF, subtle: Boolean = true) {
        if (rect.isEmpty) return
        val dark = isDarkTheme()
        val pal = MawPalette.compute(accentColor(), dark)
        val minDim = min(rect.width(), rect.height())
        val alphaMul = if (subtle) 0.62f else 0.90f
        val expressive = fastExpressive && MawStudio.moving()
        val t = if (expressive) ((SystemClock.uptimeMillis() % 600000L) / 1000.0) else 0.0

        canvas.save()
        canvas.clipRect(rect)

        run {
            val s = (minDim * 0.56f).coerceIn(AndroidUtilities.dpf2(150f), AndroidUtilities.dpf2(360f))
            tmpRectF.set(rect.right - s * 0.56f, rect.top - s * 0.24f, rect.right + s * 0.44f, rect.top + s * 0.76f)
            fillPaint.color = withAlpha(pal.primaryContainer, ((if (dark) 135 else 155) * alphaMul).toInt())
            canvas.drawPath(MawAvatarShapes.organicBlobPath(tmpRectF, 5, 0.15, 0.06, 20.0 + t * 5.0, tmpPath), fillPaint)
        }
        run {
            val s = (minDim * 0.44f).coerceIn(AndroidUtilities.dpf2(120f), AndroidUtilities.dpf2(280f))
            tmpRectF.set(rect.left - s * 0.30f, rect.bottom - s * 0.68f, rect.left + s * 0.70f, rect.bottom + s * 0.32f)
            fillPaint.color = withAlpha(pal.secondaryContainer, ((if (dark) 128 else 148) * alphaMul).toInt())
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 10, 0.088, 14.0 + t * 4.5, tmpPath), fillPaint)
        }
        run {
            val s = (minDim * 0.24f).coerceIn(AndroidUtilities.dpf2(72f), AndroidUtilities.dpf2(155f))
            tmpRectF.set(rect.right - s * 0.72f, rect.bottom - s * 0.78f, rect.right + s * 0.28f, rect.bottom + s * 0.22f)
            fillPaint.color = withAlpha(pal.tertiaryContainer, ((if (dark) 125 else 145) * alphaMul).toInt())
            canvas.drawPath(MawAvatarShapes.scallopedCookiePath(tmpRectF, 12, 0.09, 6.0 - t * 4.0, tmpPath), fillPaint)
        }

        canvas.restore()
    }

    // --- Non-blocking Async Cached Wallpaper & Blur ---

    private fun stableBackdropHeight(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return height
        val knownWidth = backdropWidth
        val knownHeight = backdropHeight
        if (knownWidth != width || height > knownHeight) {
            backdropWidth = width
            backdropHeight = height
            return height
        }
        return knownHeight
    }

    private fun registerBackdropRequester(view: View?) {
        if (view == null) return
        synchronized(backdropRequesters) {
            for (i in backdropRequesters.lastIndex downTo 0) {
                val existing = backdropRequesters[i].get()
                if (existing === view) return
                if (existing == null) backdropRequesters.removeAt(i)
            }
            backdropRequesters.add(WeakReference(view))
            while (backdropRequesters.size > MAX_BACKDROP_REQUESTERS) {
                backdropRequesters.removeAt(0)
            }
        }
    }

    private fun invalidateBackdropRequesters() {
        val views = synchronized(backdropRequesters) {
            val copy = ArrayList(backdropRequesters)
            backdropRequesters.clear()
            copy
        }
        if (views.isEmpty()) return
        AndroidUtilities.runOnUIThread {
            for (ref in views) {
                val v = ref.get() ?: continue
                if (v.isAttachedToWindow) {
                    if (v is org.telegram.ui.Components.SizeNotifierFrameLayout && MawStudio.active()) {
                        v.onUpdateBackgroundDrawable(v.backgroundImage)
                    }
                    v.invalidate()
                }
            }
        }
    }

    @JvmStatic fun studioBackground(): Boolean = shouldUseAtmosphericWallpaper() && MawStudio.active()

    @JvmStatic fun studioGlass(view: View): Bitmap? {
        val root = view.rootView
        val w = root.width.takeIf { it > 0 } ?: AndroidUtilities.displaySize.x
        val h = root.height.takeIf { it > 0 } ?: AndroidUtilities.displaySize.y
        return getCachedWallpaperOrSchedule(w, stableBackdropHeight(w, h), true, null, view)
    }

    @JvmStatic
    fun getCachedWallpaperOrSchedule(
        width: Int,
        height: Int,
        blurred: Boolean,
        photoSource: Bitmap? = null,
        invalidateView: View? = null
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        // The small blur source stays independent of the animated shader's adaptive buffer.
        val scale = min(1f, 400f / max(width, height).toFloat())
        val bw = max(48, (width * scale).roundToInt())
        val bh = max(48, (height * scale).roundToInt())

        val blur = blurStrength()
        val studio = if (photoSource == null && shouldUseAtmosphericWallpaper()) MawStudio.style() else 0
        val night = if (studio > 0) MawStudio.dark(isDarkTheme()) else isDarkTheme()
        val md3e = md3ExpressiveMode()
        val accent = if (studio > 0) MawStudio.accent(accentColor()) else accentColor()
        val bgTint = bgAccentTint()
        val effectiveSource = photoSource ?: if (studio == 0 && !md3e) currentTelegramPhotoWallpaper(invalidateView) else null
        val srcHash = effectiveSource?.hashCode() ?: 0

        val ready = if (blurred) cache.blurred else cache.crisp
        val usable = ready?.takeIf {
            !it.isRecycled && cache.studioStyle == studio &&
                (studio == 0 || (cache.accent == accent && cache.nightMode == night))
        }
        val upToDate = usable != null &&
            cache.width == bw && cache.height == bh &&
            cache.blurStrength == blur && cache.nightMode == night &&
            cache.md3eMode == md3e && cache.bgTint == bgTint && cache.accent == accent &&
            cache.sourceHash == srcHash
        if (upToDate) {
            return usable
        }

        // Everything that wants the backdrop is redrawn when the new bitmap lands, not only the view that happened
        // to start the generation: the others would keep drawing the flat surface colour (or the previous wallpaper)
        // until something unrelated invalidated them.
        registerBackdropRequester(invalidateView)

        // Schedule off-UI-thread generation without blocking the current frame!
        val generation = synchronized(cacheLock) {
            if (cache.generating) return usable
            cache.generating = true
            cache.generation
        }
        val phase = if (studio > 0) MawStudio.phase() else 0f
        Utilities.globalQueue.postRunnable generate@{
                if (generation != cache.generation) return@generate
                try {
                    val base: Bitmap = when {
                        studio > 0 -> MawStudioGl.snapshot(bw, bh, studio, accent, night, phase)
                            ?: generateAtmosphericBase(bw, bh, accent, night)
                        md3e -> generateMd3eWallpaper(bw, bh, accent, night)
                        effectiveSource != null && !effectiveSource.isRecycled -> {
                            val cropped = centerCropBitmap(effectiveSource, bw, bh)
                            // the stock Telegram wallpaper (green gradient + pattern) is recoloured to the accent so
                            // the background follows the chosen accent instead of staying the stock colour
                            if (bgTint) tintWallpaperToAccent(cropped, accent, night) else cropped
                        }
                        else -> generateAtmosphericBase(bw, bh, accent, night)
                    }
                    if (studio == 0 && enabled() && !night) {
                        applyGlassLightDepth(base, accent)
                    }
                    val blurBmp = if (blur > 0) {
                        val factor = (blur / 8.0).coerceIn(1.8, 5.0)
                        val sw = max(32, (bw / factor).toInt())
                        val sh = max(32, (bh / factor).toInt())
                        val small = Bitmap.createScaledBitmap(base, sw, sh, true)
                        val radius = (blur / 2).coerceIn(4, 22)
                        Utilities.stackBlurBitmap(small, radius)
                        if (blur > 22) Utilities.stackBlurBitmap(small, radius / 2)
                        small
                    } else {
                        base
                    }
                    synchronized(cacheLock) {
                        // An old job must not replace a new wallpaper or refill the cache after trimMemory.
                        if (generation != cache.generation) return@generate
                        // the reference size first: the bitmap may be drawn before the fields below are read
                        cache.refWidth = width
                        cache.refHeight = height
                        cache.width = bw
                        cache.height = bh
                        cache.blurStrength = blur
                        cache.nightMode = night
                        cache.md3eMode = md3e
                        cache.bgTint = bgTint
                        cache.accent = accent
                        cache.sourceHash = srcHash
                        cache.studioStyle = studio
                        cache.crisp = base
                        cache.blurred = blurBmp
                        cache.generation++
                        cache.generating = false
                    }
                    invalidateBackdropRequesters()
                } catch (_: Throwable) {
                    synchronized(cacheLock) {
                        if (generation == cache.generation) cache.generating = false
                    }
                }
        }
        // While the new bitmap renders, keep drawing the previous one: the slice is mapped with the size it was
        // generated for (see paintWallpaperSlice), so it stays anchored to the wallpaper instead of jumping, and
        // nothing flashes the opaque surface colour through a screen that already has a backdrop.
        return usable
    }

    /**
     * Recolours the Telegram wallpaper toward the accent colour. The wallpaper's own luminance range is stretched
     * over a three-stop gradient (deep accent shade -> accent a touch darker -> light tint of it), so the gradient
     * direction and the pattern of the original wallpaper survive while its hue becomes the selected accent and the
     * average lands slightly darker than the accent itself - "the background is the accent colour, a bit deeper".
     * Runs on the wallpaper worker thread, never on the UI thread.
     */
    private fun tintWallpaperToAccent(src: Bitmap, accent: Int, dark: Boolean): Bitmap {
        // centerCropBitmap already returned a private mutable bitmap.
        tintBitmapInPlace(src, accent, dark)
        return src
    }

    /**
     * In-place variant of the accent gradient map above, for bitmaps the caller already owns (the small blurred
     * copy the chat header glass blurs its wallpaper from, see WallpaperBitmapProvider). Kept public so the chat's
     * header and status bar show the same accent-tinted wallpaper as the backdrop behind them.
     */
    @JvmStatic
    fun tintBitmapInPlace(bmp: Bitmap, accent: Int, dark: Boolean) {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0 || bmp.isRecycled) return
        val count = w * h
        val pixels = IntArray(count)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)

        var minLum = 1f
        var maxLum = 0f
        for (i in 0 until count) {
            val p = pixels[i]
            val lum = (Color.red(p) * 0.299f + Color.green(p) * 0.587f + Color.blue(p) * 0.114f) / 255f
            if (lum < minLum) minLum = lum
            if (lum > maxLum) maxLum = lum
        }
        val span = maxLum - minLum

        val lo: Int
        val mid: Int
        val hi: Int
        if (dark) {
            lo = blendColors(accent, Color.rgb(6, 5, 9), 0.90)
            mid = blendColors(accent, Color.rgb(10, 8, 14), 0.72)
            hi = blendColors(accent, Color.rgb(120, 108, 132), 0.55)
        } else {
            lo = blendColors(accent, Color.rgb(16, 12, 20), 0.62)
            mid = blendColors(accent, Color.rgb(12, 10, 16), 0.12)
            hi = blendColors(accent, Color.rgb(250, 244, 250), 0.40)
        }
        val lor = Color.red(lo)
        val log = Color.green(lo)
        val lob = Color.blue(lo)
        val mr = Color.red(mid)
        val mg = Color.green(mid)
        val mb = Color.blue(mid)
        val hir = Color.red(hi)
        val hig = Color.green(hi)
        val hib = Color.blue(hi)

        for (i in 0 until count) {
            val p = pixels[i]
            val lum = (Color.red(p) * 0.299f + Color.green(p) * 0.587f + Color.blue(p) * 0.114f) / 255f
            // a flat wallpaper has no range to stretch: put it right at the accent's own shade
            val t = if (span > 0.05f) ((lum - minLum) / span).coerceIn(0f, 1f) else 0.5f
            val r: Int
            val g: Int
            val b: Int
            if (t < 0.5f) {
                val u = t * 2f
                r = (lor + (mr - lor) * u).toInt()
                g = (log + (mg - log) * u).toInt()
                b = (lob + (mb - lob) * u).toInt()
            } else {
                val u = (t - 0.5f) * 2f
                r = (mr + (hir - mr) * u).toInt()
                g = (mg + (hig - mg) * u).toInt()
                b = (mb + (hib - mb) * u).toInt()
            }
            pixels[i] = Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    /**
     * Light-theme glass backdrop treatment: soft accent-warm / cool glows and a top sheen baked into the cached
     * backdrop bitmap (off the UI thread). Even a plain gradient wallpaper then gets colour depth behind the frosted
     * cards, so the blur and the translucency are actually visible.
     */
    private fun applyGlassLightDepth(bmp: Bitmap, accent: Int) {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val maxDim = max(wf, hf)
        run {
            val col = withAlpha(blendColors(accent, Color.rgb(255, 202, 220), 0.55), 96)
            p.shader = RadialGradient(wf * 0.84f, hf * 0.12f, max(1f, maxDim * 0.60f), col, withAlpha(col, 0), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, wf, hf, p)
        }
        run {
            val col = withAlpha(blendColors(accent, Color.rgb(138, 188, 255), 0.60), 88)
            p.shader = RadialGradient(wf * 0.10f, hf * 0.84f, max(1f, maxDim * 0.56f), col, withAlpha(col, 0), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, wf, hf, p)
        }
        run {
            p.shader = LinearGradient(0f, 0f, 0f, hf * 0.48f, withAlpha(Color.WHITE, 58), withAlpha(Color.WHITE, 0), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, wf, hf * 0.48f, p)
        }
    }

    private fun centerCropBitmap(src: Bitmap, dstW: Int, dstH: Int): Bitmap {
        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val scale = max(dstW.toFloat() / src.width, dstH.toFloat() / src.height)
        val sw = src.width * scale
        val sh = src.height * scale
        val left = (dstW - sw) * 0.5f
        val top = (dstH - sh) * 0.5f
        c.drawBitmap(src, null, RectF(left, top, left + sw, top + sh), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /**
     * Paints the unified blurred Liquid Glass backdrop (Screenshots 1, 3, 4, 5)
     * across DialogsActivity, Settings, Profiles, and MawGram preferences with ZERO allocations.
     */
    @JvmStatic
    fun paintUnifiedWindowBackground(canvas: Canvas, view: View): Boolean {
        val mode = currentStyleMode()
        if (mode == STYLE_TELEGRAM) return false
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return false
        tmpRect.set(0, 0, w, h)
        // Studio is opaque. Skip the hidden wallpaper, blur pass and veil beneath it.
        if (MawStudio.active() && shouldUseAtmosphericWallpaper()) {
            paintWallpaperSlice(canvas, view, tmpRect, blurred = false)
            if (figuresAnimated()) MawStudio.invalidateOnFrame(view)
            return true
        }
        if (enabled() && unifiedBackground()) {
            paintWallpaperSlice(canvas, view, tmpRect, blurred = true)
            val dark = isDarkTheme()
            if (dark) {
                val alpha = ((panelOpacity() / 100f) * 0.48f + 0.12f).coerceIn(0.16f, 0.46f)
                fillPaint.color = withAlphaF(Color.rgb(16, 15, 22), alpha)
            } else {
                // Light glass: keep the blurred wallpaper vivid instead of washing it to a flat pale surface, and
                // tint the veil with the accent so glass panels read as glass rather than stock Telegram
                val alpha = ((panelOpacity() / 100f) * 0.24f + 0.02f).coerceIn(0.04f, 0.18f)
                fillPaint.color = withAlphaF(blendColors(Color.rgb(252, 250, 255), accentColor(), 0.07), alpha)
            }
            canvas.drawRect(tmpRect, fillPaint)
            // The unified glass backdrop carries the same MD3 expressive figures as the MD3E wallpaper: they sit
            // above the veil (so the blur does not swallow them) and are anchored to the window, not to this view,
            // so a screen whose backdrop starts below the action bar shows the same figures as the chat behind it.
            val root = view.rootView
            val rootW = root?.width ?: 0
            val rootH = root?.height ?: 0
            val winW = if (rootW > 0) rootW else w
            val winH = stableBackdropHeight(winW, if (rootH > 0) rootH else h)
            view.getLocationInWindow(tmpLoc)
            canvas.save()
            canvas.clipRect(tmpRect)
            canvas.translate(-tmpLoc[0].toFloat(), -tmpLoc[1].toFloat())
            paintMd3eAnimatedShapes(
                canvas, winW.toFloat(), winH.toFloat(), accentColor(), dark,
                if (dark) GLASS_FIGURE_ALPHA_SCALE_DARK else GLASS_FIGURE_ALPHA_SCALE_LIGHT,
                if (dark) GLASS_FIGURE_TINT_DARK else GLASS_FIGURE_TINT_LIGHT
            )
            canvas.restore()
            // Unlike the chat wallpaper layer (SizeNotifierFrameLayout.BackgroundView, a view of its own that can be
            // invalidated cheaply), the unified backdrop is painted by the whole screen, so it ticks a little
            // slower - 25fps is plenty for figures turning at 4-7 degrees a second and keeps the list screens calm.
            scheduleBackdrop(view, UNIFIED_FIGURE_TICK_MS)
            return true
        }
        if (mode == STYLE_MD3E) {
            val pal = MawPalette.compute(accentColor(), isDarkTheme())
            fillPaint.color = pal.surface
            canvas.drawRect(tmpRect, fillPaint)
            return true
        }
        if (enabled()) {
            // Glass without the unified wallpaper: a screen whose own background is transparent would otherwise show
            // the screen under it through itself (the previous fragment's text). Never leave the window transparent.
            val pal = MawPalette.compute(accentColor(), isDarkTheme())
            fillPaint.color = pal.surface
            canvas.drawRect(tmpRect, fillPaint)
            return true
        }
        return false
    }

    /**
     * Background for native screens that own their background but have nothing opaque to draw behind the list
     * (Chat Settings, Privacy, Notifications, ...). The list stops painting the window background when the unified
     * glass backdrop is on, so without this the screen stays transparent: the previous screen and stale pixels of
     * earlier scroll positions bleed through. Paints nothing when the unified backdrop is off.
     */
    @JvmStatic
    fun createUnifiedBackdropDrawable(host: View): Drawable = UnifiedBackdropDrawable(host)

    private class UnifiedBackdropDrawable(private val host: View) : Drawable() {
        override fun draw(canvas: Canvas) {
            if (!MawGlass.unifiedBackground()) return
            MawGlass.paintUnifiedWindowBackground(canvas, host)
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    @JvmStatic
    @JvmOverloads
    fun paintWallpaperSlice(
        canvas: Canvas,
        view: View?,
        rect: Rect,
        blurred: Boolean = true,
        photoSource: Bitmap? = null
    ) {
        if (rect.isEmpty) return
        val root = view?.rootView
        val winW = root?.width?.takeIf { it > 0 } ?: view?.width?.takeIf { it > 0 } ?: rect.width()
        val rawWinH = root?.height?.takeIf { it > 0 } ?: view?.height?.takeIf { it > 0 } ?: rect.height()
        // The keyboard shrinks the window; the backdrop keeps the geometry of the window without it
        val winH = stableBackdropHeight(winW, rawWinH)

        if (!blurred && photoSource == null && MawStudio.active() && shouldUseAtmosphericWallpaper()) {
            tmpLoc[0] = 0
            tmpLoc[1] = 0
            view?.getLocationInWindow(tmpLoc)
            canvas.save()
            canvas.clipRect(rect)
            canvas.translate(-tmpLoc[0].toFloat(), -tmpLoc[1].toFloat())
            MawStudio.paint(canvas, winW.toFloat(), winH.toFloat(), accentColor(), isDarkTheme(), view)
            canvas.restore()
            return
        }
        val img = getCachedWallpaperOrSchedule(winW, winH, blurred, photoSource, view)
        if (img != null && !img.isRecycled) {
            tmpLoc[0] = 0
            tmpLoc[1] = 0
            view?.getLocationInWindow(tmpLoc)
            val ox = (tmpLoc[0] + rect.left).coerceIn(0, max(0, winW - 1))
            val oy = (tmpLoc[1] + rect.top).coerceIn(0, max(0, winH - 1))
            // Map with the window size the bitmap was actually generated for: while a new one renders the previous
            // bitmap is still drawn, and mapping it with today's window would shift the wallpaper by the difference
            val refW = cachedReferenceWidth().takeIf { it > 0 } ?: winW
            val refH = cachedReferenceHeight().takeIf { it > 0 } ?: winH
            val sx = img.width.toFloat() / refW.toFloat()
            val sy = img.height.toFloat() / refH.toFloat()
            var sr = ((ox + rect.width()) * sx).roundToInt().coerceIn(1, img.width)
            var sb = ((oy + rect.height()) * sy).roundToInt().coerceIn(1, img.height)
            val sl = (ox * sx).toInt().coerceIn(0, img.width - 1)
            val st = (oy * sy).toInt().coerceIn(0, img.height - 1)
            if (sr <= sl) sr = min(img.width, sl + 1)
            if (sb <= st) sb = min(img.height, st + 1)
            tmpSrcRect.set(sl, st, sr, sb)
            canvas.drawBitmap(img, tmpSrcRect, rect, bmpPaint)

            if ((md3ExpressiveMode() || unifiedBackground()) && !blurred) {
                // the crisp atmospheric layer of the glass backdrop gets the same lifted, accent-tinted figures as
                // the unified window backdrop, otherwise the chat would show a fainter set than the screens around it
                val unifiedGlass = unifiedBackground() && !md3ExpressiveMode()
                val figDark = isDarkTheme()
                canvas.save()
                canvas.clipRect(rect)
                canvas.translate(rect.left - ox.toFloat(), rect.top - oy.toFloat())
                paintMd3eAnimatedShapes(
                    canvas, winW.toFloat(), winH.toFloat(), accentColor(), figDark,
                    if (unifiedGlass) (if (figDark) GLASS_FIGURE_ALPHA_SCALE_DARK else GLASS_FIGURE_ALPHA_SCALE_LIGHT) else 1f,
                    if (unifiedGlass) (if (figDark) GLASS_FIGURE_TINT_DARK else GLASS_FIGURE_TINT_LIGHT) else 0f
                )
                canvas.restore()
            }
            return
        }
        val pal = MawPalette.compute(accentColor(), isDarkTheme())
        fillPaint.color = pal.surface
        canvas.drawRect(rect, fillPaint)
    }

    // --- Zero-allocation PaintGlassPanel / PaintGlassPill / PaintGlassBubble ---

    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private fun setRim(opacity: Float = 1f) {
        rimPaint.color = withAlpha(RIM, (31 * opacity).toInt().coerceIn(0, 31))
        rimPaint.strokeWidth = AndroidUtilities.dpf2(1f)
    }

    // --- Raised "volume" shading: glossy top, shaded bottom and a specular top edge ---
    // Bubble previews can also be rendered on a worker. Never inherit the alpha of
    // a previous panel, or mutate a gradient while another thread is using it.
    private class VolumeShaders(val gloss: LinearGradient, val shade: LinearGradient,
                                val edge: LinearGradient, val under: LinearGradient)
    private class VolumeState {
        val matrix = android.graphics.Matrix()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val lip = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        var accent = 0
        val shaders = arrayOfNulls<VolumeShaders>(62) // 0..30 strength levels per theme
    }
    private val volumeState = object : ThreadLocal<VolumeState>() {
        override fun initialValue() = VolumeState()
    }

    /**
     * True when a fill is solid enough, and light (in the light theme) or dark (in the dark theme) enough, to carry
     * the raised glass shading: a faint translucent pill or a dark scrim stays flat, a glass panel or a bubble gets
     * the glossy top and shaded bottom that make it read as a physical, raised surface.
     */
    @JvmStatic
    fun volumeShadingApplies(fillColor: Int, dark: Boolean): Boolean {
        if (!enabled()) return false
        val a = Color.alpha(fillColor)
        if (a < 32) return false
        val lum = Color.red(fillColor) * 0.299f + Color.green(fillColor) * 0.587f + Color.blue(fillColor) * 0.114f
        // In the light theme a dark *translucent* fill is a scrim (photo viewer, floating date) and stays flat, while
        // an opaque accent button (Menu pill, send button) gets the same glossy treatment as the light glass
        return if (dark) lum < 170f else (lum > 150f || a > 200)
    }

    private fun volumeShaders(state: VolumeState, dark: Boolean, strength: Float): VolumeShaders {
        val f = strength.coerceIn(0f, 1.5f)
        val q = (f * 20f).roundToInt()
        val accent = accentColor()
        val key = (if (dark) 31 else 0) + q
        if (accent != state.accent) {
            state.shaders.fill(null)
            state.accent = accent
        }
        state.shaders[key]?.let { return it }
        val fs = q / 20f
        val glossA = ((if (dark) 0.18f else 0.55f) * fs * 255f).roundToInt().coerceIn(0, 255)
        val edgeA = ((if (dark) 0.55f else 1.00f) * fs * 255f).roundToInt().coerceIn(0, 255)
        val shadeA = ((if (dark) 0.42f else 0.20f) * fs * 255f).roundToInt().coerceIn(0, 255)
        val underA = ((if (dark) 0.50f else 0.26f) * fs * 255f).roundToInt().coerceIn(0, 255)
        // Unit gradients (0..1 along Y) positioned per draw through a local matrix: zero shader allocations on draw
        val gloss = LinearGradient(0f, 0f, 0f, 1f, withAlpha(Color.WHITE, glossA), withAlpha(Color.WHITE, 0), Shader.TileMode.CLAMP)
        val edge = LinearGradient(0f, 0f, 0f, 1f, withAlpha(Color.WHITE, edgeA), withAlpha(Color.WHITE, 0), Shader.TileMode.CLAMP)
        val shadeBase = if (dark) Color.BLACK else blendColors(Color.rgb(34, 26, 48), accent, 0.45)
        val shade = LinearGradient(0f, 0f, 0f, 1f, withAlpha(shadeBase, 0), withAlpha(shadeBase, shadeA), Shader.TileMode.CLAMP)
        val under = LinearGradient(0f, 0f, 0f, 1f, withAlpha(shadeBase, 0), withAlpha(shadeBase, underA), Shader.TileMode.CLAMP)
        return VolumeShaders(gloss, shade, edge, under).also { state.shaders[key] = it }
    }

    /**
     * A darker copy of a shape shifted down by [offsetY]: drawn under the fill it leaves a thin darker lip along the
     * bottom edge, which reads as the physical thickness of a raised bubble.
     */
    @JvmStatic
    fun paintBubbleLip(canvas: Canvas, shape: Path, offsetY: Float, fillColor: Int, dark: Boolean) {
        if (!enabled() || offsetY <= 0f) return
        val a = Color.alpha(fillColor)
        if (a < 24) return
        val base = if (dark) {
            blendColors(fillColor, Color.BLACK, 0.55)
        } else {
            blendColors(fillColor, blendColors(Color.rgb(46, 36, 60), accentColor(), 0.40), 0.30)
        }
        val lip = volumeState.get()!!.lip
        lip.color = withAlpha(base, (a * 0.85f).roundToInt().coerceIn(0, 255))
        canvas.save()
        canvas.translate(0f, offsetY)
        canvas.drawPath(shape, lip)
        canvas.restore()
    }

    /**
     * Paints the raised glass shading inside an already filled shape: a glossy highlight on the upper dome, a
     * shaded band where the surface turns away at the bottom, and a thin specular line just inside the top rim
     * that fades down the sides. Everything is clipped to [shape], so the caller keeps the outline it drew.
     */
    @JvmStatic
    @JvmOverloads
    fun paintVolumeShading(
        canvas: Canvas,
        shape: Path,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        dark: Boolean,
        strength: Float = 1f
    ) {
        val w = right - left
        val h = bottom - top
        if (w <= 2f || h <= 2f || strength <= 0.02f) return
        val state = volumeState.get()!!
        val shaders = volumeShaders(state, dark, strength)
        val volumeMatrix = state.matrix
        val gloss = shaders.gloss
        val shade = shaders.shade
        val edge = shaders.edge
        val under = shaders.under
        val glossH = h * 0.46f
        val shadeH = h * 0.50f
        val edgeH = h * 0.40f
        val underH = h * 0.34f
        val strokeW = AndroidUtilities.dpf2(1.1f).coerceAtMost(min(w, h) * 0.14f)
        canvas.save()
        canvas.clipPath(shape)
        // 1. Gloss: light catching the upper dome
        volumeMatrix.setScale(1f, glossH)
        volumeMatrix.postTranslate(left, top)
        gloss.setLocalMatrix(volumeMatrix)
        state.fill.shader = gloss
        canvas.drawRect(left, top, right, top + glossH, state.fill)
        // 2. Shade: the surface turning away from the light at the bottom
        volumeMatrix.setScale(1f, shadeH)
        volumeMatrix.postTranslate(left, bottom - shadeH)
        shade.setLocalMatrix(volumeMatrix)
        state.fill.shader = shade
        canvas.drawRect(left, bottom - shadeH, right, bottom, state.fill)
        state.fill.shader = null
        // 3. Specular top edge: a thin bright line just inside the top rim, fading down the sides
        volumeMatrix.setScale(1f, edgeH)
        volumeMatrix.postTranslate(left, top)
        edge.setLocalMatrix(volumeMatrix)
        state.rim.shader = edge
        state.rim.strokeWidth = strokeW
        canvas.drawPath(shape, state.rim)
        // 4. Inner bottom edge: a thin dark line just inside the bottom rim, fading up the sides
        volumeMatrix.setScale(1f, underH)
        volumeMatrix.postTranslate(left, bottom - underH)
        under.setLocalMatrix(volumeMatrix)
        state.rim.shader = under
        canvas.drawPath(shape, state.rim)
        state.rim.shader = null
        canvas.restore()
    }

    /** Same as [paintVolumeShading] for a rounded rectangle: builds the shape from [rect] and [radius]. */
    @JvmStatic
    @JvmOverloads
    fun paintVolumeShading(canvas: Canvas, rect: RectF, radius: Float, dark: Boolean, strength: Float = 1f) {
        if (rect.isEmpty || radius <= 0f) return
        val r = min(radius, min(rect.width(), rect.height()) * 0.5f)
        val shape = volumeState.get()!!.path
        shape.rewind()
        shape.addRoundRect(rect, r, r, Path.Direction.CW)
        paintVolumeShading(canvas, shape, rect.left, rect.top, rect.right, rect.bottom, dark, strength)
    }

    @JvmStatic
    @JvmOverloads
    fun paintGlassPanel(
        canvas: Canvas,
        view: View?,
        rect: RectF,
        radius: Float,
        tintOpacity: Float = -1f,
        tintOverride: Int = 0,
        withBorder: Boolean = true,
        darkOverride: Boolean? = null
    ) {
        if (rect.isEmpty) return
        val dark = darkOverride ?: isDarkTheme()

        if (baseMd3Mode()) {
            val base = if (dark) Color.rgb(20, 19, 25) else Color.rgb(246, 244, 250)
            val surface = blendColors(base, accentColor(), if (dark) 0.11 else 0.07)
            fillPaint.color = surface
            if (radius > 0f) {
                canvas.drawRoundRect(rect, radius, radius, fillPaint)
                if (withBorder) {
                    strokePaint.color = blendColors(surface, accentColor(), 0.28)
                    tmpInsetF.set(rect)
                    tmpInsetF.inset(0.5f, 0.5f)
                    canvas.drawRoundRect(tmpInsetF, radius, radius, strokePaint)
                }
            } else {
                canvas.drawRect(rect, fillPaint)
            }
            return
        }

        if (md3ExpressiveMode()) {
            val pal = MawPalette.compute(accentColor(), dark)
            val baseSurf = if (radius > 0f) pal.surfaceContainerHigh else pal.surfaceContainerLow
            fillPaint.color = if (tintOverride != 0) blendColors(baseSurf, tintOverride, 0.35) else baseSurf
            if (radius > 0f) {
                val minR = AndroidUtilities.dpf2(20f)
                val expressiveR = min(max(radius, minR), min(rect.width(), rect.height()) / 2f)
                canvas.drawRoundRect(rect, expressiveR, expressiveR, fillPaint)
            } else {
                canvas.drawRect(rect, fillPaint)
            }
            return
        }

        // Translucent panels share the same cached backdrop.
        val alpha = if (tintOpacity >= 0f) tintOpacity.coerceIn(0f, 1f) else (panelOpacity() / 100f)
        val tintBase = when {
            tintOverride != 0 -> tintOverride
            dark -> blendColors(Color.rgb(24, 24, 30), accentColor(), 0.08)
            else -> blendColors(Color.rgb(254, 253, 255), accentColor(), 0.04)
        }
        fillPaint.color = withAlphaF(tintBase, alpha)

        if (radius > 0f) {
            val clampedR = min(radius, min(rect.width(), rect.height()) * 0.5f)
            canvas.drawRoundRect(rect, clampedR, clampedR, fillPaint)
            if (withBorder && borderEnabled()) {
                setRim()
                val inset = rimPaint.strokeWidth / 2
                tmpInsetF.set(rect)
                tmpInsetF.inset(inset, inset)
                canvas.drawRoundRect(tmpInsetF, max(0f, clampedR - inset), max(0f, clampedR - inset), rimPaint)
            }
            if (enabled() && volumeShadingApplies(tintBase, dark)) {
                paintVolumeShading(canvas, rect, clampedR, dark, if (withBorder) 0.9f else 0.6f)
            }
        } else {
            canvas.drawRect(rect, fillPaint)
        }
    }

    @JvmStatic
    fun paintGlassSectionCard(canvas: Canvas, rect: RectF, radius: Float, alpha: Float) {
        paintGlassSectionCard(canvas, rect, radius, radius, alpha)
    }

    @JvmStatic
    fun paintGlassSectionCard(canvas: Canvas, rect: RectF, topRadius: Float, bottomRadius: Float, alpha: Float) {
        if (rect.isEmpty || alpha <= 0.01f) return
        val dark = isDarkTheme()
        val a = alpha.coerceIn(0f, 1f)
        // Light cards are real frosted glass: translucent enough for the blurred backdrop to show through, unlike
        // the opaque white slabs of stock Telegram. Dark keeps its denser fill for readable light text.
        val baseAlpha = if (dark) {
            ((panelOpacity() / 100f) + 0.30f).coerceIn(0.70f, 0.88f)
        } else {
            ((panelOpacity() / 100f) + 0.14f).coerceIn(0.42f, 0.62f)
        }
        val tintBase = if (dark) blendColors(Color.rgb(26, 26, 33), accentColor(), 0.07) else blendColors(Color.rgb(255, 254, 255), accentColor(), 0.05)
        fillPaint.color = withAlphaF(tintBase, baseAlpha * a)
        val maxR = min(rect.width(), rect.height()) * 0.5f
        val rTop = min(topRadius, maxR)
        val rBottom = min(bottomRadius, maxR)
        val uniform = abs(rTop - rBottom) < 0.01f
        if (uniform) {
            canvas.drawRoundRect(rect, rTop, rTop, fillPaint)
        } else {
            tmpPath.rewind()
            tmpRadii[0] = rTop; tmpRadii[1] = rTop; tmpRadii[2] = rTop; tmpRadii[3] = rTop
            tmpRadii[4] = rBottom; tmpRadii[5] = rBottom; tmpRadii[6] = rBottom; tmpRadii[7] = rBottom
            tmpPath.addRoundRect(rect, tmpRadii, Path.Direction.CW)
            canvas.drawPath(tmpPath, fillPaint)
        }
        if (borderEnabled() && (rTop > 0f || rBottom > 0f)) {
            setRim(a)
            val inset = rimPaint.strokeWidth / 2
            tmpInsetF.set(rect)
            tmpInsetF.inset(inset, inset)
            if (uniform) {
                canvas.drawRoundRect(tmpInsetF, max(0f, rTop - inset), max(0f, rTop - inset), rimPaint)
            } else {
                val iTop = max(0f, rTop - inset)
                val iBottom = max(0f, rBottom - inset)
                tmpPath.rewind()
                tmpRadii[0] = iTop; tmpRadii[1] = iTop; tmpRadii[2] = iTop; tmpRadii[3] = iTop
                tmpRadii[4] = iBottom; tmpRadii[5] = iBottom; tmpRadii[6] = iBottom; tmpRadii[7] = iBottom
                tmpPath.addRoundRect(tmpInsetF, tmpRadii, Path.Direction.CW)
                canvas.drawPath(tmpPath, rimPaint)
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun paintGlassPill(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        tintColor: Int = 0,
        opacity: Float = 1f,
        active: Boolean = false,
        withBorder: Boolean = true
    ) {
        if (rect.isEmpty || opacity <= 0f) return
        val dark = isDarkTheme()
        val accent = if (tintColor != 0) tintColor else accentColor()
        val md3Only = md3ExpressiveMode()
        val baseMd3 = baseMd3Mode()
        val op = opacity.coerceIn(0f, 1f)

        val fill: Int = when {
            baseMd3 -> {
                val base = if (dark) Color.rgb(32, 30, 38) else Color.rgb(235, 232, 242)
                withAlphaF(blendColors(base, accent, if (active) 0.36 else 0.14), op * (if (active) 0.95f else 0.70f))
            }
            md3Only -> {
                val pal = MawPalette.compute(accent, dark)
                withAlphaF(if (active) pal.primaryContainer else pal.surfaceContainerHighest, op * (if (active) 0.96f else 0.72f))
            }
            else -> {
                val base = if (active) blendColors(accent, Color.WHITE, if (dark) 0.12 else 0.25) else Color.WHITE
                withAlphaF(base, (if (active) 0.28f else 0.10f) * op)
            }
        }

        val pillR = if (md3Only) min(max(radius, AndroidUtilities.dpf2(18f)), min(rect.width(), rect.height()) / 2f) else radius
        fillPaint.color = fill
        canvas.drawRoundRect(rect, pillR, pillR, fillPaint)

        if (!md3Only && withBorder && borderEnabled()) {
            setRim(op)
            val inset = rimPaint.strokeWidth / 2
            tmpInsetF.set(rect)
            tmpInsetF.inset(inset, inset)
            canvas.drawRoundRect(tmpInsetF, pillR, pillR, rimPaint)
        }
        if (!md3Only && !baseMd3 && enabled() && volumeShadingApplies(fill, dark)) {
            paintVolumeShading(canvas, rect, pillR, dark, 0.85f * op)
        }
    }

    @JvmStatic
    fun paintGlassBubble(
        canvas: Canvas,
        rect: RectF,
        topLeftR: Float,
        topRightR: Float,
        bottomLeftR: Float,
        bottomRightR: Float,
        outbg: Boolean,
        selected: Boolean,
        baseColor: Int
    ) {
        if (rect.isEmpty) return
        val dark = isDarkTheme()
        val accent = accentColor()
        val md3Only = md3ExpressiveMode()
        val baseMd3 = baseMd3Mode()
        val alpha = if (md3Only || baseMd3) 1f else (bubbleOpacity() / 100f).coerceIn(0.2f, 0.95f)

        val fill: Int = when {
            baseMd3 -> {
                val c = when {
                    selected -> blendColors(baseColor, accent, 0.45)
                    outbg -> blendColors(if (dark) Color.rgb(38, 34, 46) else Color.rgb(234, 228, 242), accent, if (dark) 0.38 else 0.30)
                    else -> blendColors(if (dark) Color.rgb(28, 27, 34) else Color.rgb(248, 247, 252), accent, 0.08)
                }
                withAlpha(c, 255)
            }
            md3Only -> {
                val pal = MawPalette.compute(accent, dark)
                val c = when {
                    selected -> blendColors(pal.primaryContainer, pal.primary, 0.32)
                    outbg -> pal.primaryContainer
                    else -> pal.surfaceContainerHigh
                }
                withAlpha(c, 255)
            }
            selected -> withAlphaF(blendColors(baseColor, accent, 0.42), min(0.88f, alpha + 0.18f))
            outbg -> withAlphaF(blendColors(Color.WHITE, accent, if (dark) 0.25 else 0.35), (alpha * if (dark) 0.54f else 0.72f).coerceIn(0.22f, 0.72f))
            else -> withAlphaF(if (dark) Color.rgb(26, 24, 32) else Color.WHITE, max(0.34f, alpha - 0.04f))
        }

        MawAvatarShapes.roundedCornerPath(rect, topLeftR, topRightR, bottomRightR, bottomLeftR, tmpPath)
        fillPaint.color = fill
        canvas.drawPath(tmpPath, fillPaint)

        if (!md3Only && borderEnabled()) {
            setRim()
            val inset = rimPaint.strokeWidth / 2
            tmpInsetF.set(rect)
            tmpInsetF.inset(inset, inset)
            MawAvatarShapes.roundedCornerPath(
                tmpInsetF,
                max(0f, topLeftR - inset),
                max(0f, topRightR - inset),
                max(0f, bottomRightR - inset),
                max(0f, bottomLeftR - inset),
                tmpPath
            )
            canvas.drawPath(tmpPath, rimPaint)
        }
        if (!md3Only && !baseMd3 && enabled() && volumeShadingApplies(fill, dark)) {
            MawAvatarShapes.roundedCornerPath(rect, topLeftR, topRightR, bottomRightR, bottomLeftR, tmpPath)
            paintVolumeShading(canvas, tmpPath, rect.left, rect.top, rect.right, rect.bottom, dark, 0.95f)
        }
    }
}
