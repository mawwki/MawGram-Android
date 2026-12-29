package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.Editable
import android.text.Layout
import android.text.TextWatcher
import android.widget.EditText
import org.telegram.messenger.AndroidUtilities.dpf2
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_typing_anim.h & maw_typing_anim.cpp.
 *
 * All 6 styles: 0=Pulse, 1=Bounce, 2=Glow, 3=Sparks, 4=Ripple, 5=Typewriter
 * All 5 color modes: 0=Accent (+warm erase shift), 1=Rainbow, 2=Cyan, 3=Rose, 4=Mono
 * Plus smooth gliding accent caret (maw_typing_smooth_caret) and erase animation!
 */
class MawTypingAnimHelper(private val editText: EditText) {

    companion object {
        const val STYLE_PULSE = 0
        const val STYLE_BOUNCE = 1
        const val STYLE_GLOW = 2
        const val STYLE_SPARKS = 3
        const val STYLE_RIPPLE = 4
        const val STYLE_TYPEWRITER = 5

        const val COLOR_ACCENT = 0
        const val COLOR_RAINBOW = 1
        const val COLOR_CYAN = 2
        const val COLOR_ROSE = 3
        const val COLOR_MONO = 4

        @JvmField
        val STYLE_NAMES = arrayOf("Пульс", "Прыжок", "Свечение", "Искры", "Волна", "Печатная машинка")

        @JvmField
        val COLOR_NAMES = arrayOf("Акцент", "Радуга", "Циан", "Роза", "Моно")

        @JvmStatic
        fun enabled(): Boolean = MawConfig.boolValue("maw_typing_anim")

        @JvmStatic
        fun eraseEnabled(): Boolean = MawConfig.boolValue("maw_typing_erase_anim")

        @JvmStatic
        fun style(): Int = MawConfig.intValue("maw_typing_style").coerceIn(0, 5)

        @JvmStatic
        fun colorMode(): Int = MawConfig.intValue("maw_typing_color_mode").coerceIn(0, 4)

        @JvmStatic
        fun smoothCaret(): Boolean = MawConfig.boolValue("maw_typing_smooth_caret")

        @JvmStatic
        fun speed(): Int = MawConfig.intValue("maw_typing_speed").coerceIn(25, 250)

        @JvmStatic
        fun intensity(): Int = MawConfig.intValue("maw_typing_intensity").coerceIn(25, 250)

        @JvmStatic
        fun effectSize(): Int = MawConfig.intValue("maw_typing_size").coerceIn(50, 200)

        @JvmStatic
        fun resolveColor(mode: Int, huePhase: Float, erase: Boolean): Int {
            val base = when (mode) {
                COLOR_RAINBOW -> MawPalette.fromQtHslF(huePhase % 1f, 0.78f, 0.62f)
                COLOR_CYAN -> Color.rgb(56, 189, 248)
                COLOR_ROSE -> Color.rgb(251, 113, 133)
                COLOR_MONO -> if (MawGlass.isDarkTheme()) Color.rgb(245, 245, 250) else Color.rgb(32, 34, 42)
                else -> MawGlass.accentColor()
            }
            if (erase && mode == COLOR_ACCENT) {
                return MawGlass.blendColors(base, Color.rgb(244, 114, 146), 0.38)
            }
            return base
        }
    }

    private data class GlyphAnim(
        val rect: RectF,
        val cx: Float,
        val cy: Float,
        val text: String,
        val color: Int,
        val style: Int,
        val erase: Boolean,
        var age: Float = 0f,
        val duration: Float = 0.28f
    ) {
        // Build exactly the shader used by this keystroke. During its lifetime only the
        // matrix and the paint opacity change, including for rainbow-colored glyphs.
        val shader: Shader? = when (style) {
            STYLE_PULSE -> if (erase) null else RadialGradient(0f, 0f, 1f, color, MawGlass.withAlpha(color, 0), Shader.TileMode.CLAMP)
            STYLE_GLOW -> RadialGradient(0f, 0f, 1f,
                intArrayOf(color, MawGlass.withAlphaF(color, 0.16f / (if (erase) 0.42f else 0.52f)), MawGlass.withAlpha(color, 0)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            STYLE_RIPPLE -> LinearGradient(0f, 0f, 1f, 0f,
                intArrayOf(MawGlass.withAlpha(color, 0), color, MawGlass.withAlpha(color, 0)), null, Shader.TileMode.CLAMP)
            else -> null
        }
    }

    private data class Spark(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val gravity: Float,
        val size: Float,
        var age: Float = 0f,
        val life: Float = 0.35f,
        val color: Int
    )

    private val glyphs = ArrayList<GlyphAnim>(32)
    private val sparks = ArrayList<Spark>(96)
    private val rng = Random()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val effectRect = RectF()
    private val caretRect = RectF()
    private val beforeRect = RectF()
    private val effectMatrix = Matrix()
    private val metrics = Paint.FontMetrics()

    private fun setShader(glyph: GlyphAnim, x: Float, y: Float, scale: Float, opacity: Float) {
        effectMatrix.setScale(scale, scale)
        effectMatrix.postTranslate(x, y)
        glyph.shader?.setLocalMatrix(effectMatrix)
        paint.shader = glyph.shader
        paint.alpha = (opacity * 255f).roundToInt().coerceIn(0, 255)
    }

    private var lastTickMs = 0L
    private var hueClock = 0f
    private var caretCurX = 0f
    private var caretCurY = 0f
    private var caretTargetX = 0f
    private var caretTargetY = 0f
    private var caretH = 20f
    private var hasCaret = false

    private var lastBeforeRect: RectF? = null

    private var attached = false

    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            if (!enabled() || !editText.isAttachedToWindow || editText.layoutParams == null) return
            if (count > 0 && after == 0) {
                lastBeforeRect = caretRectAt(start + count, beforeRect)
            }
        }

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            if (!enabled() || !editText.isAttachedToWindow || editText.layoutParams == null) return
            if (count in 1..6 && s != null) {
                val r = caretRectAt(min(start + count, s.length))
                val inserted = if (count == 1) s.subSequence(start, start + 1).toString().trim() else ""
                emitEffect(r, inserted, erase = false)
            } else if (before in 1..12 && count == 0 && eraseEnabled()) {
                val r = lastBeforeRect ?: caretRectAt(start)
                emitEffect(r, "", erase = true)
            }
            lastBeforeRect = null
            syncCaretTarget(snap = false)
        }

        override fun afterTextChanged(s: Editable?) {}
    }

    fun attach() {
        if (attached) return
        attached = true
        try {
            editText.addTextChangedListener(watcher)
        } catch (_: Throwable) {
            attached = false
        }
    }

    fun detach() {
        if (!attached) return
        attached = false
        resetEffects()
        try {
            editText.removeTextChangedListener(watcher)
        } catch (_: Throwable) {}
    }

    fun onSelectionChanged() {
        if (attached && enabled() && editText.isAttachedToWindow && editText.layoutParams != null) {
            syncCaretTarget(snap = false)
        }
    }

    fun resetEffects() {
        glyphs.clear()
        sparks.clear()
        hasCaret = false
        lastBeforeRect = null
        lastTickMs = 0L
        paint.shader = null
    }

    private fun caretRectAt(offset: Int, out: RectF = caretRect): RectF {
        val layout: Layout? = editText.layout
        val padL = editText.totalPaddingLeft.toFloat()
        val padT = editText.totalPaddingTop.toFloat()
        val scrollX = editText.scrollX.toFloat()
        val scrollY = editText.scrollY.toFloat()
        if (layout == null) {
            val h = max(dpf2(18f), editText.textSize * 1.2f)
            out.set(padL, padT, padL + dpf2(10f), padT + h)
            return out
        }
        val safeOffset = offset.coerceIn(0, layout.text.length)
        val line = layout.getLineForOffset(safeOffset)
        val x = padL + layout.getPrimaryHorizontal(safeOffset) - scrollX
        val top = padT + layout.getLineTop(line) - scrollY
        val bottom = padT + layout.getLineBottom(line) - scrollY
        val h = max(dpf2(14f), bottom - top)
        out.set(x - dpf2(4f), top, x + dpf2(6f), top + h)
        return out
    }

    private fun syncCaretTarget(snap: Boolean) {
        val sel = editText.selectionStart.coerceAtLeast(0)
        val r = caretRectAt(sel)
        caretTargetX = r.left + dpf2(4f)
        caretTargetY = r.top
        caretH = max(dpf2(14f), r.height())
        if (!hasCaret || snap) {
            caretCurX = caretTargetX
            caretCurY = caretTargetY
            hasCaret = true
        }
        editText.postInvalidateOnAnimation()
    }

    private fun emitEffect(rect: RectF, text: String, erase: Boolean) {
        val st = style()
        val speedMul = (speed() / 100f).coerceIn(0.5f, 2.0f)
        val intens = (intensity() / 100f).coerceIn(0.3f, 1.5f)
        hueClock += 0.06f
        val color = resolveColor(colorMode(), hueClock, erase)
        val cx = rect.centerX()
        val cy = rect.centerY()

        if (st == STYLE_SPARKS) {
            val lighter = MawGlass.blendColors(color, Color.WHITE, 0.30)
            val count = ((if (erase) 5 else 7) * intens).roundToInt().coerceIn(3, 11)
            val minAng = if (erase) 0.4f else -2.75f
            val maxAng = if (erase) 2.7f else -0.40f
            val minSpd = dpf2(if (erase) 22f else 42f)
            val maxSpd = dpf2(if (erase) 64f else 108f)
            for (i in 0 until count) {
                val a = minAng + rng.nextFloat() * (maxAng - minAng)
                val sp = (minSpd + rng.nextFloat() * (maxSpd - minSpd)) * (0.7f + 0.3f * intens)
                sparks.add(
                    Spark(
                        x = cx,
                        y = cy,
                        vx = cos(a) * sp,
                        vy = sin(a) * sp,
                        gravity = dpf2(if (erase) 95f else 190f),
                        size = dpf2(1.6f + rng.nextFloat() * 1.5f),
                        life = (0.30f + 0.14f * (i % 3)) / speedMul,
                        color = if (i % 2 == 0) color else lighter
                    )
                )
            }
            while (sparks.size > 84) sparks.removeAt(0)
        } else {
            val dur = (if (st == STYLE_GLOW || st == STYLE_PULSE) 0.34f else 0.27f) / speedMul
            glyphs.add(GlyphAnim(RectF(rect), cx, cy, text, color, st, erase, 0f, dur))
            while (glyphs.size > 28) glyphs.removeAt(0)
        }
        lastTickMs = SystemClock.uptimeMillis()
        editText.postInvalidateOnAnimation()
    }

    fun onDraw(canvas: Canvas) {
        if (!enabled() || !attached || editText.windowVisibility != android.view.View.VISIBLE || !editText.isShown) {
            if (hasCaret || glyphs.isNotEmpty() || sparks.isNotEmpty()) resetEffects()
            return
        }

        val now = SystemClock.uptimeMillis()
        val dt = if (lastTickMs == 0L) 0.016f else ((now - lastTickMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastTickMs = now

        val intens = intensity() / 100f
        val sizeMul = effectSize() / 100f
        val speedMul = (speed() / 100f).coerceIn(0.5f, 2.0f)

        // Update glyphs
        var i = glyphs.size - 1
        while (i >= 0) {
            val g = glyphs[i]
            g.age += dt
            if (g.age >= g.duration) glyphs.removeAt(i)
            i--
        }

        // Update sparks
        var j = sparks.size - 1
        while (j >= 0) {
            val s = sparks[j]
            s.age += dt
            if (s.age >= s.life) {
                sparks.removeAt(j)
            } else {
                s.vy += s.gravity * dt
                s.x += s.vx * dt
                s.y += s.vy * dt
            }
            j--
        }

        // Smooth caret interpolation
        val focused = editText.isFocused
        if (focused && smoothCaret()) {
            val sel = editText.selectionStart.coerceAtLeast(0)
            val r = caretRectAt(sel)
            caretTargetX = r.left + dpf2(4f)
            caretTargetY = r.top
            caretH = max(dpf2(14f), r.height())
            if (!hasCaret) {
                caretCurX = caretTargetX
                caretCurY = caretTargetY
                hasCaret = true
            }
            val follow = (dt * 18f * speedMul).coerceIn(0.12f, 0.65f)
            caretCurX += (caretTargetX - caretCurX) * follow
            caretCurY += (caretTargetY - caretCurY) * follow
        }

        canvas.save()
        canvas.translate(editText.scrollX.toFloat(), editText.scrollY.toFloat())

        // 1. Paint glyph effects
        for (index in glyphs.indices) {
            val g = glyphs[index]
            val t = (g.age / max(0.05f, g.duration)).coerceIn(0f, 1f)
            val easeOut = 1f - (1f - t).pow(3)
            val fade = 1f - t
            val c = g.color

            when (g.style) {
                STYLE_PULSE -> {
                    if (!g.erase) {
                        val maxR = dpf2(15f) * sizeMul * (0.75f + 0.25f * intens)
                        val r1 = dpf2(3f) + maxR * easeOut
                        val r2 = dpf2(2f) + maxR * 0.65f * (t * 1.25f).coerceIn(0f, 1f)
                        setShader(g, g.cx, g.cy, max(1f, r1), (0.28f * fade * intens).coerceIn(0f, 0.6f))
                        canvas.drawCircle(g.cx, g.cy, r1, paint)
                        paint.shader = null

                        strokePaint.strokeWidth = dpf2(1.8f)
                        strokePaint.color = MawGlass.withAlphaF(c, (0.55f * fade * intens).coerceIn(0f, 0.85f))
                        canvas.drawCircle(g.cx, g.cy, r1, strokePaint)

                        strokePaint.strokeWidth = dpf2(1.2f)
                        val lighter = MawGlass.blendColors(c, Color.WHITE, 0.25)
                        strokePaint.color = MawGlass.withAlphaF(lighter, (0.35f * (1f - (t * 1.2f).coerceIn(0f, 1f)) * intens).coerceIn(0f, 0.7f))
                        canvas.drawCircle(g.cx, g.cy, r2, strokePaint)
                    } else {
                        val r = max(dpf2(1.5f), dpf2(13f) * sizeMul * (1f - easeOut))
                        strokePaint.strokeWidth = dpf2(1.6f)
                        strokePaint.color = MawGlass.withAlphaF(c, (0.52f * fade * intens).coerceIn(0f, 0.8f))
                        canvas.drawCircle(g.cx, g.cy, r, strokePaint)
                        paint.color = MawGlass.withAlphaF(c, (0.18f * fade * intens).coerceIn(0f, 0.45f))
                        canvas.drawCircle(g.cx, g.cy, r * 0.7f, paint)
                    }
                }
                STYLE_BOUNCE -> {
                    if (!g.erase) {
                        val spring = sin(t * Math.PI.toFloat())
                        val sc = 1f + 0.36f * spring * intens * sizeMul
                        val liftY = -dpf2(3.5f) * spring * intens * sizeMul
                        effectRect.set(
                            g.rect.left - dpf2(2f) * sizeMul,
                            g.rect.top + liftY,
                            max(g.rect.left + dpf2(10f), g.rect.right + dpf2(2f) * sizeMul),
                            g.rect.bottom + liftY
                        )
                        paint.color = MawGlass.withAlphaF(c, (0.24f * fade * intens).coerceIn(0f, 0.55f))
                        canvas.drawRoundRect(effectRect, dpf2(6f), dpf2(6f), paint)
                        if (g.text.isNotEmpty()) {
                            canvas.save()
                            canvas.translate(g.cx, g.cy + liftY)
                            canvas.scale(sc, sc)
                            textPaint.textSize = editText.textSize
                            textPaint.color = MawGlass.withAlphaF(c, (0.75f * fade * intens).coerceIn(0f, 0.95f))
                            textPaint.getFontMetrics(metrics)
                            canvas.drawText(g.text, 0f, -(metrics.ascent + metrics.descent) * 0.5f, textPaint)
                            canvas.restore()
                        }
                    } else {
                        val dropY = dpf2(7f) * easeOut * intens * sizeMul
                        val sc = max(0.35f, 1f - 0.65f * easeOut)
                        val w = max(dpf2(6f), g.rect.width() * sc)
                        val h = max(dpf2(6f), g.rect.height() * sc)
                        effectRect.set(g.cx - w * 0.5f, g.cy - h * 0.5f + dropY, g.cx + w * 0.5f, g.cy + h * 0.5f + dropY)
                        paint.color = MawGlass.withAlphaF(c, (0.28f * fade * intens).coerceIn(0f, 0.6f))
                        canvas.drawRoundRect(effectRect, dpf2(5f), dpf2(5f), paint)
                    }
                }
                STYLE_GLOW -> {
                    val radius = max(1f, dpf2(18f) * sizeMul * (0.65f + 0.5f * easeOut) * (0.7f + 0.3f * intens))
                    setShader(g, g.cx, g.cy, radius, ((if (g.erase) 0.42f else 0.52f) * fade * intens).coerceIn(0f, 0.85f))
                    canvas.drawCircle(g.cx, g.cy, radius, paint)
                    paint.shader = null
                }
                STYLE_RIPPLE -> {
                    val span = max(dpf2(14f), g.rect.width() + dpf2(14f) * sizeMul)
                    val curW = if (g.erase) span * (1f - easeOut) else span * easeOut
                    effectRect.set(g.cx - curW * 0.5f, g.rect.top + 1f, g.cx + curW * 0.5f, g.rect.bottom - 1f)
                    if (curW > 1f) {
                        setShader(g, effectRect.left, effectRect.top, curW, (0.32f * fade * intens).coerceIn(0f, 0.65f))
                        canvas.drawRoundRect(effectRect, dpf2(5f), dpf2(5f), paint)
                        paint.shader = null
                    }
                    strokePaint.strokeWidth = dpf2(2f)
                    strokePaint.color = MawGlass.withAlphaF(c, (0.70f * fade * intens).coerceIn(0f, 0.95f))
                    val y = g.rect.bottom - 1f
                    canvas.drawLine(g.cx - curW * 0.4f, y, g.cx + curW * 0.4f, y, strokePaint)
                }
                STYLE_TYPEWRITER -> {
                    if (!g.erase) {
                        val barH = (g.rect.height() + dpf2(4f)) * (0.6f + 0.4f * (1f - t))
                        val barW = dpf2(3f) * sizeMul
                        effectRect.set(g.cx - barW * 0.5f, g.cy - barH * 0.5f, g.cx + barW * 0.5f, g.cy + barH * 0.5f)
                        paint.color = MawGlass.withAlphaF(c, (0.75f * fade * intens).coerceIn(0f, 0.95f))
                        canvas.drawRoundRect(effectRect, dpf2(1.5f), dpf2(1.5f), paint)
                    } else {
                        val w = max(dpf2(8f), g.rect.width() + dpf2(6f)) * sizeMul * (1f - 0.35f * easeOut)
                        strokePaint.strokeWidth = dpf2(2f)
                        strokePaint.color = MawGlass.withAlphaF(c, (0.72f * fade * intens).coerceIn(0f, 0.9f))
                        canvas.drawLine(g.cx - w * 0.5f, g.cy, g.cx + w * 0.5f, g.cy, strokePaint)
                    }
                }
            }
        }

        // 2. Paint sparks / embers
        for (index in sparks.indices) {
            val s = sparks[index]
            val t = (s.age / max(0.05f, s.life)).coerceIn(0f, 1f)
            val alpha = ((1f - t) * 0.92f * intens).coerceIn(0f, 1f)
            val sz = s.size * sizeMul * (1f - 0.5f * t)
            paint.color = MawGlass.withAlphaF(s.color, alpha * 0.32f)
            canvas.drawCircle(s.x, s.y, sz * 1.9f, paint)
            paint.color = MawGlass.withAlphaF(s.color, alpha)
            canvas.drawCircle(s.x, s.y, sz, paint)
        }

        // 3. Smooth gliding accent caret (only draws while gliding to avoid double-caret & idle 120fps burn)
        val caretMoving = focused && smoothCaret() && hasCaret && hypot(caretTargetX - caretCurX, caretTargetY - caretCurY) > 0.6f
        if (caretMoving) {
            val caretColor = resolveColor(colorMode(), hueClock, erase = false)
            val l = caretCurX - dpf2(1f)
            val t = caretCurY + dpf2(1f)
            val r = caretCurX + dpf2(1.4f)
            val b = caretCurY + max(dpf2(12f), caretH - dpf2(2f))
            paint.color = MawGlass.withAlphaF(caretColor, (0.34f * intens).coerceIn(0f, 0.55f))
            canvas.drawRoundRect(l - dpf2(2.5f), t - dpf2(1.5f), r + dpf2(2.5f), b + dpf2(1.5f), dpf2(3.5f), dpf2(3.5f), paint)
            paint.color = caretColor
            canvas.drawRoundRect(l, t, r, b, dpf2(1.2f), dpf2(1.2f), paint)
        }

        canvas.restore()

        val needMore = glyphs.isNotEmpty() || sparks.isNotEmpty() || caretMoving
        // A backgrounded EditText keeps animating otherwise: the glyph animation has no reason to run
        // while the composer is not on screen
        if (needMore && editText.windowVisibility == android.view.View.VISIBLE) {
            editText.postInvalidateOnAnimation()
        }
    }
}
