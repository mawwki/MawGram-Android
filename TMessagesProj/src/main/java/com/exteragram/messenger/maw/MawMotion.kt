package com.exteragram.messenger.maw

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.Window
import android.view.WindowManager
import org.telegram.messenger.ApplicationLoader
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_motion.h
 * + anim::ExdSpring / anim::ExdEmphasized from Telegram/lib_ui/ui/effects/animation_value.cpp.
 *
 * CRITICAL RULE: Springs produce overshoot (~[-0.06, 1.06]).
 * Keep spring curves for spatial transforms (x, y, scale, morph),
 * ALWAYS clamp progress via clamp01() for colors and alpha!
 */
object MawMotion {

    @JvmStatic
    fun cubicBezier(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double =
        MawTransition.cubicBezier(x1, y1, x2, y2, x)

    @JvmStatic
    fun dampedSpring(dt: Double, zeta: Double, omega: Double): Double {
        if (dt <= 0.0) return 0.0
        if (dt >= 1.0) return 1.0
        val damped = omega * sqrt(max(1e-6, 1.0 - zeta * zeta))
        val decay = exp(-zeta * omega * dt)
        val value = 1.0 - decay * (cos(damped * dt) + (zeta * omega / damped) * sin(damped * dt))
        val tail = exp(-zeta * omega)
        return value + (1.0 - value) * tail * dt
    }

    @Volatile
    private var cachedReducedMotion: Boolean = false

    @Volatile
    private var lastReducedCheckMs: Long = 0L

    @JvmStatic
    fun systemReducedMotion(): Boolean {
        // Android keeps this in memory. Avoid a Settings provider call on transition start.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return !ValueAnimator.areAnimatorsEnabled()
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastReducedCheckMs < 5000L && lastReducedCheckMs != 0L) {
            return cachedReducedMotion
        }
        lastReducedCheckMs = now
        val ctx = ApplicationLoader.applicationContext ?: return false
        cachedReducedMotion = try {
            val scale = Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale <= 0.01f
        } catch (_: Throwable) {
            false
        }
        return cachedReducedMotion
    }

    /** 0 = Off/Reduced, 1 = Smooth (Standard), 2 = Expressive (Rich springs). */
    @JvmStatic
    fun intensity(): Int {
        if (!MawConfig.boolValue("maw_anim_enabled")) {
            return 0
        }
        val raw = MawConfig.intValue("maw_anim_intensity").coerceIn(0, 2)
        if (systemReducedMotion() && raw > 1) {
            return 1
        }
        return raw
    }

    @JvmStatic
    fun enabled(): Boolean = intensity() > 0

    @JvmStatic
    fun hoverEnabled(): Boolean = enabled() && MawConfig.boolValue("maw_anim_hover")

    @JvmStatic
    fun messagesEnabled(): Boolean = enabled() && MawConfig.boolValue("maw_anim_messages")

    @JvmStatic
    fun splashEnabled(): Boolean = enabled() && MawConfig.boolValue("maw_anim_splash")

    @JvmStatic
    fun motionBlurEnabled(): Boolean = enabled() && MawConfig.boolValue("maw_motion_blur")

    @JvmStatic
    fun speedPercent(): Int = MawConfig.intValue("maw_anim_speed").coerceIn(50, 180)

    @JvmStatic
    fun targetFps(): Int = MawFrameClock.refreshRate()

    @JvmStatic
    fun isExpressive(): Boolean = intensity() >= 2 || (intensity() >= 1 && MawConfig.boolValue("md3_expressive"))

    @JvmStatic
    fun duration(baseMs: Long): Long {
        val level = intensity()
        if (level <= 0) return 1L
        val speedScale = 100.0 / max(50, speedPercent())
        val levelScale = if (level == 1) 1.0 else 1.12
        return max(1L, (baseMs * levelScale * speedScale).roundToLong())
    }

    @JvmStatic
    fun usesMaterialTransitions() = MawGlass.enabled() || MawGlass.md3ExpressiveMode()

    @JvmStatic
    fun transitionDuration(opening: Boolean): Long =
        MawTransition.duration(opening, intensity(), speedPercent(), systemReducedMotion())

    private val enter = TimeInterpolator { MawTransition.progress(true, it) }
    private val exit = TimeInterpolator { MawTransition.progress(false, it) }

    @JvmStatic
    fun transitionInterpolator(opening: Boolean): TimeInterpolator = if (opening) enter else exit

    /** The incoming page already sits above the outgoing one on push, pop and tab changes. */
    @JvmStatic
    fun applyPageTransition(under: View, over: View, forward: Boolean, progress: Float): Float {
        val visible = MawTransition.pageAlpha(progress, true)
        val scale = MawTransition.scale(visible)
        over.alpha = visible
        over.scaleX = scale
        over.scaleY = scale

        val underScale = MawTransition.backgroundScale(visible)
        val offset = MawTransition.parallax(under.width, visible)
        under.alpha = MawTransition.pageAlpha(visible, false)
        under.scaleX = underScale
        under.scaleY = underScale
        under.translationX = if (forward) -offset else offset
        return visible
    }

    /** A hardware layer cannot contain buffers composited separately by SurfaceFlinger. */
    @JvmStatic
    fun canCacheTransition(view: View): Boolean {
        if (view is SurfaceView || view is MawStudioBackdrop && view.usesStudioSurface()) return false
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                if (child.visibility == View.VISIBLE && !canCacheTransition(child)) return false
            }
        }
        return true
    }

    /** Android dispatches onAnimationEnd on cancellation too. Only release a layer we created. */
    @JvmStatic
    fun cacheDuring(animation: Animator, view: View?) {
        if (view == null || animation.duration == 0L) return
        animation.addListener(object : AnimatorListenerAdapter() {
            private var acquired = false

            override fun onAnimationStart(animation: Animator) {
                if (view.isHardwareAccelerated && view.layerType == View.LAYER_TYPE_NONE && canCacheTransition(view)) {
                    view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    acquired = true
                }
            }

            override fun onAnimationEnd(animation: Animator) {
                if (acquired && view.layerType == View.LAYER_TYPE_HARDWARE) {
                    view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                acquired = false
            }
        })
    }

    // --- Exact PC curves ---

    @JvmStatic
    fun emphasizedDecelerate(dt: Double): Double = cubicBezier(0.05, 0.7, 0.1, 1.0, dt)

    @JvmStatic
    fun emphasizedAccelerate(dt: Double): Double = cubicBezier(0.3, 0.0, 0.8, 0.15, dt)

    @JvmStatic
    fun standardDecelerate(dt: Double): Double = cubicBezier(0.0, 0.0, 0.0, 1.0, dt)

    @JvmStatic
    fun silkyOut(dt: Double): Double = cubicBezier(0.16, 1.0, 0.3, 1.0, dt)

    @JvmStatic
    fun exdEmphasized(dt: Double): Double = cubicBezier(0.2, 0.0, 0.0, 1.0, dt)

    @JvmStatic
    fun exdSpring(dt: Double): Double = dampedSpring(dt, 0.62, 10.2)

    @JvmStatic
    fun springSoft(dt: Double): Double = dampedSpring(dt, 0.80, 9.6)

    @JvmStatic
    fun springFast(dt: Double): Double = dampedSpring(dt, 0.78, 12.2)

    @JvmStatic
    fun springDefault(dt: Double): Double = dampedSpring(dt, 0.74, 10.4)

    @JvmStatic
    fun springBouncy(dt: Double): Double = dampedSpring(dt, 0.70, 10.5)

    // --- Android TimeInterpolator adapters ---

    @JvmStatic
    fun spatialFastInterpolator(): TimeInterpolator = TimeInterpolator { t ->
        (if (isExpressive()) springFast(t.toDouble()) else emphasizedDecelerate(t.toDouble())).toFloat()
    }

    @JvmStatic
    fun spatialDefaultInterpolator(): TimeInterpolator = TimeInterpolator { t ->
        (if (isExpressive()) springDefault(t.toDouble()) else emphasizedDecelerate(t.toDouble())).toFloat()
    }

    @JvmStatic
    fun spatialBouncyInterpolator(): TimeInterpolator = TimeInterpolator { t ->
        (if (isExpressive()) springBouncy(t.toDouble()) else emphasizedDecelerate(t.toDouble())).toFloat()
    }

    @JvmStatic
    fun exdSpringInterpolator(): TimeInterpolator = TimeInterpolator { t ->
        (if (isExpressive()) exdSpring(t.toDouble()) else exdEmphasized(t.toDouble())).toFloat()
    }

    @JvmStatic
    fun effectsInInterpolator(): TimeInterpolator = TimeInterpolator { t ->
        silkyOut(t.toDouble()).toFloat()
    }

    @JvmStatic
    fun effectsOutInterpolator(): TimeInterpolator = TimeInterpolator { t ->
        emphasizedAccelerate(t.toDouble()).toFloat()
    }

    @JvmStatic
    fun clamp01(v: Double): Double = v.coerceIn(0.0, 1.0)

    @JvmStatic
    fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)

    @JvmStatic
    fun lerpColor(a: Int, b: Int, t: Double): Int {
        val k = clamp01(t)
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * k).roundToInt().coerceIn(0, 255)
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * k).roundToInt().coerceIn(0, 255)
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).roundToInt().coerceIn(0, 255)
        val al = (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).roundToInt().coerceIn(0, 255)
        return Color.argb(al, r, g, bl)
    }

    @JvmStatic
    fun lerpColor(a: Int, b: Int, t: Float): Int = lerpColor(a, b, t.toDouble())

    /** Leave refresh selection and LTPO adaptation to the window compositor. */
    @JvmStatic
    fun applyPreferredRefreshRate(window: Window?) {
        if (window == null) return
        val attributes = window.attributes
        if (attributes.preferredDisplayModeId != 0 || attributes.preferredRefreshRate != 0f) {
            attributes.preferredDisplayModeId = 0
            attributes.preferredRefreshRate = 0f
            window.attributes = attributes
        }
    }
}
