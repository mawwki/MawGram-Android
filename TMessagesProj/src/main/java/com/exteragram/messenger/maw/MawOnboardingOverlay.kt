package com.exteragram.messenger.maw

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.exteragram.messenger.maw.style.GlassStyleEngine
import com.exteragram.messenger.maw.ui.MawMd3SliderView
import com.exteragram.messenger.maw.ui.MawMd3ToggleView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.R
import org.telegram.ui.Components.LayoutHelper
import kotlin.math.abs

/**
 * Redesigned Liquid Glass + MD3E Mobile Onboarding Wizard (7 clean steps).
 * Automatically launches right after signing into an account (via showIfNeeded),
 * uses custom MawMd3ToggleView & MawMd3SliderView controls, glass card with specular rim,
 * animated top progress bar, full system-bar inset padding, and live instant preview.
 */
class MawOnboardingOverlay @JvmOverloads constructor(
    context: Context,
    private val onFinish: (() -> Unit)? = null
) : FrameLayout(context) {

    private data class StepInfo(val title: String, val subtitle: String, val badge: String)

    private val steps = arrayOf(
        StepInfo("Добро пожаловать в MawGram", "Фирменный Glass + MD3E, Material 3 Expressive и котики Комару", "Старт"),
        StepInfo("Стиль и стекло", "Выберите визуальный режим и прозрачность", "1 / 6"),
        StepInfo("Акцент и аватарки", "Цвет интерфейса и форма всех аватарок", "2 / 6"),
        StepInfo("Живые видео-обои", "Фон на чатах, списке диалогов и в настройках", "3 / 6"),
        StepInfo("Анимации и звуки", "Пружины, эффекты печати и басовые звуки", "4 / 6"),
        StepInfo("Быстрые чаты и Комару", "Панель избранных чатов и котики на поле ввода", "5 / 6"),
        StepInfo("Всё готово!", "MawGram настроен. Все параметры всегда доступны в настройках", "Готово")
    )

    private var currentStep = 0
    private var touchStartX = 0f
    private var stepAnimator: ValueAnimator? = null
    private var removed = false

    private val cardContainer = object : FrameLayout(context) {
        private val r = RectF()
        init { setWillNotDraw(false) }
        override fun onDraw(canvas: Canvas) {
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            MawGlass.paintGlassPanel(canvas, this, r, dpf2(28f), tintOpacity = 0.62f, tintOverride = 0, withBorder = true)
            super.onDraw(canvas)
        }
    }

    private val progressTrack = FrameLayout(context)
    private val progressFill = View(context)
    private val badgeText = TextView(context)
    private val titleText = TextView(context)
    private val subtitleText = TextView(context)
    private val stepBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val nextBtn = TextView(context)
    private val backBtn = TextView(context)
    private val skipBtn = TextView(context)
    private val bgRect = Rect()

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        cameraDistance = 12000f * resources.displayMetrics.density

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18f), dp(18f), dp(18f), dp(32f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, windowInsets ->
            val bars = AndroidUtilities.getDefaultWindowInsets(windowInsets, false)
            root.setPadding(bars.left + dp(18f), bars.top + dp(18f), bars.right + dp(18f),
                maxOf(bars.bottom, dp(16f)) + dp(16f))
            windowInsets
        }
        addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        // Progress bar at top
        progressTrack.background = GradientDrawable().apply {
            cornerRadius = dpf2(4f)
            setColor(Color.argb(46, 255, 255, 255))
        }
        progressTrack.addView(progressFill, LayoutHelper.createFrame(0, LayoutHelper.MATCH_PARENT.toFloat()))
        root.addView(progressTrack, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 5, 0f, 0f, 0f, 16f))

        // Scrollable Liquid Glass Card
        cardContainer.apply {
            setPadding(dp(20f), dp(22f), dp(20f), dp(22f))
            cameraDistance = 10000f * resources.displayMetrics.density
        }
        val cardScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        badgeText.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
        }
        titleText.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12f), 0, dp(4f))
        }
        subtitleText.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            gravity = Gravity.CENTER
            setPadding(dp(6f), 0, dp(6f), dp(18f))
        }
        inner.addView(badgeText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        inner.addView(titleText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        inner.addView(subtitleText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        inner.addView(stepBody, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        cardScroll.addView(inner, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        cardContainer.addView(cardScroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))

        root.addView(cardContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f, 0, 0, 0, 16))

        // Bottom navigation row
        val navRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backBtn.apply {
            text = "Назад"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { goStep(currentStep - 1) }
        }
        skipBtn.apply {
            text = "Пропустить"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            setOnClickListener { completeWizard() }
        }
        nextBtn.apply {
            text = "Далее"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setOnClickListener {
                if (currentStep >= steps.lastIndex) completeWizard() else goStep(currentStep + 1)
            }
        }
        navRow.addView(backBtn, LayoutHelper.createLinear(96, 46))
        navRow.addView(skipBtn, LayoutHelper.createLinear(0, 46, 1f))
        navRow.addView(nextBtn, LayoutHelper.createLinear(132, 46))
        root.addView(navRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        renderStep(0, animateDirection = 0)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        bgRect.set(0, 0, width, height)
        MawGlass.paintWallpaperSlice(canvas, this, bgRect, blurred = true)
        val dark = MawGlass.isDarkTheme()
        canvas.drawColor(if (dark) Color.argb(110, 12, 11, 18) else Color.argb(120, 244, 242, 250))
        super.onDraw(canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touchStartX = event.x; return true }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - touchStartX
                if (abs(dx) > dpf2(64f)) {
                    if (dx < 0 && currentStep < steps.lastIndex) goStep(currentStep + 1)
                    else if (dx > 0 && currentStep > 0) goStep(currentStep - 1)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun goStep(target: Int) {
        val clamped = target.coerceIn(0, steps.lastIndex)
        if (clamped == currentStep) return
        val dir = if (clamped > currentStep) 1 else -1
        MawBassSounds.play(MawBassSounds.Sound.CLICK)
        currentStep = clamped
        renderStep(clamped, dir)
    }

    private fun renderStep(idx: Int, animateDirection: Int) {
        val info = steps[idx]
        val dark = MawGlass.isDarkTheme()
        val accent = MawGlass.accentColor()
        val pal = MawPalette.compute(accent, dark)
        val fg = if (dark) Color.rgb(245, 243, 250) else Color.rgb(24, 22, 30)
        val sub = if (dark) Color.argb(185, 232, 228, 242) else Color.argb(175, 42, 38, 54)

        val frac = (idx + 1).toFloat() / steps.size.toFloat()
        progressTrack.post {
            val w = (progressTrack.width * frac).toInt().coerceAtLeast(dp(12f))
            progressFill.layoutParams = FrameLayout.LayoutParams(w, LayoutParams.MATCH_PARENT)
            progressFill.background = GradientDrawable().apply {
                cornerRadius = dpf2(4f)
                setColor(accent)
            }
        }

        badgeText.text = info.badge
        badgeText.setTextColor(Color.WHITE)
        badgeText.background = GradientDrawable().apply {
            cornerRadius = dpf2(14f)
            setColor(MawGlass.withAlpha(accent, if (dark) 175 else 210))
        }
        titleText.text = info.title
        titleText.setTextColor(fg)
        subtitleText.text = info.subtitle
        subtitleText.setTextColor(sub)

        backBtn.visibility = if (idx == 0) INVISIBLE else VISIBLE
        backBtn.setTextColor(fg)
        backBtn.background = GradientDrawable().apply {
            cornerRadius = dpf2(16f)
            setColor(if (dark) Color.argb(42, 255, 255, 255) else Color.argb(135, 255, 255, 255))
            setStroke(dp(1f), MawGlass.glassBorderColor(dark, false))
        }
        skipBtn.setTextColor(sub)
        skipBtn.visibility = if (idx == steps.lastIndex) INVISIBLE else VISIBLE

        nextBtn.text = if (idx == steps.lastIndex) "Начать" else "Далее"
        nextBtn.background = GradientDrawable().apply {
            cornerRadius = dpf2(16f)
            setColor(MawGlass.blendColors(accent, if (dark) Color.rgb(34, 28, 44) else Color.BLACK, 0.12))
            setStroke(dp(1f), MawGlass.glassBorderColor(dark, true))
        }

        stepBody.removeAllViews()
        populateStepContent(idx, fg, sub, accent, dark)

        if (animateDirection != 0 && MawMotion.enabled()) {
            cardContainer.translationX = animateDirection * dpf2(24f)
            cardContainer.scaleX = 0.96f
            cardContainer.scaleY = 0.96f
            cardContainer.alpha = 0.72f
            stepAnimator?.removeAllListeners()
            stepAnimator?.cancel()
            stepAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = MawMotion.duration(280L)
                interpolator = MawMotion.spatialDefaultInterpolator()
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    val c = MawMotion.clamp01(t)
                    cardContainer.translationX = animateDirection * dpf2(24f) * (1f - t)
                    cardContainer.scaleX = 0.96f + 0.04f * t
                    cardContainer.scaleY = 0.96f + 0.04f * t
                    cardContainer.alpha = 0.72f + 0.28f * c
                }
                start()
            }
        }
        cardContainer.invalidate()
        invalidate()
    }

    private fun populateStepContent(step: Int, fg: Int, sub: Int, accent: Int, dark: Boolean) {
        val ctx = context
        when (step) {
            0 -> {
                val logoWrap = FrameLayout(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(MawGlass.withAlpha(accent, if (dark) 56 else 44))
                        setStroke(dp(1.5f), MawGlass.glassBorderColor(dark, true))
                    }
                }
                val logo = ImageView(ctx).apply { setImageResource(R.drawable.mawgram_logo) }
                logoWrap.addView(logo, LayoutHelper.createFrame(84, 84, Gravity.CENTER))
                stepBody.addView(logoWrap, LayoutHelper.createLinear(112, 112, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 16))
                val desc = TextView(ctx).apply {
                    text = "Настроим внешний вид, видео-обои, звуки и котиков за 30 секунд.\nВсе изменения применяются мгновенно!"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
                    setTextColor(sub)
                    setLineSpacing(dpf2(3f), 1f)
                }
                stepBody.addView(desc, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 8f, 0f, 8f, 8f))
            }
            1 -> {
                addChoiceGrid(arrayOf("Glass + MD3E", "MD3E", "baseMD3", "Telegram"), MawGlass.currentStyleMode(), fg, accent, dark) {
                    MawGlass.setStyleMode(it); renderStep(currentStep, 0)
                }
                addStepToggle("Единый размытый фон везде", "maw_glass_unified_bg", fg)
                addStepSlider("Размытие стекла", "maw_glass_blur", 0, 48, " px", fg, sub)
                addStepSlider("Плотность заливки панелей", "maw_glass_opacity", 15, 85, "%", fg, sub)
            }
            2 -> {
                val swatchRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4f), 0, dp(14f))
                }
                val curAccent = MawGlass.accentColor()
                for (preset in MawGlass.ACCENT_PRESETS) {
                    val c = Color.parseColor(preset.hex)
                    val selected = c == curAccent
                    val sw = View(ctx).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(c)
                            if (selected) setStroke(dp(3f), Color.WHITE)
                        }
                        setOnClickListener {
                            MawBassSounds.play(MawBassSounds.Sound.CLICK)
                            MawConfig.setString("maw_accent_color", preset.hex)
                            MawGlass.syncMd3Palette(); MawGlass.invalidateCache(); MawGlass.notifyStyleChanged()
                            renderStep(currentStep, 0)
                        }
                    }
                    swatchRow.addView(sw, LayoutHelper.createLinear(40, 40, 6f, 4f, 6f, 4f))
                }
                stepBody.addView(swatchRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
                addChoiceGrid(MawAvatarShapes.SHAPE_NAMES_RU, MawGlass.avatarShape(), fg, accent, dark) {
                    MawConfig.setInt("maw_avatar_shape", it); MawGlass.notifyStyleChanged(); renderStep(currentStep, 0)
                }
                addStepToggle("Плавное вращение аватарок", "maw_avatar_rotate", fg)
            }
            3 -> {
                addStepToggle("Включить живые видео-обои", "maw_video_bg_enabled", fg)
                val presets = arrayOf("Неон I", "Космос I", "Дождь I", "Океан I", "Огонь")
                val presetIds = intArrayOf(1, 5, 12, 16, 21)
                val curPreset = MawConfig.intValue("maw_live_wallpaper")
                val selIdx = presetIds.indexOf(curPreset)
                addChoiceGrid(presets, selIdx, fg, accent, dark) { idx ->
                    MawConfig.setInt("maw_live_wallpaper", presetIds[idx])
                    MawConfig.setBool("maw_video_bg_enabled", true)
                    MawLiveWallpapers.downloadVideo(presetIds[idx]) { p ->
                        if (!p.isNullOrEmpty()) MawConfig.setString("maw_video_bg_path", p)
                    }
                    renderStep(currentStep, 0)
                }
                addStepSlider("Затемнение видео-фона", "maw_video_bg_dim", 0, 80, "%", fg, sub)
            }
            4 -> {
                addStepToggle("Пружинные анимации MawGram", "maw_anim_enabled", fg)
                addStepToggle("Анимация запуска (Splash)", "maw_anim_splash", fg)
                addStepToggle("Анимация печати", "maw_typing_anim", fg)
                addStepToggle("Басовые звуки интерфейса", "maw_bass_sounds", fg)
                addStepSlider("Громкость звуков", "maw_bass_volume", 0, 100, "%", fg, sub)
            }
            5 -> {
                addStepToggle("Панель быстрых чатов", "maw_quick_bar_enabled", fg)
                addStepToggle("Подписи имён в быстрых чатах", "maw_quick_bar_show_names", fg)
                addStepToggle("Котики Комару на поле ввода", "cats_enabled", fg)
                addStepToggle("Интеракции с котиками (бросок, рыбка)", "cats_interactions", fg)
                addStepToggle("Сценки между котиками", "cats_scenes", fg)
            }
            6 -> {
                val logo = ImageView(ctx).apply { setImageResource(R.drawable.mawgram_logo) }
                stepBody.addView(logo, LayoutHelper.createLinear(76, 76, Gravity.CENTER_HORIZONTAL, 0, 8, 0, 14))
                val summary = TextView(ctx).apply {
                    text = "• Единый фон интерфейса\n• Настроенные аватарки и акцент\n• Комару на поле ввода и быстрые чаты\n\nНажмите «Начать», чтобы перейти к чатам!"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
                    setTextColor(sub)
                    setLineSpacing(dpf2(4f), 1f)
                }
                stepBody.addView(summary, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 6f, 0f, 6f, 8f))
            }
        }
    }

    private fun addChoiceGrid(labels: Array<String>, selected: Int, fg: Int, accent: Int, dark: Boolean, onClick: (Int) -> Unit) {
        val hsv = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hsv.addView(row)
        for (i in labels.indices) {
            val active = i == selected
            val chip = TextView(context).apply {
                text = labels[i]
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
                setTextColor(if (active) Color.WHITE else fg)
                background = GradientDrawable().apply {
                    cornerRadius = dpf2(16f)
                    setColor(if (active) accent else if (dark) Color.argb(42, 255, 255, 255) else Color.argb(120, 255, 255, 255))
                    setStroke(dp(1f), MawGlass.glassBorderColor(dark, active))
                }
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    onClick(i)
                }
            }
            row.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 3f, 4f, 4f, 4f))
        }
        stepBody.addView(hsv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 10f))
    }

    private fun addStepToggle(label: String, key: String, fg: Int) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(9f), dp(4f), dp(9f))
        }
        val tv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(fg)
        }
        val sw = MawMd3ToggleView(context).apply {
            setChecked(MawConfig.boolValue(key), false)
            onCheckedChanged = { checked ->
                MawConfig.setBool(key, checked)
                if (key == "maw_bass_sounds" && checked) MawBassSounds.preview(MawBassSounds.Sound.SWITCH)
                MawGlass.invalidateCache()
                MawGlass.notifyStyleChanged()
                invalidate()
            }
        }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 12, 0))
        row.addView(sw, LayoutHelper.createLinear(50, 28))
        row.setOnClickListener { sw.toggle(true) }
        stepBody.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
    }

    private fun addStepSlider(label: String, key: String, minVal: Int, maxVal: Int, suffix: String, fg: Int, sub: Int) {
        fun caption(value: Int): String {
            val display = if (key == "maw_glass_opacity") {
                GlassStyleEngine.tintPercent((value - minVal).toFloat() / (maxVal - minVal))
            } else value
            return "$display$suffix"
        }
        val cur = MawConfig.intValue(key).coerceIn(minVal, maxVal)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(6f), dp(4f), 0)
        }
        val tv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            setTextColor(fg)
        }
        val valTv = TextView(context).apply {
            text = caption(cur)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(sub)
        }
        header.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        header.addView(valTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))

        val slider = MawMd3SliderView(context).apply {
            setRangeAndValue(minVal, maxVal, cur)
            onValueChanged = { v, fromUser ->
                valTv.text = caption(v)
                if (fromUser) MawConfig.setInt(key, v)
            }
            onDragFinished = { v ->
                MawConfig.setInt(key, v)
                if (key != "maw_glass_opacity") MawGlass.invalidateCache()
                MawGlass.notifyStyleChanged()
                if (key == "maw_bass_volume") MawBassSounds.preview(MawBassSounds.Sound.CLICK)
            }
        }
        stepBody.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        stepBody.addView(slider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, 0f, 0f, 0f, 6f))
    }

    override fun onDetachedFromWindow() {
        removed = true
        stepAnimator?.removeAllListeners()
        stepAnimator?.cancel()
        stepAnimator = null
        super.onDetachedFromWindow()
    }

    private fun completeWizard() {
        if (removed) return
        removed = true
        stepAnimator?.removeAllListeners()
        stepAnimator?.cancel()
        stepAnimator = null
        MawBassSounds.play(MawBassSounds.Sound.OPEN)
        MawConfig.setBool("maw_onboarding_done", true)
        org.telegram.messenger.Utilities.globalQueue.postRunnable { MawConfig.saveNow() }
        val p = parent
        if (p is ViewGroup) p.removeView(this)
        onFinish?.invoke()
    }

    companion object {
        @Volatile
        private var shownThisSession = false

        @JvmStatic
        fun showIfNeeded(activity: Activity?) {
            if (activity == null || shownThisSession) return
            if (MawConfig.boolValue("maw_onboarding_done")) return
            val decor = activity.window?.decorView as? ViewGroup ?: return
            shownThisSession = true
            decor.post {
                try {
                    if (!MawConfig.boolValue("maw_onboarding_done")) {
                        val overlay = MawOnboardingOverlay(activity)
                        decor.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        overlay.bringToFront()
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }
}
