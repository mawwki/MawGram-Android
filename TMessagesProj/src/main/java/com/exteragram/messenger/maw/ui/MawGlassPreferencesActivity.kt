package com.exteragram.messenger.maw.ui

import com.exteragram.messenger.maw.MawSetupLinks

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.exteragram.messenger.maw.MawAvatarShapes
import com.exteragram.messenger.maw.MawAvatarFrames
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawMotion
import com.exteragram.messenger.maw.MawPalette
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Switch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1:1 port of Maw::Glass::BuildSettingsContent (Telegram/SourceFiles/extera/maw_glass.cpp lines 1052-1617).
 * Every toggle, slider, mode strip, swatch, and avatar shape applies live immediately.
 */
class MawGlassPreferencesActivity : BaseFragment() {

    private var previewCard: LiveGlassPreviewView? = null
    private var styleStrip: SpringSegmentStrip? = null
    private var swatchStrip: AccentSwatchStrip? = null
    private var animStrip: SpringSegmentStrip? = null
    private var shapeStrip: AvatarShapeStrip? = null
    private var bgShapeStrip: BackgroundShapeStrip? = null
    private var rootGlass: MawGlassRootFrame? = null
    private var rootScroll: ScrollView? = null
    private var accentHeaderLabel: TextView? = null

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        // the header follows the accent swatch picked on this very screen
        actionBar?.setBackgroundColor(MawGlassCards.headerColor())
    }

    override fun createView(context: Context): View {
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("Оформление")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setBackgroundColor(MawGlassCards.headerColor())
        actionBar.setCastShadows(false)
        actionBar.setTitleColor(barFg)
        actionBar.setItemsColor(barFg, false)
        // The bar lives inside the glass root, not above it: the backdrop has to start at the status bar, otherwise
        // the top strip stays a flat plate of the container colour and the wallpaper begins under it with a seam -
        // which is what flickered while the screen came in
        actionBar.setAddToContainer(false)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val glassRoot = MawGlassRootFrame(context)
        rootGlass = glassRoot
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        rootScroll = scroll

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(12f), dp(12f), dp(92f))
        }
        scroll.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        glassRoot.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        // the content scrolls under the bar, so the first card has to start below it
        val contentRoot = root
        actionBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val height = bottom - top
            if (height > 0 && (height != oldBottom - oldTop || top != oldTop)) {
                contentRoot.setPadding(dp(12f), height + dp(12f), dp(12f), dp(92f))
            }
        }
        glassRoot.addView(
            actionBar,
            LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP)
        )

        // 1. Live Glassmorphism / MD3E Preview Card (168dp exact PC height)
        val preview = LiveGlassPreviewView(context)
        previewCard = preview
        root.addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 168, 0f, 0f, 0f, 12f))

        // 2. Style
        val styleCard = createGroupedCard(context)
        addSectionHeader(styleCard, "Режим стиля")
        val sStrip = SpringSegmentStrip(
            context,
            arrayOf("Glass + MD3E", "MD3E", "baseMD3", "Telegram"),
            MawGlass.currentStyleMode()
        ) { idx ->
            val changed = idx != MawGlass.currentStyleMode()
            MawGlass.setStyleMode(idx)
            // Tab layout, sheet geometry and ActionBar blur factories are created with the fragment views.
            if (changed) parentLayout?.rebuildAllFragmentViews(false, false)
            refreshAllVisuals()
        }
        styleStrip = sStrip
        MawSetupLinks.bind(sStrip, "glass/style")
        styleCard.addView(sStrip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 12f, 4f, 12f, 12f))
        root.addView(styleCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 3. Accent Color Swatches card
        val accentCard = createGroupedCard(context)
        val hexInit = MawConfig.stringValue("maw_accent_color").ifEmpty { "#A6979C" }.uppercase()
        accentHeaderLabel = addSectionHeader(accentCard, "Акцентный цвет · $hexInit")
        val sw = AccentSwatchStrip(context, { hex ->
            MawConfig.setString("maw_accent_color", hex)
            MawGlass.syncMd3Palette()
            MawGlass.invalidateCache()
            MawGlass.notifyStyleChanged()
            refreshAllVisuals()
        }, {
            showCustomColorDialog(context)
        })
        swatchStrip = sw
        MawSetupLinks.bind(sw, "glass/accent")
        accentCard.addView(sw, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 46, 10f, 4f, 10f, 12f))
        root.addView(accentCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 4. Glass & Edge-to-Edge Toggles card
        val glassToggleCard = createGroupedCard(context)
        addSectionHeader(glassToggleCard, "Стекло и фон")
        addToggleRow(glassToggleCard, "Edge-to-Edge (прозрачные панели)", "maw_frameless") {
            refreshAllVisuals()
        }
        addToggleRow(glassToggleCard, "Единый атмосферный фон", "maw_glass_unified_bg") {
            refreshAllVisuals()
        }
        addToggleRow(glassToggleCard, "Фон в цвет акцента", "maw_bg_accent_tint") {
            refreshAllVisuals()
        }
        addToggleRow(glassToggleCard, "Контуры стеклянных панелей", "maw_glass_border") {
            refreshAllVisuals()
        }
        addSliderRow(glassToggleCard, "Размытие стекла", "maw_glass_blur", 0, 48, " px") {
            refreshAllVisuals()
        }
        addSliderRow(glassToggleCard, "Прозрачность панелей", "maw_glass_opacity", 15, 85, "%") {
            refreshAllVisuals()
        }
        addSliderRow(glassToggleCard, "Прозрачность пузырей", "maw_glass_bubble_opacity", 20, 95, "%") {
            refreshAllVisuals()
        }
        addSliderRow(glassToggleCard, "Радиус скругления", "maw_glass_radius", 8, 28, " px") {
            refreshAllVisuals()
        }
        root.addView(glassToggleCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 4b. Background card: pick the shape of the MD3 figures that spin on the backdrop (MD3E + unified glass)
        val bgCard = createGroupedCard(context)
        addSectionHeader(bgCard, "Фон")
        val bgStrip = BackgroundShapeStrip(context) { idx ->
            MawConfig.setInt("maw_bg_shape", idx)
            MawGlass.notifyStyleChanged()
            refreshAllVisuals()
        }
        bgShapeStrip = bgStrip
        MawSetupLinks.bind(bgStrip, "glass/shapes")
        bgCard.addView(bgStrip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 82, 0f, 2f, 0f, 4f))
        val bgHint = TextView(context).apply {
            text = "Форма фигур, которые вращаются на фоне чата, списка чатов и настроек. «Микс» — классический набор Material 3 Expressive."
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(16f), dp(2f), dp(16f), dp(10f))
        }
        bgCard.addView(bgHint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        root.addView(bgCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))
        // the selected cell is centred once the strip has been laid out
        bgStrip.post { bgStrip.centerOnSelected() }

        // 5. Global Animation Settings card (1:1 maw_glass.cpp lines 1366-1504)
        val animCard = createGroupedCard(context)
        addSectionHeader(animCard, "Анимации интерфейса")
        addToggleRow(animCard, "Включить анимации MawGram", "maw_anim_enabled") { on ->
            if (on && MawConfig.intValue("maw_anim_intensity") <= 0) {
                MawConfig.setInt("maw_anim_intensity", 2)
            }
            animStrip?.setSelectedIndex(MawGlass.animIntensity(), animated = true)
            refreshAllVisuals()
        }
        val aStrip = SpringSegmentStrip(
            context,
            arrayOf("Выкл", "Плавно", "Expressive"),
            MawGlass.animIntensity()
        ) { idx ->
            MawConfig.setBool("maw_anim_enabled", idx > 0)
            if (idx > 0) {
                MawConfig.setInt("maw_anim_intensity", idx)
            }
            refreshAllVisuals()
        }
        animStrip = aStrip
        MawSetupLinks.bind(aStrip, "glass/motion")
        animCard.addView(aStrip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 12f, 4f, 12f, 8f))
        addSliderRow(animCard, "Скорость анимаций", "maw_anim_speed", 50, 180, "%") {
            refreshAllVisuals()
        }
        addSliderRow(animCard, "Частота кадров анимаций", "maw_anim_fps", 30, 240, " FPS") {
            MawMotion.applyPreferredRefreshRate(parentActivity?.window)
            refreshAllVisuals()
        }
        addToggleRow(animCard, "Анимация запуска MawGram", "maw_anim_splash") {}
        // MawMotion читает оба ключа, но переключателей для них не было — они всегда оставались true
        addToggleRow(animCard, "Отклик на наведение", "maw_anim_hover") { refreshAllVisuals() }
        addToggleRow(animCard, "Анимация появления сообщений", "maw_anim_messages") { refreshAllVisuals() }
        root.addView(animCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 6. Avatar Shapes card (9 shapes + Rotate toggle)
        val avatarCard = createGroupedCard(context)
        addSectionHeader(avatarCard, "Форма аватарок")
        val avStrip = AvatarShapeStrip(context) { idx ->
            MawConfig.setInt("maw_avatar_shape", idx)
            MawGlass.notifyStyleChanged()
            refreshAllVisuals()
        }
        shapeStrip = avStrip
        MawSetupLinks.bind(avStrip, "glass/avatars")
        avatarCard.addView(avStrip, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 80, 8f, 4f, 8f, 8f))
        addToggleRow(avatarCard, "Вращение фигурных аватарок", "maw_avatar_rotate") {
            shapeStrip?.invalidate()
            MawGlass.notifyStyleChanged()
        }
        root.addView(avatarCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        MawSetupLinks.locate(this, glassRoot)
        fragmentView = glassRoot
        return glassRoot
    }

    private fun refreshAllVisuals() {
        MawGlass.syncMd3Palette()
        MawGlass.invalidateCache()
        val hex = MawConfig.stringValue("maw_accent_color").ifEmpty { "#A6979C" }.uppercase()
        accentHeaderLabel?.text = "Акцентный цвет · $hex"
        rootGlass?.invalidate()
        previewCard?.invalidate()
        styleStrip?.setSelectedIndex(MawGlass.currentStyleMode(), false)
        styleStrip?.invalidate()
        swatchStrip?.invalidate()
        animStrip?.invalidate()
        shapeStrip?.invalidate()
        bgShapeStrip?.invalidate()
    }

    private fun createGroupedCard(context: Context): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }
        card.background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
        return card
    }

    private fun addSectionHeader(parent: LinearLayout, title: String): TextView {
        val tv = TextView(parent.context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
            setPadding(dp(16f), dp(10f), dp(16f), dp(6f))
        }
        parent.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        return tv
    }

    private fun addToggleRow(parent: LinearLayout, title: String, key: String, onChanged: (Boolean) -> Unit) {
        val ctx = parent.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        }
        val tv = TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        val sw = MawMd3ToggleView(ctx).apply {
            setChecked(MawConfig.boolValue(key), false)
            onCheckedChanged = { next ->
                MawConfig.setBool(key, next)
                MawGlass.syncMd3Palette()
                MawGlass.invalidateCache()
                MawGlass.notifyStyleChanged()
                onChanged(next)
            }
        }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(sw, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        row.setOnClickListener { sw.toggle(true) }
        MawSetupLinks.bind(row, "glass/$key")
        parent.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
    }

    private fun addSliderRow(
        parent: LinearLayout,
        label: String,
        key: String,
        minVal: Int,
        maxVal: Int,
        suffix: String,
        onChanged: (Int) -> Unit
    ) {
        val ctx = parent.context
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(6f), dp(16f), dp(10f))
        }
        val current = MawConfig.intValue(key).coerceIn(minVal, maxVal)
        val header = TextView(ctx).apply {
            text = "$label: $current$suffix"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        val seek = MawMd3SliderView(ctx).apply {
            setRangeAndValue(minVal, maxVal, current)
            onValueChanged = { v, fromUser ->
                header.text = "$label: $v$suffix"
                if (fromUser) {
                    MawConfig.setInt(key, v)
                    onChanged(v)
                }
            }
            onDragFinished = {
                MawGlass.notifyStyleChanged()
            }
        }
        box.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 4f))
        box.addView(seek, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        MawSetupLinks.bind(box, "glass/$key")
        parent.addView(box, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
    }

    private fun showCustomColorDialog(context: Context) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText(MawConfig.stringValue("maw_accent_color").ifEmpty { "#A6979C" })
            hint = "#RRGGBB"
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        val hsvContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }
        val previewSwatch = View(context).apply {
            setBackgroundColor(MawGlass.accentColor())
        }
        hsvContainer.addView(previewSwatch, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 0f, 0f, 0f, 10f))

        val curHsv = FloatArray(3)
        Color.colorToHSV(MawGlass.accentColor(), curHsv)
        fun updateFromHsv() {
            val c = Color.HSVToColor(curHsv)
            previewSwatch.setBackgroundColor(c)
            input.setText(String.format("#%06X", 0xFFFFFF and c))
        }
        val hueBar = SeekBar(context).apply {
            max = 360
            progress = curHsv[0].roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { curHsv[0] = p.toFloat(); updateFromHsv() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val satBar = SeekBar(context).apply {
            max = 100
            progress = (curHsv[1] * 100).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { curHsv[1] = p / 100f; updateFromHsv() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        val valBar = SeekBar(context).apply {
            max = 100
            progress = (curHsv[2] * 100).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { curHsv[2] = p / 100f; updateFromHsv() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        hsvContainer.addView(hueBar)
        hsvContainer.addView(satBar)
        hsvContainer.addView(valBar)
        hsvContainer.addView(input)

        AlertDialog.Builder(context)
            .setTitle("Свой акцентный цвет")
            .setView(hsvContainer)
            .setPositiveButton("Применить") { _, _ ->
                val raw = input.text.toString().trim()
                val normalized = if (raw.startsWith("#")) raw else "#$raw"
                try {
                    val parsed = Color.parseColor(normalized)
                    val hex = String.format("#%06X", 0xFFFFFF and parsed)
                    MawConfig.setString("maw_accent_color", hex)
                    MawGlass.syncMd3Palette()
                    MawGlass.invalidateCache()
                    MawGlass.notifyStyleChanged()
                    refreshAllVisuals()
                } catch (_: IllegalArgumentException) {
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // --- Live Glassmorphism / MD3E Preview Card (1:1 maw_glass.cpp lines 1057-1155) ---
    private class LiveGlassPreviewView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        private val clipPath = Path()
        private val rectF = RectF()
        private val listR = RectF()
        private val chatR = RectF()
        private val pillR = RectF()
        private val avR = RectF()
        private val inB = RectF()
        private val outB = RectF()
        private val composeR = RectF()
        private val fabR = RectF()
        private val line1 = RectF()
        private val line2 = RectF()
        private val listBorder = RectF()
        private val topBlob = Path()
        private val bottomCookie = Path()
        private val halo = Path()
        private val cookie = Path()
        private var gradient: LinearGradient? = null
        private var gradientAccent = 0
        private var clipRadius = -1f

        override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
            val w = width.toFloat()
            val h = height.toFloat()
            val pad = dpf2(10f)
            val listW = w * 0.38f
            listR.set(pad, pad, pad + listW, h - pad)
            chatR.set(listR.right + pad, pad, w - pad, h - pad)
            pillR.set(listR.left + dp(6f), listR.top + dp(34f), listR.right - dp(6f), listR.top + dp(68f))
            avR.set(pillR.left + dp(7f), pillR.top + dp(6f), pillR.left + dp(29f), pillR.top + dp(28f))
            inB.set(chatR.left + dp(4f), chatR.top + dp(14f), chatR.left + dp(4f) + chatR.width() * 0.62f, chatR.top + dp(46f))
            outB.set(chatR.right - chatR.width() * 0.65f - dp(4f), chatR.top + dp(56f), chatR.right - dp(4f), chatR.top + dp(90f))
            composeR.set(chatR.left + dp(4f), chatR.bottom - dp(32f), chatR.right - dp(38f), chatR.bottom - dp(6f))
            fabR.set(composeR.right + dp(6f), composeR.top, composeR.right + dp(32f), composeR.bottom)
            line1.set(pillR.left + dp(35f), pillR.top + dp(10f), max(pillR.left + dp(45f), pillR.right - dp(13f)), pillR.top + dp(15f))
            line2.set(pillR.left + dp(35f), pillR.top + dp(20f), max(pillR.left + dp(42f), pillR.right - dp(27f)), pillR.top + dp(24f))
            listBorder.set(listR)
            listBorder.inset(0.5f, 0.5f)
            rectF.set(w - dpf2(78f), -dpf2(22f), w + dpf2(30f), dpf2(86f))
            MawAvatarShapes.organicBlobPath(rectF, 5, 0.16, 0.06, 18.0, topBlob)
            rectF.set(w - dp(48f), h - dp(46f), w + dp(6f), h + dp(8f))
            MawAvatarShapes.scallopedCookiePath(rectF, 10, 0.09, 10.0, bottomCookie)
            rectF.set(avR)
            rectF.offset(dpf2(1.5f), -dpf2(1.5f))
            MawAvatarShapes.scallopedCookiePath(rectF, 10, 0.11, 18.0, halo)
            MawAvatarShapes.scallopedCookiePath(avR, 10, 0.09, 0.0, cookie)
            rectF.set(0f, 0f, w, h)
            gradient = null
            clipRadius = -1f
        }

        private fun previewGradient(accent: Int, w: Float, h: Float): LinearGradient {
            if (gradient == null || gradientAccent != accent) {
                gradientAccent = accent
                gradient = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        MawGlass.blendColors(Color.rgb(46, 38, 54), accent, 0.35),
                        MawGlass.blendColors(Color.rgb(82, 66, 78), accent, 0.45),
                        MawGlass.blendColors(Color.rgb(34, 30, 42), accent, 0.25)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            return gradient!!
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val accent = MawGlass.accentColor()
            val dark = MawGlass.isDarkTheme()
            val md3e = MawGlass.md3ExpressiveMode()
            val pal = MawPalette.compute(accent, dark)
            val rad = dpf2((if (md3e) max(MawGlass.cornerRadius(), 20) else MawGlass.cornerRadius()).toFloat())

            if (clipRadius != rad) {
                clipRadius = rad
                clipPath.rewind()
                clipPath.addRoundRect(rectF, rad, rad, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clipPath)

            if (md3e) {
                paint.shader = null
                paint.color = pal.surface
                canvas.drawRect(rectF, paint)
                paint.color = MawGlass.withAlpha(pal.primaryContainer, if (dark) 150 else 170)
                canvas.drawPath(topBlob, paint)
                paint.color = MawGlass.withAlpha(pal.tertiaryContainer, if (dark) 140 else 165)
                canvas.drawPath(bottomCookie, paint)
            } else {
                paint.shader = previewGradient(accent, w, h)
                canvas.drawRect(rectF, paint)
                paint.shader = null
            }


            val panelAlpha = MawGlass.panelOpacity() / 100f
            val glassTint = MawGlass.withAlphaF(Color.rgb(28, 25, 34), panelAlpha)
            paint.color = if (md3e) pal.surfaceContainerLow else glassTint
            canvas.drawRoundRect(listR, rad * 0.75f, rad * 0.75f, paint)
            if (!md3e && MawGlass.borderEnabled()) {
                strokePaint.color = Color.argb(36, 255, 255, 255)
                canvas.drawRoundRect(listBorder, rad * 0.7f, rad * 0.7f, strokePaint)
            }

            // Active chat pill in preview
            MawGlass.paintGlassPill(canvas, pillR, if (md3e) dpf2(17f) else rad * 0.55f, accent, 1f, active = true, withBorder = true)

            if (md3e) {
                paint.color = MawGlass.withAlpha(pal.tertiary, 155)
                canvas.drawPath(halo, paint)
                paint.color = pal.primary
                canvas.drawPath(cookie, paint)
            } else {
                paint.color = accent
                canvas.drawPath(MawAvatarShapes.getFastAvatarPath(avR.left, avR.top, avR.right, avR.bottom, MawGlass.avatarShape(), false), paint)
            }

            paint.color = if (md3e) pal.onPrimaryContainer else Color.argb(210, 255, 255, 255)
            canvas.drawRoundRect(
                line1,
                dpf2(2.5f), dpf2(2.5f), paint
            )
            paint.color = MawGlass.withAlpha(if (md3e) pal.onPrimaryContainer else Color.WHITE, 125)
            canvas.drawRoundRect(
                line2,
                dpf2(2f), dpf2(2f), paint
            )

            // Incoming & outgoing bubbles
            MawGlass.paintGlassBubble(canvas, inB, dpf2(16f), dpf2(16f), dpf2(5f), dpf2(16f), outbg = false, selected = false, baseColor = Color.rgb(42, 40, 48))
            MawGlass.paintGlassBubble(canvas, outB, dpf2(16f), dpf2(16f), dpf2(16f), dpf2(5f), outbg = true, selected = false, baseColor = accent)

            // Floating compose pill + expressive squircle FAB
            paint.color = if (md3e) pal.surfaceContainerHigh else glassTint
            canvas.drawRoundRect(composeR, dpf2(13f), dpf2(13f), paint)
            paint.color = if (md3e) pal.primary else accent
            if (md3e) {
                canvas.drawRoundRect(fabR, dpf2(9f), dpf2(9f), paint)
            } else {
                canvas.drawOval(fabR, paint)
            }

            canvas.restore()
        }
    }

    // --- Spring-sliding segmented strip (4-way Style & 3-way Anim Intensity) ---
    private class SpringSegmentStrip(
        context: Context,
        private val labels: Array<String>,
        initialIdx: Int,
        private val onSelect: (Int) -> Unit
    ) : View(context) {
        private var selectedIdx = initialIdx.takeIf { it in labels.indices } ?: -1
        private var animPos = selectedIdx.toFloat()
        private var animator: ValueAnimator? = null
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = dpf2(12.5f)
        }
        private val rectF = RectF()

        fun setSelectedIndex(idx: Int, animated: Boolean) {
            val clamped = idx.takeIf { it in labels.indices } ?: -1
            if (selectedIdx == clamped) return
            selectedIdx = clamped
            animator?.cancel()
            if (animated && animPos >= 0f && clamped >= 0 && MawMotion.enabled()) {
                val from = animPos
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = MawMotion.duration(300L)
                    interpolator = MawMotion.spatialDefaultInterpolator()
                    addUpdateListener { va ->
                        val p = va.animatedValue as Float
                        animPos = from + (clamped - from) * p
                        invalidate()
                    }
                    start()
                }
            } else {
                animPos = clamped.toFloat()
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val accent = MawGlass.accentColor()
            val cellW = w / labels.size
            val r = dpf2(12f)

            for (i in labels.indices) {
                rectF.set(i * cellW + dpf2(2.5f), dpf2(2f), (i + 1) * cellW - dpf2(2.5f), h - dpf2(2f))
                MawGlass.paintGlassPill(canvas, rectF, r, accent, 0.30f, active = false, withBorder = false)
            }

            if (selectedIdx >= 0) {
                rectF.set(animPos * cellW + dpf2(2.5f), dpf2(2f), (animPos + 1f) * cellW - dpf2(2.5f), h - dpf2(2f))
                MawGlass.paintGlassPill(canvas, rectF, r, accent, 1f, active = true, withBorder = false)
            }

            val subFg = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
            val mainFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
            val fm = textPaint.fontMetrics
            val baseline = h * 0.5f - (fm.ascent + fm.descent) * 0.5f

            for (i in labels.indices) {
                val dist = (1f - abs(animPos - i)).coerceIn(0f, 1f)
                textPaint.color = MawMotion.lerpColor(subFg, mainFg, dist)
                textPaint.typeface = if (dist > 0.5f) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                canvas.drawText(labels[i], (i + 0.5f) * cellW, baseline, textPaint)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val idx = ((event.x / max(1f, width.toFloat())) * labels.size).toInt().coerceIn(0, labels.lastIndex)
                setSelectedIndex(idx, animated = true)
                onSelect(idx)
                return true
            }
            return true
        }
    }

    // --- 6 Preset Swatches + 7th Rainbow '+' Custom Picker ---
    private class AccentSwatchStrip(
        context: Context,
        private val onPresetClick: (String) -> Unit,
        private val onCustomClick: () -> Unit
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpf2(2.5f)
            color = Color.argb(235, 255, 255, 255)
        }
        private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpf2(1.8f)
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(240, 255, 255, 255)
        }

        private val colors = IntArray(MawGlass.ACCENT_PRESETS.size) { Color.parseColor(MawGlass.ACCENT_PRESETS[it].hex) }
        private var rainbow: SweepGradient? = null

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val cx = (colors.size + 0.5f) * (w.toFloat() / (colors.size + 1))
            val cy = h * 0.5f
            rainbow = SweepGradient(
                cx, cy,
                intArrayOf(
                    Color.rgb(255, 90, 95),
                    Color.rgb(255, 190, 80),
                    Color.rgb(120, 220, 140),
                    Color.rgb(90, 180, 255),
                    Color.rgb(180, 120, 255),
                    Color.rgb(255, 90, 95)
                ),
                null
            )
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val presets = MawGlass.ACCENT_PRESETS
            val curHex = MawConfig.stringValue("maw_accent_color")
            val total = presets.size + 1
            val cellW = w / total
            val cy = h * 0.5f
            var matched = false

            for (i in presets.indices) {
                val cx = (i + 0.5f) * cellW
                val sel = presets[i].hex.equals(curHex, ignoreCase = true)
                if (sel) matched = true
                val rad = dpf2(if (sel) 14f else 12f)
                fillPaint.shader = null
                fillPaint.color = colors[i]
                canvas.drawCircle(cx, cy, rad, fillPaint)
                if (sel) {
                    canvas.drawCircle(cx, cy, rad, ringPaint)
                }
            }

            // 7th rainbow '+' custom picker
            val cx = (presets.size + 0.5f) * cellW
            val sel = !matched
            val rad = dpf2(if (sel) 14f else 12f)
            fillPaint.shader = rainbow
            canvas.drawCircle(cx, cy, rad, fillPaint)
            fillPaint.shader = null
            if (sel) {
                canvas.drawCircle(cx, cy, rad, ringPaint)
                fillPaint.color = MawGlass.accentColor()
                canvas.drawCircle(cx, cy, dpf2(7f), fillPaint)
            }
            val pLen = dpf2(4f)
            canvas.drawLine(cx - pLen, cy, cx + pLen, cy, plusPaint)
            canvas.drawLine(cx, cy - pLen, cx, cy + pLen, plusPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val presets = MawGlass.ACCENT_PRESETS
                val total = presets.size + 1
                val idx = ((event.x / max(1f, width.toFloat())) * total).toInt().coerceIn(0, total - 1)
                if (idx < presets.size) {
                    onPresetClick(presets[idx].hex)
                } else {
                    onCustomClick()
                }
                return true
            }
            return true
        }
    }

    // --- 9-Shape Avatar Selector Strip (1:1 maw_glass.cpp lines 1550-1597) ---
    private class AvatarShapeStrip(
        context: Context,
        private val onSelect: (Int) -> Unit
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = dpf2(9.5f)
        }
        private val cellR = RectF()
        private val iconR = RectF()
        private val pill = RectF()

        override fun onDetachedFromWindow() {
            MawAvatarFrames.forget(this)
            super.onDetachedFromWindow()
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (isVisible) invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val count = 9
            val cellW = w / count
            val current = MawGlass.avatarShape()
            val rot = MawGlass.avatarRotate()
            val accent = MawGlass.accentColor()
            val subFg = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
            val mainFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)

            for (i in 0 until count) {
                cellR.set(i * cellW, 0f, (i + 1) * cellW, h)
                val sel = i == current
                if (sel) {
                    pill.set(cellR)
                    pill.inset(dpf2(1.5f), dp(2f).toFloat())
                    MawGlass.paintGlassPill(canvas, pill, dpf2(10f), accent, 1f, active = true, withBorder = true)
                }
                val iconSz = min(dpf2(26f), cellW - dp(6f))
                val cx = cellR.centerX()
                iconR.set(cx - iconSz * 0.5f, dpf2(10f), cx + iconSz * 0.5f, dpf2(10f) + iconSz)
                fillPaint.color = if (sel) accent else subFg
                canvas.drawPath(MawAvatarShapes.getFastAvatarPath(
                    iconR.left, iconR.top, iconR.right, iconR.bottom, i, rot && current > 0
                ), fillPaint)

                labelPaint.color = if (sel) mainFg else subFg
                canvas.drawText(MawAvatarShapes.SHAPE_NAMES_RU[i], cx, h - dp(12f), labelPaint)
            }
            if (rot && current > 0 && windowVisibility == View.VISIBLE) {
                MawAvatarFrames.request(this)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                val idx = ((event.x / max(1f, width.toFloat())) * 9).toInt().coerceIn(0, 8)
                onSelect(idx)
                invalidate()
                return true
            }
            return true
        }
    }

    // --- Horizontally scrollable background-figure shape selector (MawGram -> Оформление -> Фон) ---
    // Ten cells ("Микс" + the nine avatar shapes) do not fit on a phone screen, so the strip scrolls its own
    // content sideways: a plain View with its own scroll offset (and its own drag handling) instead of a
    // HorizontalScrollView. It reports itself as a horizontal scroller (canScrollHorizontally) so the app's
    // swipe-back gesture leaves drags that start on the strip alone.
    class BackgroundShapeStrip(
        context: Context,
        private val onSelect: (Int) -> Unit
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = dpf2(9.5f)
        }
        private val cellR = RectF()
        private val iconR = RectF()
        private val shapePath = Path()
        private val pill = RectF()
        private val labels = arrayOf(
            "Микс", "Круг", "Сквиркл", "Квадрат", "Печенька",
            "Клевер", "Вспышка", "Солнце", "Пятиуг.", "Шестиуг."
        )
        // The strip keeps the same side padding as the rest of the card (12dp) and always shows exactly five
        // cells; the cell width is derived from the real width, so Pixel and Xiaomi/Redmi screens with different
        // dp widths (and densities) lay out identically instead of clipping the first cell against the card edge.
        private val sideInset = dpf2(12f)
        private val visibleCells = 5f
        private val cellW: Float
            get() = ((width - sideInset * 2f) / visibleCells).coerceAtLeast(dpf2(44f))
        private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var scrollOffset = 0f
        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var dragging = false
        private var pendingCenter = false

        private val maxScroll: Float
            get() = (sideInset * 2f + cellW * labels.size - width).coerceAtLeast(0f)

        // ActionBarLayout.findScrollingChild() asks canScrollHorizontally(-1) to decide whether a horizontal drag
        // belongs to the view under the finger or to the swipe-back gesture; the strip always owns those drags.
        override fun canScrollHorizontally(direction: Int): Boolean = true

        /** Centres the cell of the currently selected shape (called once the strip has been laid out). */
        fun centerOnSelected() {
            if (width <= 0) {
                // not laid out yet: onSizeChanged will do it
                pendingCenter = true
                return
            }
            pendingCenter = false
            val target = sideInset + MawGlass.bgShape().coerceIn(0, labels.size - 1) * cellW + cellW * 0.5f - width * 0.5f
            scrollOffset = target.coerceIn(0f, maxScroll)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (pendingCenter) {
                centerOnSelected()
            } else {
                scrollOffset = scrollOffset.coerceIn(0f, maxScroll)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val current = MawGlass.bgShape().coerceIn(0, labels.size - 1)
            val accent = MawGlass.accentColor()
            val subFg = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
            val mainFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
            val t = (SystemClock.uptimeMillis() % 600000L) / 1000.0
            val spin = (t * 16.0) % 360.0

            canvas.save()
            canvas.clipRect(0f, 0f, w, h)
            canvas.translate(sideInset - scrollOffset, 0f)
            for (i in labels.indices) {
                cellR.set(i * cellW, 0f, (i + 1) * cellW, h)
                val screenLeft = cellR.left + sideInset - scrollOffset
                val screenRight = cellR.right + sideInset - scrollOffset
                if (screenRight < 0f || screenLeft > w) continue
                val sel = i == current
                if (sel) {
                    pill.set(cellR)
                    pill.inset(dpf2(3f), dp(2f).toFloat())
                    MawGlass.paintGlassPill(canvas, pill, dpf2(10f), accent, 1f, active = true, withBorder = true)
                }
                val iconSz = min(dpf2(26f), cellW - dp(8f))
                val cx = cellR.centerX()
                iconR.set(cx - iconSz * 0.5f, dpf2(11f), cx + iconSz * 0.5f, dpf2(11f) + iconSz)
                fillPaint.color = if (sel) accent else subFg
                if (i == 0) {
                    canvas.drawPath(MawAvatarShapes.organicBlobPath(iconR, 5, 0.16, 0.06, spin, shapePath), fillPaint)
                } else {
                    MawAvatarShapes.avatarShapePath(iconR, i - 1, false, shapePath)
                    if (i > 1) {
                        // the circle (i == 1) looks the same at any angle
                        canvas.save()
                        canvas.rotate(spin.toFloat(), cx, iconR.centerY())
                        canvas.drawPath(shapePath, fillPaint)
                        canvas.restore()
                    } else {
                        canvas.drawPath(shapePath, fillPaint)
                    }
                }
                labelPaint.color = if (sel) mainFg else subFg
                canvas.drawText(labels[i], cx, h - dp(12f), labelPaint)
            }
            canvas.restore()
            if (MawMotion.enabled() && windowVisibility == View.VISIBLE) {
                postInvalidateDelayed(33L)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    lastX = event.x
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        dragging = true
                        // the drag belongs to the strip now: keep the page's swipe-back and vertical scroll out
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        scrollOffset = (scrollOffset - (event.x - lastX)).coerceIn(0f, maxScroll)
                        invalidate()
                    }
                    lastX = event.x
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        val idx = ((event.x + scrollOffset - sideInset) / cellW).toInt().coerceIn(0, labels.size - 1)
                        onSelect(idx)
                        invalidate()
                    }
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return true
        }
    }
}
