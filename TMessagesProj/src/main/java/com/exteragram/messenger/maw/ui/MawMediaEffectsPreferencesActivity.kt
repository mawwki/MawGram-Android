package com.exteragram.messenger.maw.ui

import com.exteragram.messenger.maw.MawSetupLinks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawLiveWallpapers
import com.exteragram.messenger.maw.MawTypingAnimHelper
import com.exteragram.messenger.maw.MawVideoBgView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.FileLog
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Full settings UI for Stage 4 media & visual effects:
 * - 21 Live MP4 Video Wallpapers + Custom Local Video File Picker + Direct Video URL Downloader + 10 VideoBg params
 * - Typing & Erase Animation (6 styles, 5 colors, Smooth Caret, live test box)
 * - Bass UI Sounds (volume + 6 per-action toggles with instant preview)
 * - Cats on Composer (all 13 Komaru settings)
 */
class MawMediaEffectsPreferencesActivity(private val section: Int = FUN) : BaseFragment() {
    companion object {
        private const val REQ_PICK_VIDEO = 49217
        const val FUN = 0
        const val WALLPAPERS = 1
        const val TYPING = 2
        @JvmStatic fun sectionForRoute(key: String): Int = when {
            key.startsWith("maw_video_") || key.startsWith("video-") || key.startsWith("wallpaper-") -> WALLPAPERS
            key.startsWith("maw_typing_") -> TYPING
            else -> FUN
        }
    }

    private var customVideoStatusTv: TextView? = null

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        MawGlassCards.applyHeader(actionBar)
    }

    override fun createView(context: Context): View {
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle(org.telegram.messenger.LocaleController.getString(when (section) {
            WALLPAPERS -> R.string.MawVideoWallpapers
            TYPING -> R.string.MawPrefInputLive
            else -> R.string.MawEffects
        }))
        actionBar.setAllowOverlayTitle(true)
        MawGlassCards.applyHeader(actionBar)
        // the white divider the container draws under the bar would cut a pale line through the accent header
        actionBar.setCastShadows(false)
        actionBar.setTitleColor(barFg)
        actionBar.setItemsColor(barFg, false)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val glassRoot = MawGlassRootFrame(context)
        val scroll = MawSettingsScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(12f), dp(12f), dp(92f))
        }
        scroll.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        glassRoot.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        if (section == WALLPAPERS) {
        // === 1. Live Video Wallpapers (21 MP4 + Custom File + URL + tuning) ===
        val videoCard = createCard(context)
        addHeader(videoCard, "Живые видео-обои (21 MP4 + свои)")
        addToggle(videoCard, "Включить видео-обои", "maw_video_bg_enabled") {}
        addWallpaperGallery(videoCard)
        addCustomVideoButtons(videoCard)
        addSlider(videoCard, "Затемнение видео", "maw_video_bg_dim", 0, 90, "%")
        addSlider(videoCard, "Размытие видео", "maw_video_bg_blur", 0, 48, " px")
        addSlider(videoCard, "Скорость воспроизведения", "maw_video_bg_speed", 25, 250, "%")
        addSlider(videoCard, "Масштаб (Zoom)", "maw_video_bg_zoom", 80, 200, "%")
        addSlider(videoCard, "Оттенок акцента (Tint)", "maw_video_bg_tint", 0, 80, "%")
        addSlider(videoCard, "Насыщенность", "maw_video_bg_saturation", 0, 200, "%")
        addChips(videoCard, "Режим заполнения", "maw_video_bg_fit", arrayOf("Cover", "Contain", "Stretch"))
        addToggle(videoCard, "Отразить по горизонтали", "maw_video_bg_flip") {}
        addToggle(videoCard, "Пауза в фоне (экономия батареи)", "maw_video_bg_pause_inactive") {}
        root.addView(videoCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        }
        if (section == TYPING) {
        // === 2. Typing & Erase Animation ===
        val typingCard = createCard(context)
        addHeader(typingCard, "Анимация печати и стирания")
        addToggle(typingCard, "Включить анимацию ввода", "maw_typing_anim") {}
        addToggle(typingCard, "Анимация стирания (Backspace)", "maw_typing_erase_anim") {}
        addToggle(typingCard, "Плавный скользящий курсор", "maw_typing_smooth_caret") {}
        addChips(typingCard, "Стиль эффекта", "maw_typing_style", MawTypingAnimHelper.STYLE_NAMES)
        addChips(typingCard, "Цветовой режим", "maw_typing_color_mode", MawTypingAnimHelper.COLOR_NAMES)
        addSlider(typingCard, "Скорость", "maw_typing_speed", 25, 250, "%")
        addSlider(typingCard, "Интенсивность", "maw_typing_intensity", 25, 250, "%")
        addSlider(typingCard, "Размер эффекта", "maw_typing_size", 50, 200, "%")

        // Live test EditText with MawTypingAnimHelper attached!
        val testBox = object : EditText(context) {
            private val animHelper = MawTypingAnimHelper(this)
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                animHelper.attach()
            }
            override fun onDetachedFromWindow() {
                animHelper.detach()
                super.onDetachedFromWindow()
            }
            override fun onSelectionChanged(selStart: Int, selEnd: Int) {
                super.onSelectionChanged(selStart, selEnd)
                animHelper?.onSelectionChanged()
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                animHelper?.onDraw(canvas)
            }
        }.apply {
            hint = "Попробуйте напечатать здесь..."
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText))
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = if (MawGlass.enabled()) MawGlassCards.panelDrawable(14f, sampleWallpaper = false)
            else GradientDrawable().apply {
                cornerRadius = dpf2(14f)
                setColor(Theme.getColor(Theme.key_windowBackgroundGray))
            }
        }
        typingCard.addView(testBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16f, 6f, 16f, 12f))
        root.addView(typingCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        }
        if (section == FUN) {
        // === 3. Bass UI Sounds ===
        val bassCard = createCard(context)
        addHeader(bassCard, "Басовые звуки интерфейса")
        addToggle(bassCard, "Включить басовые UI-звуки", "maw_bass_sounds") { on ->
            if (on) MawBassSounds.preview(MawBassSounds.Sound.SWITCH)
        }
        addSlider(bassCard, "Громкость", "maw_bass_volume", 0, 100, "%")
        addToggle(bassCard, "Звук нажатий", "maw_bass_sound_click") { if (it) MawBassSounds.preview(MawBassSounds.Sound.CLICK) }
        addToggle(bassCard, "Звук отправки сообщения", "maw_bass_sound_send") { if (it) MawBassSounds.preview(MawBassSounds.Sound.SEND) }
        addToggle(bassCard, "Звук переключателей", "maw_bass_sound_switch") { if (it) MawBassSounds.preview(MawBassSounds.Sound.SWITCH) }
        addToggle(bassCard, "Звук открытия экрана", "maw_bass_sound_open") { if (it) MawBassSounds.preview(MawBassSounds.Sound.OPEN) }
        root.addView(bassCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // === 4. Cats on Composer (Комару) ===
        val catsCard = createCard(context)
        addHeader(catsCard, "Котики Комару на поле ввода")
        addToggle(catsCard, "Включить котиков на поле ввода", "cats_enabled") {}
        addToggle(catsCard, "Пинг-понг с котами (зажать кота на 5 секунд)", "cats_pingpong") {}
        addChips(catsCard, "Скин котиков", "cats_skin", arrayOf("Пухлый", "Круглый", "Сидит", "Микс"))
        addSlider(catsCard, "Количество", "cats_count", 1, 12, "")
        addSlider(catsCard, "Размер", "cats_size", 60, 260, "%")
        addSlider(catsCard, "Скорость", "cats_speed", 25, 250, "%")
        addSlider(catsCard, "Высота прыжка", "cats_jump_height", 30, 250, "%")
        addSlider(catsCard, "Шанс прыжка", "cats_jump_chance", 0, 250, "%")
        addSlider(catsCard, "Амплитуда волны", "cats_wave_amp", 0, 250, "%")
        addSlider(catsCard, "Прозрачность", "cats_opacity", 15, 100, "%")
        addChips(catsCard, "Направление", "cats_direction", arrayOf("Свободно", "Влево", "Вправо"))
        addToggle(catsCard, "Сценки между котиками (Duo/Leap)", "cats_scenes") {}
        addToggle(catsCard, "Интеракции (тап, гладить, рыбка)", "cats_interactions") {}
        addChips(catsCard, "Где показывать", "cats_scope", arrayOf("Везде", "Личные", "Группы/Каналы"))
        root.addView(catsCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        }

        MawSetupLinks.locate(this, glassRoot)
        fragmentView = glassRoot
        return glassRoot
    }

    private fun addCustomVideoButtons(parent: LinearLayout) {
        val ctx = parent.context
        val accent = MawGlass.accentColor()
        val dark = MawGlass.isDarkTheme()

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(4f))
        }

        fun makeActionBtn(iconRes: Int, label: String, primary: Boolean, onClick: () -> Unit): LinearLayout {
            val fg = if (primary && !MawGlass.enabled()) Color.WHITE else Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
                background = if (MawGlass.enabled()) {
                    MawGlassCards.panelDrawable(14f, if (primary) accent else 0, sampleWallpaper = false)
                } else GradientDrawable().apply {
                    cornerRadius = dpf2(14f)
                    if (primary) {
                        setColor(MawGlass.blendColors(accent, if (dark) Color.rgb(36, 30, 48) else accent, 0.20))
                    } else {
                        setColor(if (dark) Color.argb(48, 255, 255, 255) else Color.argb(28, 0, 0, 0))
                        setStroke(1, MawGlass.glassBorderColor(dark, false))
                    }
                }
                val icon = ImageView(ctx).apply {
                    setImageResource(iconRes)
                    colorFilter = PorterDuffColorFilter(fg, PorterDuff.Mode.SRC_IN)
                }
                val tv = TextView(ctx).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(fg)
                    setPadding(dp(8f), 0, 0, 0)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                addView(icon, LayoutHelper.createLinear(18, 18))
                addView(tv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    onClick()
                }
            }
        }

        val pickFileBtn = makeActionBtn(R.drawable.maw_ic_folder_open, "Своё видео (файл)", true) {
            try {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/*"
                }
                startActivityForResult(intent, REQ_PICK_VIDEO)
            } catch (_: Throwable) {
                try {
                    val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                        type = "video/*"
                    }
                    startActivityForResult(fallback, REQ_PICK_VIDEO)
                } catch (e: Throwable) {
                    FileLog.e("MawPickVideo", e)
                    Toast.makeText(ctx, "Не удалось открыть выбор файла", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val urlBtn = makeActionBtn(R.drawable.maw_ic_link, "По ссылке (URL)", false) {
            showVideoUrlDialog(ctx)
        }

        val lp1 = LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f).apply { rightMargin = dp(4f) }
        val lp2 = LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f).apply { leftMargin = dp(4f) }
        MawSetupLinks.bind(pickFileBtn, "effects/video-file")
        MawSetupLinks.bind(urlBtn, "effects/video-url")
        row.addView(pickFileBtn, lp1)
        row.addView(urlBtn, lp2)
        parent.addView(row)

        val status = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(16f), dp(2f), dp(16f), dp(6f))
        }
        customVideoStatusTv = status
        updateCustomVideoStatus()
        parent.addView(status)
    }

    private fun updateCustomVideoStatus() {
        val tv = customVideoStatusTv ?: return
        val path = MawConfig.stringValue("maw_video_bg_path").trim()
        val preset = MawConfig.intValue("maw_live_wallpaper")
        tv.text = when {
            path.isNotEmpty() && File(path).exists() && preset == 0 ->
                "Текущий файл: ${File(path).name}"
            preset in 1..MawLiveWallpapers.COUNT ->
                "Текущий пресет: ${MawLiveWallpapers.ITEMS.firstOrNull { it.index == preset }?.name ?: "#$preset"}"
            else ->
                "Можно выбрать любой .mp4 / .webm с устройства или по прямой ссылке"
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResultFragment(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_VIDEO && resultCode == Activity.RESULT_OK) {
            val uri: Uri = data?.data ?: return
            val ctx = parentActivity ?: context ?: return
            Toast.makeText(ctx, "Импорт видео-обоев...", Toast.LENGTH_SHORT).show()
            Utilities.globalQueue.postRunnable {
                try {
                    val dest = File(ctx.filesDir, "maw_custom_video_bg_${System.currentTimeMillis()}.mp4")
                    // Clean up old custom video files so storage doesn't grow
                    ctx.filesDir.listFiles()?.forEach { f ->
                        if (f.name.startsWith("maw_custom_video_bg_") && f.name != dest.name) {
                            try { f.delete() } catch (_: Throwable) {}
                        }
                    }
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dest).use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                            }
                            output.flush()
                        }
                    } ?: throw IllegalStateException("Cannot open input stream")

                    if (dest.length() <= 1024L) {
                        dest.delete()
                        throw IllegalStateException("File is empty")
                    }

                    AndroidUtilities.runOnUIThread {
                        applyCustomVideoPath(ctx, dest.absolutePath, "Свои видео-обои применены!")
                    }
                } catch (e: Throwable) {
                    FileLog.e("MawImportVideo", e)
                    AndroidUtilities.runOnUIThread {
                        Toast.makeText(ctx, "Ошибка импорта видео: ${e.message ?: "неверный формат"}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun showVideoUrlDialog(ctx: Context) {
        val edit = EditText(ctx).apply {
            hint = "https://example.com/wallpaper.mp4"
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        AlertDialog.Builder(ctx)
            .setTitle("Видео-обои по ссылке (URL)")
            .setMessage("Вставьте прямую ссылку на .mp4 или .webm файл:")
            .setView(edit)
            .setPositiveButton("Загрузить") { _, _ ->
                val urlStr = edit.text.toString().trim()
                if (!urlStr.startsWith("http://", ignoreCase = true) && !urlStr.startsWith("https://", ignoreCase = true)) {
                    Toast.makeText(ctx, "Введите корректную http/https ссылку", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                downloadVideoFromUrl(ctx, urlStr)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun downloadVideoFromUrl(ctx: Context, urlStr: String) {
        Toast.makeText(ctx, "Загрузка видео по ссылке...", Toast.LENGTH_SHORT).show()
        Utilities.globalQueue.postRunnable {
            var conn: HttpURLConnection? = null
            try {
                var currentUrl = urlStr
                var redirects = 0
                while (redirects < 5) {
                    conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "MawGram-Android/1.0")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        redirects++
                        continue
                    }
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code")
                    }
                    break
                }
                val finalConn = conn ?: throw IllegalStateException("No connection")
                val dest = File(ctx.filesDir, "maw_url_video_bg_${System.currentTimeMillis()}.mp4")
                ctx.filesDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("maw_url_video_bg_") && f.name != dest.name) {
                        try { f.delete() } catch (_: Throwable) {}
                    }
                }
                finalConn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        val buf = ByteArray(32 * 1024)
                        var total = 0L
                        val maxBytes = 120L * 1024L * 1024L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) throw IllegalStateException("Файл больше 120 МБ")
                            output.write(buf, 0, read)
                        }
                        output.flush()
                    }
                }
                if (dest.length() <= 1024L) {
                    dest.delete()
                    throw IllegalStateException("Пустой файл")
                }
                AndroidUtilities.runOnUIThread {
                    applyCustomVideoPath(ctx, dest.absolutePath, "Видео-обои по ссылке применены!")
                }
            } catch (e: Throwable) {
                FileLog.e("MawDownloadVideoUrl", e)
                AndroidUtilities.runOnUIThread {
                    Toast.makeText(ctx, "Ошибка загрузки: ${e.message ?: "проверьте ссылку"}", Toast.LENGTH_LONG).show()
                }
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }
    }

    private fun applyCustomVideoPath(ctx: Context, absolutePath: String, successMsg: String) {
        MawConfig.setInt("maw_live_wallpaper", 0)
        MawConfig.setString("maw_video_bg_path", absolutePath)
        MawConfig.setBool("maw_video_bg_enabled", true)
        MawVideoBgView.invalidateCachedFrame()
        MawGlass.invalidateCache()
        MawGlass.notifyStyleChanged()
        updateCustomVideoStatus()
        Toast.makeText(ctx, successMsg, Toast.LENGTH_SHORT).show()
    }

    private fun addWallpaperGallery(parent: LinearLayout) {
        val ctx = parent.context
        val hsv = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14f), dp(6f), dp(14f), dp(10f))
        }
        hsv.addView(row)

        val currentPreset = MawConfig.intValue("maw_live_wallpaper")
        for (item in MawLiveWallpapers.ITEMS) {
            val tile = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dpf2(14f)
                    setColor(Theme.getColor(Theme.key_windowBackgroundGray))
                    if (currentPreset == item.index) {
                        setStroke(dp(2f), MawGlass.accentColor())
                    }
                }
            }
            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val bmp = MawLiveWallpapers.getThumbnail(item.index) {
                MawLiveWallpapers.getThumbnail(item.index, null)?.let { img.setImageBitmap(it) }
            }
            if (bmp != null) img.setImageBitmap(bmp)
            tile.addView(img, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

            val label = TextView(ctx).apply {
                text = item.name
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f)
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(4f), dp(3f), dp(4f), dp(3f))
                setBackgroundColor(Color.argb(145, 0, 0, 0))
            }
            tile.addView(label, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM))

            tile.setOnClickListener {
                Toast.makeText(ctx, "Загрузка «${item.name}»...", Toast.LENGTH_SHORT).show()
                MawConfig.setInt("maw_live_wallpaper", item.index)
                MawConfig.setBool("maw_video_bg_enabled", true)
                MawLiveWallpapers.downloadVideo(item.index) { path ->
                    if (!path.isNullOrEmpty()) {
                        MawConfig.setString("maw_video_bg_path", path)
                        MawVideoBgView.invalidateCachedFrame()
                        MawGlass.invalidateCache()
                        updateCustomVideoStatus()
                        Toast.makeText(ctx, "Обои «${item.name}» применены!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(ctx, "Не удалось загрузить видео", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            MawSetupLinks.bind(tile, "effects/wallpaper-${item.index}")
            row.addView(tile, LayoutHelper.createLinear(96, 134, 0f, 0f, 8f, 0f))
        }
        parent.addView(hsv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
    }

    private fun createCard(context: Context): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
            background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
        }
    }

    private fun addHeader(parent: LinearLayout, title: String) {
        val tv = TextView(parent.context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
            setPadding(dp(16f), dp(10f), dp(16f), dp(6f))
        }
        parent.addView(tv)
    }

    private fun addToggle(parent: LinearLayout, title: String, key: String, onChanged: (Boolean) -> Unit) {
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
                onChanged(next)
            }
        }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(sw, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        MawSetupLinks.bind(row, "effects/$key")
        row.setOnClickListener { sw.toggle(true) }
        parent.addView(row)
    }

    private fun addSlider(parent: LinearLayout, title: String, key: String, minVal: Int, maxVal: Int, suffix: String) {
        val ctx = parent.context
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(6f), dp(16f), dp(8f))
        }
        val cur = MawConfig.intValue(key).coerceIn(minVal, maxVal)
        val header = TextView(ctx).apply {
            text = "$title: $cur$suffix"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        val seek = MawMd3SliderView(ctx).apply {
            setRangeAndValue(minVal, maxVal, cur)
            onValueChanged = { v, fromUser ->
                header.text = "$title: $v$suffix"
                if (fromUser) MawConfig.setInt(key, v)
            }
        }
        box.addView(header)
        box.addView(seek)
        MawSetupLinks.bind(box, "effects/$key")
        parent.addView(box)
    }

    private fun addChips(parent: LinearLayout, title: String, key: String, labels: Array<String>) {
        val ctx = parent.context
        val tv = TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(16f), dp(6f), dp(16f), dp(4f))
        }
        parent.addView(tv)
        val hsv = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14f), dp(2f), dp(14f), dp(8f))
        }
        hsv.addView(row)
        val views = mutableListOf<TextView>()
        fun updateHighlight(sel: Int) {
            for (i in views.indices) {
                val active = i == sel
                views[i].background = if (MawGlass.enabled()) {
                    MawGlassCards.panelDrawable(14f, if (active) MawGlass.accentColor() else 0, sampleWallpaper = false)
                } else GradientDrawable().apply {
                    cornerRadius = dpf2(14f)
                    setColor(if (active) MawGlass.accentColor() else Theme.getColor(Theme.key_windowBackgroundGray))
                }
                views[i].setTextColor(if (active && !MawGlass.enabled()) Color.WHITE else Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            }
        }
        for (i in labels.indices) {
            val chip = TextView(ctx).apply {
                text = labels[i]
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
                setOnClickListener {
                    MawConfig.setInt(key, i)
                    updateHighlight(i)
                }
            }
            views.add(chip)
            MawSetupLinks.bind(chip, "effects/$key")
            row.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 6f, 0f))
        }
        updateHighlight(MawConfig.intValue(key).coerceIn(0, labels.lastIndex))
        MawSetupLinks.bind(hsv, "effects/$key")
        parent.addView(hsv)
    }


}
