package com.exteragram.messenger.maw

import com.exteragram.messenger.maw.style.*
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
 * - Background async wallpaper generation & stackBlur on AsyncRenderEngine (NEVER blocks UI thread)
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
    @Volatile private var selection: StyleSelection? = null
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
    @Volatile private var fastExpressive = true
    @Volatile private var fastFrameless = true
    @Volatile private var fastCacheInit = false

    // --- Reusable UI-thread drawing primitives (0 allocations in onDraw) ---
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tmpRectF = RectF()

    internal const val BACKDROP_SIZE = 400

    private data class BackdropKey(
        val width: Int, val height: Int, val refWidth: Int, val refHeight: Int, val radius: Int,
        val blurStrength: Int, val nightMode: Boolean, val bgTint: Boolean,
        val accent: Int, val sourceId: Int, val sourceGeneration: Int, val studioStyle: Int, val engineId: Int
    ) {
        fun matches(engine: Int, studio: Int, color: Int, dark: Boolean, tint: Boolean, source: Int, pixels: Int) =
            engineId == engine && studioStyle == studio && accent == color && nightMode == dark &&
                bgTint == tint && sourceId == source && sourceGeneration == pixels
    }
    private class BackdropEntry(val key: BackdropKey, val crisp: Bitmap, val blurred: Bitmap, val phase: Float)
    private class BlurCache {
        @Volatile var entry: BackdropEntry? = null
        val frames = AsyncRenderEngine.Frames<BackdropEntry>()
        var requested: BackdropKey? = null
        @Volatile var generation = 0L
    }

    @Volatile private var lastPhotoCheckHash: Int = 0
    @Volatile private var lastPhotoCheckResult: Boolean = false

    private val cache = BlurCache()

    @JvmStatic fun wallpaperGeneration(): Long = cache.generation

    internal fun cachedStudioFrame(style: Int, accent: Int, dark: Boolean): Bitmap? {
        val entry = cache.entry ?: return null
        if (style <= 0 || entry.key.studioStyle != style || entry.key.accent != accent || entry.key.nightMode != dark) return null
        return entry.crisp.takeUnless { it.isRecycled }
    }

    /** Every view that asked for the backdrop: all of them are redrawn when a new bitmap lands. */
    private val owners = java.util.WeakHashMap<View, WeakReference<View>>()
    private var backdropRequesters = ArrayList<WeakReference<View>>()
    private var spareRequesters: ArrayList<WeakReference<View>>? = null

    // Figures over the unified glass backdrop are lifted and accent-tinted (see bgFigureColor)
    private const val GLASS_FIGURE_ALPHA_SCALE_LIGHT = 1.30f
    private const val GLASS_FIGURE_ALPHA_SCALE_DARK = 1.16f
    private const val GLASS_FIGURE_TINT_LIGHT = 0.30f
    private const val GLASS_FIGURE_TINT_DARK = 0.22f

    @JvmStatic
    fun styleVersion(): Int {
        if (!fastCacheInit) refreshFastCache()
        return styleSelection().revision
    }

    @JvmStatic
    @Synchronized
    fun refreshFastCache() {
        val options = MawConfig.snapshotValues()
        fun bool(key: String): Boolean = when (val value = options[key]) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value.equals("true", true) || value == "1"
            else -> false
        }
        fun int(key: String): Int = when (val value = options[key]) {
            is Number -> value.toInt()
            is Boolean -> if (value) 1 else 0
            is String -> value.toIntOrNull() ?: 0
            else -> 0
        }
        fun string(key: String) = options[key]?.toString().orEmpty()

        fastGlass = bool("maw_glass")
        fastMd3 = bool("md3")
        fastBaseMd3 = bool("maw_base_md3")
        fastUnifiedBg = bool("maw_glass_unified_bg")
        fastBlur = int("maw_glass_blur").coerceIn(0, 48)
        fastPanelOpacity = int("maw_glass_opacity").coerceIn(15, 85)
        fastBubbleOpacity = int("maw_glass_bubble_opacity").coerceIn(20, 95)
        fastBorder = bool("maw_glass_border")
        fastRadius = int("maw_glass_radius").coerceIn(8, 28)
        fastAvatarShape = int("maw_avatar_shape").coerceIn(0, 8)
        fastAvatarRotate = bool("maw_avatar_rotate")
        fastBgShape = int("maw_bg_shape").coerceIn(0, 9)
        fastBgAccentTint = bool("maw_bg_accent_tint")
        fastBgFiguresEnabled = bool("maw_bg_figures_enabled")
        fastBgGradientEnabled = bool("maw_bg_gradient_enabled")
        fastBgGradientAngle = int("maw_bg_gradient_angle").coerceIn(0, 360)
        fastBgGradientStart = parseBackgroundColor(string("maw_bg_gradient_start"), Color.rgb(108, 92, 231))
        fastBgGradientEnd = parseBackgroundColor(string("maw_bg_gradient_end"), Color.rgb(0, 188, 212))
        fastExpressive = bool("md3_expressive")
        fastFrameless = bool("maw_frameless")

        val hex = string("maw_accent_color").trim()
        fastAccent = if (hex.isNotEmpty()) {
            try {
                Color.parseColor(if (hex.startsWith("#")) hex else "#$hex")
            } catch (_: IllegalArgumentException) {
                MawPalette.DEFAULT_SEED
            }
        } else {
            MawPalette.DEFAULT_SEED
        }

        selection = StyleSelection(versionCounter.incrementAndGet(),
            StyleEngines.forMode(StyleEngines.mode(fastGlass, fastMd3, fastBaseMd3)),
            StyleSettings(fastAccent, fastPanelOpacity, fastBubbleOpacity, fastBorder,
                fastUnifiedBg, fastRadius, fastBlur),
            BackdropSettings(fastBgShape, fastBgAccentTint, fastBgFiguresEnabled, fastBgGradientEnabled,
                fastBgGradientStart, fastBgGradientEnd, fastBgGradientAngle, fastExpressive))
        fastCacheInit = true
        MawThemeOverlay.invalidateCache()
    }

    // --- Style modes (O(1), zero locks) ---

    @JvmStatic fun styleSelection(): StyleSelection {
        selection?.let { return it }
        refreshFastCache()
        return selection!!
    }
    @JvmStatic fun enabled(): Boolean = styleSelection().engine.glass
    @JvmStatic fun md3Enabled(): Boolean = styleSelection().engine.material
    @JvmStatic fun baseMd3Mode(): Boolean = styleSelection().engine.id == STYLE_BASE_MD3
    @JvmStatic fun md3ExpressiveMode(): Boolean = styleSelection().engine.expressive
    @JvmStatic fun isTelegramMode(): Boolean = styleSelection().engine.id == STYLE_TELEGRAM
    @JvmStatic fun currentStyleMode(): Int = styleSelection().engine.id

    @JvmStatic
    fun setStyleMode(mode: Int) {
        val idx = if (mode in STYLE_GLASS_MD3E..STYLE_TELEGRAM) mode else STYLE_GLASS_MD3E
        val md3On = idx != STYLE_TELEGRAM
        MawConfig.setValues(mapOf(
            "maw_glass" to (idx == STYLE_GLASS_MD3E),
            "maw_base_md3" to (idx == STYLE_BASE_MD3),
            "md3" to md3On, "md3_rounded_selection" to md3On,
            "md3_floating_field" to md3On, "md3_expressive" to md3On))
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
    @JvmStatic fun blurStrength(): Int = styleSelection().settings.blur
    @JvmStatic fun panelOpacity(): Int = styleSelection().settings.panelOpacity
    @JvmStatic fun bubbleOpacity(): Int = styleSelection().settings.bubbleOpacity
    @JvmStatic fun borderEnabled(): Boolean = styleSelection().let { it.engine.glass && it.settings.border }
    @JvmStatic fun unifiedBackground(): Boolean = styleSelection().let { it.engine.glass && it.settings.unified }
    @JvmStatic fun shouldUseAtmosphericWallpaper(): Boolean = md3ExpressiveMode() || unifiedBackground()
    @JvmStatic fun cornerRadius(): Int = styleSelection().settings.radius
    @JvmStatic fun cornerRadiusPx(): Float = AndroidUtilities.dpf2(cornerRadius().toFloat())
    @JvmStatic fun accentColor(): Int = styleSelection().settings.accent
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
    @JvmStatic fun scheduleBackdrop(view: View) {
        if (!figuresAnimated() || !view.isShown || view.windowVisibility != View.VISIBLE) return
        if (MawStudio.active()) MawStudio.invalidateOnFrame(view)
        else MawFrameClock.request(view)
    }

    @JvmStatic fun isDarkTheme(): Boolean = Theme.isCurrentThemeDark()

    /**
     * Keep floating surfaces in the same tonal family as the list behind them.
     */
    @JvmStatic
    @JvmOverloads
    fun accentSurfaceColor(dark: Boolean = isDarkTheme(), strength: Double = 1.0): Int {
        val style = styleSelection()
        return style.engine.surface(style.settings, dark, strength.coerceIn(0.0, 2.0))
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
        val style = styleSelection()
        if (style.engine.glass) GlassStyleEngine.actionCircle(canvas, x, y, diameter, alpha, style.settings, isDarkTheme())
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
        GlassVolume.trim()
        if (!background) GlassBackdrop.trimInactive()
        MawStudio.trimMemory(background)
        MawStudioBackdrop.trimMemory(background)
        if (background) trimMemory(true)
    }

    @JvmStatic @JvmOverloads
    fun trimMemory(background: Boolean = false) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread { trimMemory(background) }
            return
        }
        // A visible display list still owns its small GPU front. Release it on
        // background trim; foreground cache eviction replaces it on publication.
        GlassBackdrop.clear(background)
        com.exteragram.messenger.maw.style.GlassLens.trim()
        backdropRequesters.clear()
        owners.clear()
        cache.frames.clear()
        cache.requested = null
        cache.generation++
        cache.entry = null
    }

    /**
     * Generates the backdrop for the whole screen ahead of time, so the first frame of a screen that is being opened
     * (and the first frame after a style, accent or wallpaper change) already has the wallpaper instead of the flat
     * colour. Runs the generation on [AsyncRenderEngine]; safe to call from the UI thread only.
     */
    @JvmStatic
    fun prewarmBackdrop() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread { prewarmBackdrop() }
            return
        }
        if (enabled()) com.exteragram.messenger.maw.style.GlassLens.prepare()
        cache.entry?.blurred?.let { com.exteragram.messenger.maw.style.GlassLens.updateSource(it) }
        if (!shouldUseAtmosphericWallpaper()) return
        val w = AndroidUtilities.displaySize.x
        val h = AndroidUtilities.displaySize.y
        if (w <= 0 || h <= 0) return
        try {
            getCachedWallpaperOrSchedule(w, h, blurred = true, photoSource = null, invalidateView = null)
        } catch (_: Throwable) {
        }
    }

    /** Reference width of the bitmap currently in the slot (the window size it was generated for). */
    @JvmStatic
    fun cachedReferenceWidth(): Int = (cache.entry?.key?.refWidth ?: 0)

    /** Reference height of the bitmap currently in the slot (the window size it was generated for). */
    @JvmStatic
    fun cachedReferenceHeight(): Int = (cache.entry?.key?.refHeight ?: 0)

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
            val d = Theme.getCachedWallpaperNonBlocking()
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
        val h = 31 * System.identityHashCode(bmp) + bmp.generationId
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

    @JvmStatic fun generateAtmosphericBase(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap =
        GlassBackdrop.generateAtmosphericBase(width, height, accent, dark)

    @JvmStatic fun generateMd3eWallpaper(width: Int, height: Int, accent: Int, dark: Boolean): Bitmap =
        Md3eStyleEngine.generateMd3eWallpaper(width, height, accent, dark)

    private val artwork = ExpressiveArtwork()

    @JvmStatic @JvmOverloads
    fun paintMd3eAnimatedShapes(canvas: Canvas, width: Float, height: Float, accent: Int = accentColor(),
                                dark: Boolean = isDarkTheme(), alphaScale: Float = 1f, tintMix: Float = 0f) =
        artwork.paint(canvas, width, height, accent, dark, alphaScale, tintMix, styleSelection().backdrop)

    @JvmStatic @JvmOverloads
    fun paintMd3eDecorations(canvas: Canvas, rect: RectF, subtle: Boolean = true) {
        val style = styleSelection()
        artwork.decorations(canvas, rect, subtle, style.settings.accent, isDarkTheme(), style.backdrop)
    }

    // --- Non-blocking Async Cached Wallpaper & Blur ---

    private fun registerBackdropRequester(view: View?) {
        if (view == null) return
        for (i in backdropRequesters.lastIndex downTo 0) {
            val existing = backdropRequesters[i].get()
            if (existing === view) return
            if (existing == null) backdropRequesters.removeAt(i)
        }
        backdropRequesters.add(owners.getOrPut(view) { WeakReference(view) })
    }

    private fun invalidateBackdropRequesters() {
        // Both operations run on UI, but notifying an owner can synchronously
        // request or cancel another sample. Hand off the whole completed batch.
        if (backdropRequesters.isEmpty()) return
        val batch = backdropRequesters
        backdropRequesters = spareRequesters ?: ArrayList()
        spareRequesters = null
        try {
            for (i in batch.indices) {
                val v = batch[i].get() ?: continue
                if (!v.isAttachedToWindow) continue
                if (v is org.telegram.ui.Components.SizeNotifierFrameLayout && MawStudio.active()) {
                    v.onUpdateBackgroundDrawable(v.backgroundImage)
                }
                // Retained child display lists reference the shared node without
                // running onDraw again. Its producer must publish the new front.
                if (enabled()) GlassBackdrop.update(v)
                v.invalidate()
            }
        } finally {
            batch.clear()
            spareRequesters = batch
        }
    }

    @JvmStatic fun studioBackground(): Boolean = shouldUseAtmosphericWallpaper() && MawStudio.active()

    @JvmStatic fun studioGlass(view: View): Bitmap? {
        // A service colour refresh consumes the front and must not start a render loop.
        return MawBackdropAnchor.of(view).let { getCachedWallpaperOrSchedule(it.width, it.height, true, null, view, false) }
    }

    @JvmStatic @JvmOverloads
    fun getCachedWallpaperOrSchedule(
        width: Int,
        height: Int,
        blurred: Boolean,
        photoSource: Bitmap? = null,
        invalidateView: View? = null,
        advanceStudio: Boolean = true
    ): Bitmap? {
        if (width <= 0 || height <= 0) return null
        // The small blur source stays independent of the animated shader's adaptive buffer.
        val scale = min(1f, BACKDROP_SIZE / max(width, height).toFloat())
        val bw = max(48, (width * scale).roundToInt())
        val bh = max(48, (height * scale).roundToInt())

        val selection = styleSelection()
        val blur = selection.settings.blur
        // Proportional window resizes can leave both texture dimensions identical.
        val radius = if (blur == 0) 0 else max(1, (blur * scale).roundToInt())
        val studio = if (photoSource == null && shouldUseAtmosphericWallpaper()) MawStudio.style() else 0
        val night = if (studio > 0) MawStudio.dark(isDarkTheme()) else isDarkTheme()
        val md3e = selection.engine.expressive
        val accent = if (studio > 0) MawStudio.accent(selection.settings.accent) else selection.settings.accent
        val bgTint = selection.backdrop.accentTint
        val effectiveSource = photoSource ?: if (studio == 0 && !md3e) currentTelegramPhotoWallpaper(invalidateView) else null
        val sourceId = System.identityHashCode(effectiveSource)
        val sourceGeneration = effectiveSource?.generationId ?: 0
        val phase = if (studio > 0) MawStudio.phase() else 0f
        val entry = cache.entry
        val previous = entry?.key
        val usable = if (previous != null && previous.matches(selection.engine.id, studio, accent, night,
                bgTint, sourceId, sourceGeneration)) {
            (if (blurred) entry.blurred else entry.crisp).takeUnless { it.isRecycled }
        } else null
        val pending = cache.requested
        val sameRequest = pending != null && pending.width == bw && pending.height == bh &&
            pending.radius == radius && pending.blurStrength == blur && pending.matches(selection.engine.id, studio, accent, night,
                bgTint, sourceId, sourceGeneration)
        if (usable != null && previous?.width == bw && previous.height == bh &&
            previous.radius == radius && previous.blurStrength == blur) {
            // Returning to the old orientation cancels an obsolete resize. A newer
            // sample at this same geometry must survive other readers.
            if (pending != null && !sameRequest) {
                cache.frames.clear()
                cache.requested = null
                invalidateBackdropRequesters()
            }
            if (!advanceStudio || !blurred || studio == 0 || !selection.engine.glass || entry.phase == phase) return usable
        }

        registerBackdropRequester(invalidateView)
        // Keep phase out of the in-flight key. A slow producer still publishes
        // a valid sample if several vsyncs pass before its work completes.
        if (sameRequest) return usable
        val key = BackdropKey(bw, bh, width, height, radius, blur, night, bgTint, accent, sourceId,
            sourceGeneration, studio, selection.engine.id)
        val input = effectiveSource?.let { OffscreenBlurWorker.snapshot(it, 800, 800) }
        cache.requested = key
        cache.frames.submit(render = {
            val software = OffscreenBlurWorker.softwareInput(input)
            val base = when {
                studio > 0 -> MawStudioGl.snapshot(bw, bh, studio, accent, night, phase)
                    ?: generateAtmosphericBase(bw, bh, accent, night)
                md3e -> selection.engine.backdrop(bw, bh, accent, night)
                software != null -> {
                    val cropped = centerCropBitmap(software, bw, bh)
                    if (bgTint) tintWallpaperToAccent(cropped, accent, night) else cropped
                }
                else -> selection.engine.backdrop(bw, bh, accent, night)
            }
            if (studio == 0 && selection.engine.glass && !night) applyGlassLightDepth(base, accent)
            BackdropEntry(key, base, OffscreenBlurWorker.blurBackdrop(base, radius), phase)
        }, present = { result ->
            // A later request may already be queued behind this result, even with equal parameters.
            if (cache.requested === key) {
                cache.requested = null
                val current = styleSelection()
                val sameSource = effectiveSource == null ||
                    (!effectiveSource.isRecycled && effectiveSource.generationId == sourceGeneration)
                if (result != null && sameSource && current.engine.id == key.engineId &&
                    current.settings == selection.settings && current.backdrop == selection.backdrop) {
                    cache.entry = result
                    cache.generation++
                    if (current.engine.glass) com.exteragram.messenger.maw.style.GlassLens.updateSource(result.blurred)
                }
                if (result != null) invalidateBackdropRequesters()
            }
        })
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
            pixels[i] = Color.argb(Color.alpha(p), r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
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
        val style = styleSelection()
        return style.engine.window(canvas, view, style, isDarkTheme())
    }

    /** Full-screen navigation owns an opaque floor independently of translucent page content. */
    @JvmStatic
    fun paintNavigationBackground(canvas: Canvas, host: View) {
        canvas.drawColor(Theme.getColor(Theme.key_windowBackgroundWhite) or 0xff000000.toInt())
        paintUnifiedWindowBackground(canvas, host)
    }

    @JvmStatic
    fun createNavigationBackdropDrawable(host: View): Drawable = object : Drawable() {
        override fun draw(canvas: Canvas) = paintNavigationBackground(canvas, host)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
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
        val anchor = view?.let { MawBackdropAnchor.of(it) }
        val winW = anchor?.width ?: rect.width()
        val winH = anchor?.height ?: rect.height()
        if (!blurred && photoSource == null && canvas.isHardwareAccelerated && view != null &&
            unifiedBackground() && blurStrength() > 0) {
            GlassBackdrop.update(view, anchor)
        }

        if (!blurred && photoSource == null && MawStudio.active() && shouldUseAtmosphericWallpaper()) {
            canvas.save()
            canvas.clipRect(rect)
            anchor?.let { canvas.concat(it.fromWindow) }
            MawStudio.paint(canvas, winW.toFloat(), winH.toFloat(), accentColor(), isDarkTheme(), view)
            canvas.restore()
            return
        }
        val img = getCachedWallpaperOrSchedule(winW, winH, blurred, photoSource, view)
        if (img != null && !img.isRecycled) {
            if (anchor != null) MawBackdropAnchor.draw(canvas, img, rect, anchor, bmpPaint)
            else {
                tmpRectF.set(rect)
                canvas.drawBitmap(img, null, tmpRectF, bmpPaint)
            }

            if ((md3ExpressiveMode() || unifiedBackground()) && !blurred) {
                // the crisp atmospheric layer of the glass backdrop gets the same lifted, accent-tinted figures as
                // the unified window backdrop, otherwise the chat would show a fainter set than the screens around it
                val unifiedGlass = unifiedBackground() && !md3ExpressiveMode()
                val figDark = isDarkTheme()
                canvas.save()
                canvas.clipRect(rect)
                anchor?.let { canvas.concat(it.fromWindow) }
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

    /** Advance the texture even when HWUI reuses child display lists. */
    @JvmStatic fun updateGlassBackdrop(view: View) {
        if (unifiedBackground() && blurStrength() > 0) GlassBackdrop.update(view)
    }

    @JvmStatic fun glassBackdropFilter(dark: Boolean): ColorFilter? = GlassBackdrop.filter(dark)

    internal fun onLensPrepared() {
        // Compilation can finish after a background trim. Consume an existing front
        // without restarting the producer or retaining any screen from the worker.
        cache.entry?.blurred?.let { com.exteragram.messenger.maw.style.GlassLens.updateSource(it) }
        for (owner in owners.keys) if (owner.isAttachedToWindow) owner.invalidate()
    }

    /** Same shared source and window transform as panels; only message edges bend the sample. */
    @JvmStatic fun paintBubbleBackdrop(canvas: Canvas, view: View, path: Path, body: RectF,
                                      tl: Float, tr: Float, br: Float, bl: Float, alpha: Float,
                                      dark: Boolean): Boolean {
        if (!enabled() || !unifiedBackground() || blurStrength() <= 0 || alpha <= 0f) return false
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated) return paintGlassBackdrop(canvas, view, path, alpha, dark)
        // A warm texture may predate compilation. Static cells must also be
        // invalidated when optics become available, without starting a frame loop.
        if (!com.exteragram.messenger.maw.style.GlassLens.ready()) registerBackdropRequester(view)
        // The live blur node is already shared by panels and the window producer.
        // Keep that identity in retained cells instead of freezing a bitmap phase.
        if (GlassBackdrop.drawLens(canvas, view, path, body, tl, tr, br, bl, alpha)) return true
        val anchor = MawBackdropAnchor.of(view)
        val live = MawStudio.moving() && MawFrameClock.canRender(view)
        val sample = getCachedWallpaperOrSchedule(anchor.width, anchor.height, true, null, view, live)
        if (live) MawStudio.invalidateOnFrame(view)
        if (sample != null && com.exteragram.messenger.maw.style.GlassLens.draw(canvas, sample,
                MawBackdropAnchor.bitmapToLocal(sample, anchor), body, path, tl, tr, br, bl, alpha)) return true
        return paintGlassBackdrop(canvas, view, path, alpha, dark)
    }

    @JvmStatic @JvmOverloads
    fun paintGlassBackdrop(canvas: Canvas, view: View, rect: RectF, radius: Float, alpha: Float = 1f,
                           darkOverride: Boolean = isDarkTheme()): Boolean =
        !rect.isEmpty && GlassBackdrop.draw(canvas, view, rect, radius, null, alpha, darkOverride)

    @JvmStatic @JvmOverloads
    fun paintGlassBackdrop(canvas: Canvas, view: View, path: Path, alpha: Float = 1f,
                           darkOverride: Boolean = isDarkTheme()): Boolean =
        !path.isEmpty && GlassBackdrop.draw(canvas, view, null, 0f, path, alpha, darkOverride)

    // The raw slider values remain available for preference storage and preset round trips.
    @JvmStatic fun glassPanelAlpha(): Float {
        val style = styleSelection()
        return if (style.engine.glass) GlassStyleEngine.panelAlpha(style.settings) else 1f
    }

    @JvmStatic @JvmOverloads
    fun glassPanelColor(dark: Boolean = isDarkTheme()): Int {
        val style = styleSelection()
        return style.engine.card(style.settings, dark)
    }

    @JvmStatic fun glassBubbleColor(dark: Boolean, outgoing: Boolean, selected: Boolean): Int {
        val style = styleSelection()
        if (style.engine.glass) return GlassStyleEngine.bubbleColor(style.settings, dark, outgoing, selected)
        return Theme.getColor(when {
            outgoing && selected -> Theme.key_chat_outBubbleSelected
            outgoing -> Theme.key_chat_outBubble
            selected -> Theme.key_chat_inBubbleSelected
            else -> Theme.key_chat_inBubble
        })
    }

    @JvmStatic @JvmOverloads
    fun paintGlassRim(canvas: Canvas, path: Path, rect: RectF, alpha: Float = 1f, dark: Boolean = isDarkTheme()) {
        if (borderEnabled()) GlassVolume.rim(canvas, path, rect.left, rect.top, rect.right, rect.bottom, dark, alpha)
    }

    @JvmStatic @JvmOverloads
    fun paintGlassRim(canvas: Canvas, rect: RectF, radius: Float, alpha: Float = 1f, dark: Boolean = isDarkTheme()) {
        if (borderEnabled()) GlassVolume.rim(canvas, rect, radius, dark, alpha)
    }

    // Existing callers that own their fill now use the same specular edge as the material.
    @JvmStatic fun volumeShadingApplies(fillColor: Int, dark: Boolean): Boolean =
        borderEnabled() && GlassVolume.volumeShadingApplies(fillColor, dark)

    @JvmStatic @JvmOverloads
    fun paintVolumeShading(canvas: Canvas, shape: Path, left: Float, top: Float, right: Float,
                           bottom: Float, dark: Boolean, strength: Float = 1f) {
        if (borderEnabled()) GlassVolume.rim(canvas, shape, left, top, right, bottom, dark, strength)
    }

    @JvmStatic @JvmOverloads
    fun paintVolumeShading(canvas: Canvas, rect: RectF, radius: Float, dark: Boolean, strength: Float = 1f) {
        paintGlassRim(canvas, rect, radius, strength, dark)
    }

    /** Supply a local view to sample its wallpaper. Pass null when the caller already supplies blurred content. */
    @JvmStatic @JvmOverloads
    fun paintGlassPanel(canvas: Canvas, view: View?, rect: RectF, radius: Float, tintOpacity: Float = -1f,
                        tintOverride: Int = 0, withBorder: Boolean = true, darkOverride: Boolean? = null) {
        if (rect.isEmpty) return
        val style = styleSelection()
        val dark = darkOverride ?: isDarkTheme()
        if (style.engine.glass && view != null) paintGlassBackdrop(canvas, view, rect, radius, darkOverride = dark)
        style.engine.panel(canvas, rect, radius, style.settings, dark, tintOpacity, tintOverride, withBorder)
    }

    @JvmStatic fun paintGlassSectionCard(canvas: Canvas, rect: RectF, radius: Float, alpha: Float) =
        paintGlassSectionCard(canvas, rect, radius, radius, alpha)

    @JvmStatic fun paintGlassSectionCard(canvas: Canvas, rect: RectF, topRadius: Float, bottomRadius: Float, alpha: Float) =
        paintGlassSectionCard(canvas, null, rect, topRadius, bottomRadius, alpha)

    @JvmStatic @JvmOverloads
    fun paintGlassSectionCard(canvas: Canvas, view: View?, rect: RectF, topRadius: Float, bottomRadius: Float,
                              alpha: Float, tintOverride: Int = 0) {
        val style = styleSelection()
        if (style.engine.glass) GlassStyleEngine.section(canvas, view, rect, topRadius, bottomRadius, alpha,
            style.settings, isDarkTheme(), tintOverride)
        else style.engine.panel(canvas, rect, min(topRadius, bottomRadius), style.settings, isDarkTheme(), alpha, tintOverride, false)
    }

    @JvmStatic @JvmOverloads
    fun paintGlassPill(canvas: Canvas, rect: RectF, radius: Float, tintColor: Int = 0, opacity: Float = 1f,
                       active: Boolean = false, withBorder: Boolean = true) {
        if (rect.isEmpty || opacity <= 0f) return
        val style = styleSelection()
        style.engine.pill(canvas, rect, radius, style.settings, isDarkTheme(), tintColor, opacity, active, withBorder)
    }

    @JvmStatic fun paintGlassBubble(canvas: Canvas, rect: RectF, topLeftR: Float, topRightR: Float,
                                    bottomLeftR: Float, bottomRightR: Float, outbg: Boolean, selected: Boolean, baseColor: Int) {
        if (rect.isEmpty) return
        val style = styleSelection()
        style.engine.bubble(canvas, rect, topLeftR, topRightR, bottomLeftR, bottomRightR,
                            style.settings, isDarkTheme(), outbg, selected, baseColor)
    }
}
