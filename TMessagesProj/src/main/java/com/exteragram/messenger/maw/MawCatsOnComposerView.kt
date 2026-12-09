package com.exteragram.messenger.maw

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.FileLog
import java.lang.ref.WeakReference
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 port of Telegram/SourceFiles/extera/exd_cats_on_composer.h & exd_cats_on_composer.cpp.
 * Full-chat overlay whose running ground line dynamically locks to the top edge of ChatActivityEnterView:
 * - Unified sine wave used identically for both the drawn wave line and the cats' feet
 * - Exact PC parabolic jump arc 4 * airH * u * (1 - u), slope tilt atan(slope(x)), walk bounce, squash/stretch
 * - Full-screen throw physics with gravity, wall bounce, ceiling bounce, dust puffs, double-tap fish treats,
 *   long-press petting with hearts, and autonomous scenes (Duo / Leap / Parade)
 */
class MawCatsOnComposerView(context: Context) : View(context) {

    private data class Cat(
        var baseH: Float = 20f,
        var h: Float = 20f,
        var speedMul: Float = 1f,
        var speed: Float = 54f,
        var skinIndex: Int = 1,
        var x: Float = 0f,
        var phase: Float = 0f,
        var air: Float = -1f,
        var airDur: Float = 0.6f,
        var airH: Float = 18f,
        var rest: Float = 0f,
        var tx: Float = 0f,
        var sx: Float = 1f,
        var sy: Float = 1f,
        var lifted: Float = 0f,
        var sceneRot: Float = 0f,
        var dir: Int = 1,
        var spin: Boolean = false,
        var busy: Boolean = false,
        var still: Boolean = false,
        var held: Boolean = false,
        var flying: Boolean = false,
        var fy: Float = 0f,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var angle: Float = 0f,
        var turn: Float = 0f,
        var blush: Float = 0f,
        var laugh: Float = 0f,
        var full: Float = 0f,
        var say: String = "",
        var sayLeft: Float = 0f
    ) {
        fun isFree(): Boolean = held || flying
    }

    private data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var life: Float,
        val maxLife: Float,
        val size: Float,
        val color: Int,
        val heart: Boolean
    )

    private data class Treat(
        var x: Float,
        var y: Float,
        var vy: Float,
        var turn: Float,
        var targetIndex: Int
    )

    private enum class SceneKind { NONE, DUO, LEAP, PARADE }

    private class SceneState {
        var kind = SceneKind.NONE
        var phase = 0
        var t = 0f
        var total = 0f
        var peak = 0f
        var kiss = false
        var indices = mutableListOf<Int>()
    }

    private val cats = mutableListOf<Cat>()
    private val parts = mutableListOf<Particle>()
    private val treats = mutableListOf<Treat>()
    private val scene = SceneState()
    private val rng = Random()

    private val sprites = arrayOfNulls<Bitmap>(3)
    private var dialogId: Long = 0L
    private var composerRef: WeakReference<View>? = null
    private val locSelf = IntArray(2)
    private val locComposer = IntArray(2)
    private var groundBaseY: Float = -1f

    fun setDialogId(id: Long) {
        dialogId = id
        reloadConfig()
    }

    fun bindComposerView(composer: View?) {
        composerRef = if (composer != null) WeakReference(composer) else null
    }

    private val spritePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpf2(1.4f)
        strokeCap = Paint.Cap.ROUND
    }
    private val wavePath = Path()
    private val catDrawRect = RectF()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dpf2(10.5f)
    }
    private val heartPath = Path().apply {
        moveTo(0f, 0.9f)
        cubicTo(-1.5f, -0.2f, -0.7f, -1.3f, 0f, -0.45f)
        cubicTo(0.7f, -1.3f, 1.5f, -0.2f, 0f, 0.9f)
        close()
    }
    private val fishPath = Path().apply {
        moveTo(0.5f, 0f)
        cubicTo(0.3f, -0.32f, -0.2f, -0.3f, -0.28f, 0f)
        lineTo(-0.5f, -0.22f)
        lineTo(-0.5f, 0.22f)
        lineTo(-0.28f, 0f)
        cubicTo(-0.2f, 0.3f, 0.3f, 0.32f, 0.5f, 0f)
        close()
    }

    private var lastMs = 0L
    private var clock = 0f
    private var nextScene = 9f

    // Touch / interaction state
    private var grabbed = -1
    private var dragging = false
    private var stroking = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var velX = 0f
    private var velY = 0f
    private var downMs = 0L
    private var lastMoveMs = 0L
    private var lastTapMs = 0L
    private var lastTapped = -1
    private var nextHeart = 0f

    // Cached config values
    private var skinMode = 1
    private var count = 5
    private var sizeMul = 1.15f
    private var speedMul = 1f
    private var jumpHeightMul = 1.15f
    private var jumpChanceMul = 1f
    private var waveAmpMul = 1f
    private var opacity = 1f
    private var direction = 0
    private var scenesEnabled = true
    private var interactionsEnabled = true

    private val configListener = MawConfig.ChangeListener { key ->
        if (key.startsWith("cats_")) {
            post { reloadConfig() }
        }
    }

    init {
        reloadConfig()
    }

    private fun ensureSpritesLoadedAsync(context: Context) {
        synchronized(spriteLock) {
            if (sharedSpritesLoaded) {
                for (i in 0..2) sprites[i] = sharedSprites[i]
                return
            }
            if (sharedSpritesLoading) return
            sharedSpritesLoading = true
        }
        val appCtx = context.applicationContext
        val targetMaxPx = dpf2(96f).roundToInt().coerceAtLeast(80)
        org.telegram.messenger.Utilities.globalQueue.postRunnable {
            val names = arrayOf("cats/cat_fat.png", "cats/cat_round.png", "cats/cat_sit.png")
            for (i in names.indices) {
                try {
                    appCtx.assets.open(names[i]).use { stream ->
                        val rawBytes = stream.readBytes()
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                        var sample = 1
                        while (opts.outWidth / sample > targetMaxPx * 2 || opts.outHeight / sample > targetMaxPx * 2) {
                            sample *= 2
                        }
                        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                        sharedSprites[i] = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    }
                } catch (e: Throwable) {
                    FileLog.e("MawCatsOnComposer load sprite ${names[i]}", e)
                }
            }
            synchronized(spriteLock) {
                sharedSpritesLoaded = true
                sharedSpritesLoading = false
            }
            post {
                for (i in 0..2) sprites[i] = sharedSprites[i]
                if (visibility == VISIBLE) invalidate()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MawConfig.addListener(configListener)
        reloadConfig()
    }

    override fun onDetachedFromWindow() {
        MawConfig.removeListener(configListener)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && cats.isEmpty() && isEnabledConfig()) {
            rebuildCats()
        }
    }

    fun reloadConfig() {
        val scope = MawConfig.intValue("cats_scope").coerceIn(0, 2)
        val scopeOk = when {
            scope == 0 || dialogId == 0L -> true
            scope == 1 -> dialogId > 0L
            else -> dialogId < 0L
        }
        val enabled = isEnabledConfig() && scopeOk
        visibility = if (enabled) VISIBLE else GONE
        if (enabled) ensureSpritesLoadedAsync(context)
        skinMode = MawConfig.intValue("cats_skin").coerceIn(0, 3)
        count = MawConfig.intValue("cats_count").coerceIn(1, 12)
        sizeMul = MawConfig.intValue("cats_size").coerceIn(50, 220) / 100f
        speedMul = MawConfig.intValue("cats_speed").coerceIn(25, 250) / 100f
        jumpHeightMul = MawConfig.intValue("cats_jump_height").coerceIn(30, 220) / 100f
        jumpChanceMul = MawConfig.intValue("cats_jump_chance").coerceIn(0, 250) / 100f
        waveAmpMul = MawConfig.intValue("cats_wave_amp").coerceIn(0, 250) / 100f
        opacity = MawConfig.intValue("cats_opacity").coerceIn(15, 100) / 100f
        direction = MawConfig.intValue("cats_direction").coerceIn(0, 2)
        scenesEnabled = MawConfig.boolValue("cats_scenes")
        interactionsEnabled = MawConfig.boolValue("cats_interactions")

        if (enabled) {
            rebuildCats()
            postInvalidateOnAnimation()
        } else {
            cats.clear()
            parts.clear()
            treats.clear()
        }
    }

    private fun rebuildCats() {
        cats.clear()
        scene.kind = SceneKind.NONE
        val baseHeights = floatArrayOf(24f, 21f, 19f)
        val baseSpeeds = floatArrayOf(46f, 64f, 40f)
        val w = max(dpf2(280f), width.toFloat())
        for (i in 0 until count) {
            val skin = if (skinMode == 3) i % 3 else skinMode.coerceIn(0, 2)
            val baseH = dpf2(baseHeights[i % 3])
            val h = (baseH * sizeMul).coerceIn(dpf2(14f), dpf2(44f))
            val spdMul = baseSpeeds[i % 3]
            cats.add(
                Cat(
                    baseH = baseH,
                    h = h,
                    speedMul = spdMul,
                    speed = dpf2(spdMul) * speedMul,
                    skinIndex = skin,
                    x = w * (0.12f + 0.76f * (i + 0.5f) / max(1, count)),
                    phase = rng.nextFloat(),
                    dir = when (direction) {
                        1 -> -1
                        2 -> 1
                        else -> if (i % 2 == 0) 1 else -1
                    }
                )
            )
        }
    }

    private fun syncGroundBase(): Boolean {
        val comp = composerRef?.get()
        if (comp != null && comp.visibility == VISIBLE && comp.height > 0 && comp.isShown) {
            getLocationInWindow(locSelf)
            comp.getLocationInWindow(locComposer)
            val topInSelf = (locComposer[1] - locSelf[1]).toFloat() + dpf2(4f)
            if (topInSelf > dpf2(60f) && topInSelf < height.toFloat()) {
                groundBaseY = topInSelf
                return true
            }
        }
        if (height > 0) {
            groundBaseY = height.toFloat() - dpf2(54f)
            return true
        }
        return false
    }

    private fun baseY(): Float = if (groundBaseY > 0f) groundBaseY else (height.toFloat() - dpf2(54f))
    private fun waveAmpPx(): Float = dpf2(3.0f) * waveAmpMul.coerceIn(0f, 2f)
    private fun waveLenPx(): Float = dpf2(132f)

    // UNIFIED wave function used for BOTH the drawn line AND the cats' feet (1:1 with PC exd_cats_on_composer.cpp)
    private fun groundY(x: Float): Float {
        val amp = waveAmpPx()
        if (amp <= 0.05f) return baseY()
        val k = (2.0 * PI / waveLenPx())
        return baseY() + amp * sin(x * k - clock * 1.25).toFloat()
    }

    private fun slope(x: Float): Float {
        val amp = waveAmpPx()
        if (amp <= 0.05f) return 0f
        val k = (2.0 * PI / waveLenPx())
        return (amp * k * cos(x * k - clock * 1.25)).toFloat()
    }

    private fun catAspect(skin: Int): Float {
        val bmp = sprites[skin.coerceIn(0, 2)] ?: return 1f
        return bmp.width.toFloat() / max(1, bmp.height).toFloat()
    }

    // Exact PC parabolic jump arc + walk hop + laugh bounce
    private fun lift(cat: Cat): Float {
        val laugh = if (cat.laugh > 0f) abs(sin(cat.laugh * 18f)) * cat.h * 0.06f else 0f
        if (cat.air >= 0f) {
            val u = (cat.air / max(0.01f, cat.airDur)).coerceIn(0f, 1f)
            return 4f * cat.airH * u * (1f - u) + laugh
        }
        if (cat.still || cat.rest > 0f) {
            return cat.lifted + laugh
        }
        return abs(sin(cat.phase * PI)).toFloat() * cat.h * 0.12f + cat.lifted + laugh
    }

    private fun centreY(cat: Cat): Float =
        if (cat.isFree()) cat.fy else (groundY(cat.x) - lift(cat) - cat.h * 0.46f)

    private fun hit(px: Float, py: Float): Int {
        for (i in cats.indices.reversed()) {
            val c = cats[i]
            val hw = c.h * catAspect(c.skinIndex) * 0.55f + dpf2(8f)
            val hh = c.h * 0.55f + dpf2(8f)
            val cy = centreY(c)
            if (abs(px - c.x) <= hw && abs(py - cy) <= hh) return i
        }
        return -1
    }

    private fun jump(cat: Cat, bigOne: Boolean) {
        cat.air = 0f
        cat.airDur = 0.52f + rng.nextFloat() * 0.22f + (if (bigOne) 0.18f else 0f)
        val rawH = if (bigOne) (32f + rng.nextFloat() * 14f) else (14f + rng.nextFloat() * 14f)
        cat.airH = dpf2(rawH) * jumpHeightMul
        cat.spin = rng.nextFloat() < 0.22f
        cat.sx = 0.88f
        cat.sy = 1.14f
    }

    private fun say(cat: Cat, text: String, seconds: Float) {
        cat.say = text
        cat.sayLeft = seconds
    }

    private fun heartAt(x: Float, y: Float, big: Boolean) {
        parts.add(Particle(x, y, 0f, -dpf2(26f), 1.4f, 1.4f, dpf2(if (big) 8f else 5f), Color.rgb(0xFF, 0x5C, 0x8A), true))
    }

    private fun dustAt(x: Float, y: Float) {
        for (i in 0 until 8) {
            val dir = if (i % 2 == 0) 1f else -1f
            parts.add(
                Particle(
                    x, y,
                    dir * dpf2(16f + rng.nextFloat() * 36f),
                    -dpf2(8f + rng.nextFloat() * 20f),
                    0.5f, 0.5f, dpf2(2.2f), Color.rgb(0xE6, 0xE0, 0xD4), false
                )
            )
        }
    }

    private fun feed(idx: Int) {
        if (idx !in cats.indices) return
        val cat = cats[idx]
        treats.add(Treat(cat.x + cat.dir * cat.h * 0.25f, max(dpf2(24f), groundY(cat.x) - cat.h - dpf2(58f)), 0f, 0f, idx))
        cat.rest = 2.0f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactionsEnabled || visibility != VISIBLE) return false
        val now = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = hit(event.x, event.y)
                if (idx < 0) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                grabbed = idx
                dragging = false
                stroking = false
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                velX = 0f
                velY = 0f
                downMs = now
                lastMoveMs = now
                val c = cats[idx]
                c.fy = centreY(c)
                c.busy = true
                c.air = -1f
                c.rest = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (grabbed !in cats.indices) return false
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > dpf2(9f)) {
                    dragging = true
                    stroking = false
                    val c = cats[grabbed]
                    c.held = true
                    c.flying = false
                    c.angle = 0f
                    say(c, "!", 0.6f)
                }
                if (dragging) {
                    val dt = max(0.008f, (now - lastMoveMs) / 1000f)
                    velX = velX * 0.5f + ((event.x - lastX) / dt) * 0.5f
                    velY = velY * 0.5f + ((event.y - lastY) / dt) * 0.5f
                    val c = cats[grabbed]
                    val hw = c.h * catAspect(c.skinIndex) * 0.5f
                    c.x = event.x.coerceIn(hw, max(hw, width.toFloat() - hw))
                    c.fy = event.y.coerceIn(c.h * 0.5f, max(c.h * 0.5f, groundY(c.x) - c.h * 0.45f))
                    lastX = event.x
                    lastY = event.y
                    lastMoveMs = now
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (grabbed in cats.indices) {
                    val c = cats[grabbed]
                    if (dragging) {
                        val seconds = max(1L, now - downMs) / 1000f
                        val avgX = (lastX - downX) / seconds
                        val avgY = (lastY - downY) / seconds
                        if (hypot(velX.toDouble(), velY.toDouble()) < hypot(avgX.toDouble(), avgY.toDouble())) {
                            velX = avgX
                            velY = avgY
                        }
                        val cap = dpf2(1100f)
                        c.held = false
                        c.flying = true
                        c.vx = velX.coerceIn(-cap, cap)
                        c.vy = velY.coerceIn(-cap, cap)
                        c.turn = (c.vx * 0.28f).coerceIn(-360f, 360f)
                        if (hypot(c.vx.toDouble(), c.vy.toDouble()) > dpf2(260f)) {
                            say(c, "уии!", 1.0f)
                        }
                    } else {
                        c.busy = false
                        if (stroking) {
                            say(c, "мурр~", 1.2f)
                        } else if (lastTapped == grabbed && (now - lastTapMs) < 340L) {
                            feed(grabbed)
                            lastTapped = -1
                        } else {
                            c.blush = min(1f, c.blush + 0.6f)
                            heartAt(c.x, centreY(c) - c.h * 0.7f, false)
                            say(c, "мяу!", 1.0f)
                            jump(c, bigOne = false)
                            lastTapped = grabbed
                            lastTapMs = now
                        }
                    }
                }
                grabbed = -1
                dragging = false
                stroking = false
                return true
            }
        }
        return false
    }

    private fun tick(dt: Float) {
        clock += dt
        val w = width.toFloat()
        if (w <= 0f) return

        // Pet / stroke check
        if (grabbed in cats.indices && !dragging) {
            val cat = cats[grabbed]
            if (!stroking && (SystemClock.uptimeMillis() - downMs) > 420L) {
                stroking = true
                say(cat, "мурр~", 2.5f)
            }
            if (stroking) {
                cat.blush = min(1f, cat.blush + dt * 0.8f)
                nextHeart -= dt
                if (nextHeart <= 0f) {
                    nextHeart = 0.35f
                    heartAt(cat.x + (rng.nextFloat() - 0.5f) * cat.h * 0.6f, centreY(cat) - cat.h * 0.6f, rng.nextFloat() < 0.3f)
                }
            }
        }

        // Autonomous scenes
        if (scenesEnabled && scene.kind == SceneKind.NONE) {
            nextScene -= dt
            if (nextScene <= 0f) startScene()
        } else if (scene.kind != SceneKind.NONE) {
            updateScene(dt)
        }

        // Cats physics
        for (cat in cats) {
            if (cat.sayLeft > 0f) cat.sayLeft -= dt
            if (cat.blush > 0f) cat.blush = max(0f, cat.blush - dt * 0.25f)
            if (cat.laugh > 0f) cat.laugh = max(0f, cat.laugh - dt)
            if (cat.full > 0f) cat.full = max(0f, cat.full - dt)

            // Smooth spring squash/stretch recovery toward (1, 1)
            val recover = min(1f, dt * 11f)
            cat.sx += (1f - cat.sx) * recover
            cat.sy += (1f - cat.sy) * recover

            if (cat.held) continue
            if (cat.flying) {
                flyCat(cat, dt)
            } else if (!cat.busy) {
                liveCat(cat, dt)
            }
        }

        // Gentle horizontal separation so walking cats don't clump on top of each other
        if (scene.kind == SceneKind.NONE && cats.size > 1) {
            for (i in 0 until cats.size) {
                val a = cats[i]
                if (a.busy || a.isFree() || a.air >= 0f) continue
                for (j in i + 1 until cats.size) {
                    val b = cats[j]
                    if (b.busy || b.isFree() || b.air >= 0f) continue
                    val minDist = (a.h + b.h) * 0.48f
                    val dx = b.x - a.x
                    if (abs(dx) < minDist && abs(dx) > 0.1f) {
                        val push = (minDist - abs(dx)) * min(1f, dt * 4f) * 0.5f
                        val sign = if (dx >= 0f) 1f else -1f
                        a.x = (a.x - sign * push).coerceIn(a.h * 0.6f, max(a.h * 0.6f, w - a.h * 0.6f))
                        b.x = (b.x + sign * push).coerceIn(b.h * 0.6f, max(b.h * 0.6f, w - b.h * 0.6f))
                    }
                }
            }
        }

        // Treats
        var ti = treats.size - 1
        while (ti >= 0) {
            val tr = treats[ti]
            tr.vy += dpf2(620f) * dt
            tr.y += tr.vy * dt
            tr.turn += dt * 6f
            if (tr.targetIndex !in cats.indices) {
                treats.removeAt(ti)
            } else {
                val cat = cats[tr.targetIndex]
                val mouth = centreY(cat) - cat.h * 0.05f
                val near = !cat.isFree() && abs(tr.x - cat.x) < cat.h * catAspect(cat.skinIndex) * 0.7f
                if (near && cat.air < 0f && tr.y > mouth - cat.h * 1.1f) {
                    cat.air = 0f; cat.airDur = 0.42f; cat.airH = dpf2(12f) * jumpHeightMul; cat.spin = false
                }
                if (near && tr.y >= mouth - cat.h * 0.25f) {
                    for (k in 0 until 7) {
                        parts.add(
                            Particle(
                                tr.x, tr.y,
                                (rng.nextFloat() - 0.5f) * dpf2(85f),
                                -dpf2(16f + rng.nextFloat() * 42f),
                                0.5f, 0.5f, dpf2(2.2f), Color.rgb(0xF2, 0xA6, 0x5A), false
                            )
                        )
                    }
                    cat.full = 8f; cat.blush = min(1f, cat.blush + 0.7f); cat.rest = 0.8f
                    cat.sx = 1.16f; cat.sy = 0.86f
                    heartAt(cat.x, centreY(cat) - cat.h * 0.8f, true)
                    say(cat, "ням!", 1.3f)
                    treats.removeAt(ti)
                } else if (tr.y > groundY(tr.x)) {
                    say(cat, "?", 0.9f)
                    cat.rest = 0f
                    treats.removeAt(ti)
                }
            }
            ti--
        }

        // Particles
        var pi = parts.size - 1
        while (pi >= 0) {
            val pt = parts[pi]
            pt.life -= dt
            if (pt.life <= 0f) {
                parts.removeAt(pi)
            } else {
                if (!pt.heart) pt.vy += dpf2(180f) * dt
                pt.x += pt.vx * dt
                pt.y += pt.vy * dt
            }
            pi--
        }
    }

    private fun flyCat(cat: Cat, dt: Float) {
        val g = dpf2(1250f)
        val hw = cat.h * catAspect(cat.skinIndex) * 0.5f
        cat.vy += g * dt
        cat.x += cat.vx * dt
        cat.fy += cat.vy * dt
        cat.angle += cat.turn * dt
        cat.turn *= 0.995f
        if (cat.x < hw) { cat.x = hw; cat.vx = -cat.vx * 0.55f; cat.turn = -cat.turn * 0.6f }
        if (cat.x > width - hw) { cat.x = max(hw, width - hw); cat.vx = -cat.vx * 0.55f; cat.turn = -cat.turn * 0.6f }
        val ceilY = dpf2(72f) + cat.h * 0.5f
        if (cat.fy < ceilY) { cat.fy = ceilY; cat.vy = abs(cat.vy) * 0.35f; cat.vx *= 0.9f }
        val floorY = groundY(cat.x) - cat.h * 0.46f
        if (cat.fy >= floorY && cat.vy > 0f) {
            cat.fy = floorY
            cat.sx = 1.20f
            cat.sy = 0.82f
            if (cat.vy > dpf2(300f)) {
                cat.vy = -cat.vy * 0.45f
                cat.vx *= 0.82f
                dustAt(cat.x, groundY(cat.x))
            } else {
                cat.flying = false; cat.busy = false
                cat.vx = 0f; cat.vy = 0f; cat.angle = 0f; cat.air = -1f; cat.rest = 0.6f
                dustAt(cat.x, groundY(cat.x))
                cat.laugh = 1.6f; cat.blush = min(1f, cat.blush + 0.3f)
                say(cat, "хехе!", 1.4f)
            }
        }
    }

    private fun liveCat(cat: Cat, dt: Float) {
        val margin = cat.h * 0.75f
        if (cat.rest > 0f) {
            cat.rest -= dt
            cat.phase += dt * 0.6f
            if (cat.air >= 0f) {
                cat.air += dt
                if (cat.air >= cat.airDur) {
                    cat.air = -1f
                    cat.sx = 1.15f; cat.sy = 0.86f
                }
            }
            return
        }
        if (direction == 1) cat.dir = -1 else if (direction == 2) cat.dir = 1
        if (cat.air >= 0f) {
            cat.air += dt
            cat.x += cat.dir * cat.speed * 0.9f * dt
            if (cat.air >= cat.airDur) {
                cat.air = -1f
                cat.sx = 1.16f
                cat.sy = 0.85f
                dustAt(cat.x, groundY(cat.x))
            }
        } else {
            cat.x += cat.dir * cat.speed * dt
            cat.phase += dt * cat.speed / max(10f, cat.h * 1.15f)
            val roll = rng.nextFloat()
            if (roll < dt * 0.55f * jumpChanceMul) {
                jump(cat, rng.nextFloat() < 0.14f)
            } else if (roll < dt * (0.55f * jumpChanceMul + 0.045f)) {
                cat.rest = 0.9f + rng.nextFloat() * 1.3f
            } else if (direction == 0 && roll < dt * (0.55f * jumpChanceMul + 0.10f)) {
                cat.dir = -cat.dir
            }
        }
        when (direction) {
            0 -> {
                if (cat.x < margin) { cat.x = margin; cat.dir = 1 }
                else if (cat.x > width - margin) { cat.x = max(margin, width - margin); cat.dir = -1 }
            }
            1 -> if (cat.x < -cat.h) cat.x = width + cat.h
            2 -> if (cat.x > width + cat.h) cat.x = -cat.h
        }
    }

    private fun startScene() {
        val free = cats.indices.filter { i ->
            val c = cats[i]
            !c.busy && !c.isFree() && c.air < 0f && c.rest <= 0f
        }.shuffled(rng)
        scene.kind = SceneKind.NONE
        scene.phase = 0; scene.t = 0f; scene.indices.clear()
        val pick = rng.nextInt(3)
        if (pick == 0 && free.size >= 2) {
            scene.kind = SceneKind.DUO
            scene.kiss = rng.nextBoolean()
            val a = free[0]; val b = free[1]
            val l = if (cats[a].x <= cats[b].x) a else b
            val r = if (l == a) b else a
            scene.indices.addAll(listOf(l, r))
            scene.total = if (scene.kiss) 2.1f else 2.6f
            val gap = (cats[l].h + cats[r].h) * 0.55f
            val mx = width * (0.25f + rng.nextFloat() * 0.5f)
            cats[l].tx = mx - gap * 0.5f; cats[l].busy = true
            cats[r].tx = mx + gap * 0.5f; cats[r].busy = true
        } else if (pick == 1 && free.size >= 2) {
            scene.kind = SceneKind.PARADE
            scene.total = 2.4f
            scene.indices.addAll(free)
            val step = width.toFloat() / (free.size + 1)
            for (i in free.indices) {
                cats[free[i]].tx = step * (i + 1)
                cats[free[i]].busy = true
            }
        } else if (free.isNotEmpty()) {
            scene.kind = SceneKind.LEAP
            val idx = free[0]
            scene.indices.add(idx)
            scene.peak = min(dpf2(58f) * jumpHeightMul, max(cats[idx].h * 1.4f, baseY() * 0.22f))
            cats[idx].busy = true
            cats[idx].still = true
        }
        nextScene = if (scene.kind == SceneKind.NONE) 2.5f else (11f + rng.nextFloat() * 14f)
    }

    private fun updateScene(dt: Float) {
        scene.t += dt
        when (scene.kind) {
            SceneKind.DUO -> if (scene.indices.size == 2) {
                val l = cats[scene.indices[0]]
                val r = cats[scene.indices[1]]
                if (scene.phase == 0) {
                    val ok1 = walkTo(l, dt)
                    val ok2 = walkTo(r, dt)
                    if (ok1 && ok2) {
                        scene.phase = 1; scene.t = 0f
                        l.dir = 1; r.dir = -1
                        l.still = true; r.still = true
                        heartAt((l.x + r.x) * 0.5f, min(centreY(l), centreY(r)) - l.h * 0.6f, true)
                    }
                } else if (scene.t >= scene.total) {
                    l.busy = false; r.busy = false; l.still = false; r.still = false
                    scene.kind = SceneKind.NONE
                }
            }
            SceneKind.PARADE -> {
                if (scene.phase == 0) {
                    var all = true
                    for (idx in scene.indices) {
                        if (!walkTo(cats[idx], dt)) all = false
                    }
                    if (all) {
                        scene.phase = 1; scene.t = 0f
                        for (idx in scene.indices) {
                            cats[idx].still = true
                            jump(cats[idx], bigOne = false)
                        }
                    }
                } else if (scene.t >= scene.total) {
                    for (idx in scene.indices) {
                        cats[idx].busy = false; cats[idx].still = false
                    }
                    scene.kind = SceneKind.NONE
                } else {
                    for (idx in scene.indices) {
                        val c = cats[idx]
                        if (c.air >= 0f) {
                            c.air += dt
                            if (c.air >= c.airDur) c.air = -1f
                        }
                    }
                }
            }
            SceneKind.LEAP -> if (scene.indices.size == 1) {
                val c = cats[scene.indices[0]]
                val dur = 0.85f
                val p = (scene.t / dur).coerceIn(0f, 1f)
                c.lifted = 4f * scene.peak * p * (1f - p)
                c.sceneRot = p * 360f * c.dir
                if (p >= 1f) {
                    c.lifted = 0f; c.sceneRot = 0f; c.busy = false; c.still = false
                    c.sx = 1.2f; c.sy = 0.82f
                    dustAt(c.x, groundY(c.x))
                    scene.kind = SceneKind.NONE
                }
            }
            else -> scene.kind = SceneKind.NONE
        }
    }

    private fun walkTo(cat: Cat, dt: Float): Boolean {
        val d = cat.tx - cat.x
        if (abs(d) < 3f) { cat.x = cat.tx; cat.still = true; return true }
        cat.still = false
        cat.dir = if (d > 0f) 1 else -1
        cat.x += cat.dir * min(cat.speed * 1.4f * dt, abs(d))
        cat.phase += dt * cat.speed / max(10f, cat.h * 1.15f)
        return false
    }

    override fun onDraw(canvas: Canvas) {
        if (visibility != VISIBLE || width <= 0 || height <= 0) return
        if (!syncGroundBase()) return
        val now = SystemClock.uptimeMillis()
        val dt = if (lastMs == 0L) 0.016f else ((now - lastMs) / 1000f).coerceIn(0.001f, 0.045f)
        lastMs = now

        tick(dt)

        // Subtle wavy composer baseline drawn with the EXACT same groundY(x) equation as the cats!
        if (waveAmpMul > 0.01f && width > 0) {
            wavePath.rewind()
            var wx = 0f
            val step = dpf2(6f)
            while (wx <= width + step) {
                val wy = groundY(wx)
                if (wx == 0f) wavePath.moveTo(wx, wy) else wavePath.lineTo(wx, wy)
                wx += step
            }
            wavePaint.color = MawGlass.withAlpha(if (MawGlass.isDarkTheme()) Color.WHITE else MawGlass.accentColor(), 88)
            canvas.drawPath(wavePath, wavePaint)
        }

        spritePaint.alpha = (opacity * 255f).roundToInt().coerceIn(25, 255)
        for (cat in cats) {
            val bmp = sprites[cat.skinIndex.coerceIn(0, 2)] ?: continue
            val aspect = bmp.width.toFloat() / max(1, bmp.height).toFloat()
            val cw = cat.h * aspect
            val ch = cat.h
            val cy = centreY(cat)
            val slopeDeg = if (cat.air < 0f && !cat.isFree()) {
                (atan(slope(cat.x).toDouble()) * 180.0 / PI).toFloat() * 0.65f
            } else {
                0f
            }
            val spinRot = if (cat.air >= 0f && cat.spin) (cat.air / max(0.05f, cat.airDur)) * 360f * cat.dir else 0f

            canvas.save()
            canvas.translate(cat.x, cy)
            canvas.rotate(cat.angle + cat.sceneRot + spinRot + slopeDeg)
            canvas.scale(cat.dir.toFloat() * cat.sx, cat.sy)
            catDrawRect.set(-cw * 0.5f, -ch * 0.5f, cw * 0.5f, ch * 0.5f)
            canvas.drawBitmap(bmp, null, catDrawRect, spritePaint)
            canvas.restore()

            if (cat.sayLeft > 0f && cat.say.isNotEmpty()) {
                val alpha = min(1f, cat.sayLeft * 2f)
                textPaint.color = MawGlass.withAlphaF(Color.WHITE, alpha)
                shapePaint.color = MawGlass.withAlphaF(Color.rgb(24, 22, 32), alpha * 0.82f)
                val tw = textPaint.measureText(cat.say) + dpf2(12f)
                val by = cy - ch * 0.62f - dpf2(12f)
                catDrawRect.set(cat.x - tw * 0.5f, by - dpf2(11f), cat.x + tw * 0.5f, by + dpf2(4f))
                canvas.drawRoundRect(catDrawRect, dpf2(8f), dpf2(8f), shapePaint)
                canvas.drawText(cat.say, cat.x, by, textPaint)
            }
        }

        // Treats (fish)
        for (tr in treats) {
            canvas.save()
            canvas.translate(tr.x, tr.y)
            canvas.rotate(tr.turn * 57.3f)
            canvas.scale(dpf2(11f), dpf2(11f))
            shapePaint.color = Color.rgb(0xFF, 0xB8, 0x6C)
            canvas.drawPath(fishPath, shapePaint)
            canvas.restore()
        }

        // Particles & hearts
        for (pt in parts) {
            val a = (pt.life / max(0.05f, pt.maxLife)).coerceIn(0f, 1f)
            shapePaint.color = MawGlass.withAlphaF(pt.color, a)
            if (pt.heart) {
                canvas.save()
                canvas.translate(pt.x, pt.y)
                canvas.scale(pt.size * 0.65f, pt.size * 0.65f)
                canvas.drawPath(heartPath, shapePaint)
                canvas.restore()
            } else {
                canvas.drawCircle(pt.x, pt.y, pt.size, shapePaint)
            }
        }

        if (isAttachedToWindow && visibility == VISIBLE && isShown) {
            val highFreq = grabbed >= 0 || treats.isNotEmpty() || parts.isNotEmpty() || cats.any { it.flying || it.air >= 0f }
            if (highFreq) {
                postInvalidateOnAnimation()
            } else {
                postInvalidateDelayed(32L)
            }
        }
    }

    companion object {
        private val spriteLock = Any()
        private val sharedSprites = arrayOfNulls<Bitmap>(3)
        @Volatile private var sharedSpritesLoaded = false
        @Volatile private var sharedSpritesLoading = false

        @JvmStatic
        fun isEnabledConfig(): Boolean = MawConfig.boolValue("cats_enabled")
    }
}
