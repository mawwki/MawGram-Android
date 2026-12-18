package com.exteragram.messenger.maw.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.*
import com.exteragram.messenger.plugins.ui.PluginsActivity
import com.exteragram.messenger.preferences.GeneralPreferencesActivity
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.ProxyListActivity

/**
 * 1:1 port of Desktop MawGram "Настройки MawGram" 2x4 Glass Grid Hub (Screenshot 4)!
 * Unified blurred glass background, MawGram squircle logo, version badge, live search pill,
 * 8 translucent glass category tiles in a 2-column grid + full-width "Другое" tile.
 */
class MawMainPreferencesActivity : BaseFragment() {

    private data class TileDef(
        val iconRes: Int,
        val title: String,
        val subtitle: String,
        val keywords: String,
        val action: () -> Unit
    )

    private lateinit var gridContainer: LinearLayout
    private lateinit var otherRow: View
    private lateinit var supportRow: View
    private lateinit var allTiles: List<TileDef>

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        // the header follows the accent: re-tint it on accent / theme changes, also while this screen is covered
        actionBar?.setBackgroundColor(MawGlassCards.headerColor())
    }

    override fun createView(context: Context): View {
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("Настройки MawGram")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setBackgroundColor(MawGlassCards.headerColor())
        // the white divider the container draws under the bar would cut a pale line through the accent header
        actionBar.setCastShadows(false)
        actionBar.setTitleColor(barFg)
        actionBar.setItemsColor(barFg, false)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val rootFrame = MawGlassRootFrame(context)
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(88f))
        }
        scroll.addView(col, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        rootFrame.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        // Centered MawGram squircle logo + Title + Version (Screenshot 4!)
        val logoWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8f), 0, dp(14f))
        }
        val logo = ImageView(context).apply {
            setImageResource(R.drawable.mawgram_logo_256)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, dpf2(20f))
                }
            }
            setOnClickListener {
                MawBassSounds.play(MawBassSounds.Sound.OPEN)
                parentActivity?.let { MawUpdater.showUpdateDialog(it) }
            }
        }
        val titleTv = TextView(context).apply {
            text = "MawGram"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val verTv = TextView(context).apply {
            text = "${MawUpdater.currentTag()} · Android ${BuildConfig.VERSION_NAME}"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
        }
        logoWrap.addView(logo, LayoutHelper.createLinear(76, 76))
        logoWrap.addView(titleTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        logoWrap.addView(verTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        col.addView(logoWrap, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        // Glass pill Search Bar (Screenshot 4!)
        val searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MawGlassCards.searchPillDrawable()
            setPadding(dp(14f), dp(2f), dp(14f), dp(2f))
        }
        val searchIcon = ImageView(context).apply {
            setImageResource(R.drawable.msg_search)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), PorterDuff.Mode.SRC_IN)
        }
        val searchEdit = EditText(context).apply {
            hint = "Поиск"
            background = null
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(10f), dp(10f), dp(6f), dp(10f))
        }
        searchBox.addView(searchIcon, LayoutHelper.createLinear(20, 20))
        searchBox.addView(searchEdit, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        col.addView(searchBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 0f, 0f, 0f, 14f))

        allTiles = listOf(
            TileDef(
                R.drawable.msg_theme,
                "Оформление",
                "Стиль, акцент, стекло, обои, аватарки",
                "оформление стиль glass md3e акцент цвет обои анимации fps аватар"
            ) { presentFragment(MawGlassPreferencesActivity()) },
            TileDef(
                R.drawable.maw_ic_palette,
                "Кастомайз",
                "Фигуры фона, свои градиенты и цвета",
                "кастом кастомайз фон фигуры градиент цвета customize background gradient"
            ) { presentFragment(MawCustomizationPreferencesActivity()) },
            TileDef(
                R.drawable.msg_discussion,
                "Сообщения",
                "Ввод, AyuGram, удалённые, история",
                "сообщения ayugram ghost удаленные история редактирований печать typing ttl"
            ) { presentFragment(MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_MESSAGES)) },
            TileDef(
                R.drawable.msg_translate,
                "Перевод",
                "Сервис, язык, весь чат",
                "перевод translate язык сервис"
            ) { presentFragment(GeneralPreferencesActivity()) },
            TileDef(
                R.drawable.msg_secret,
                "Приватность",
                "Призрак, стример, защита, радар",
                "приватность streamer стример ghost призрак paste guard link hint radar радар"
            ) { presentFragment(MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_PRIVACY)) },
            TileDef(
                R.drawable.msg_speed,
                "Сеть",
                "Прокси, загрузки, запуск",
                "сеть proxy прокси ускорение boost загрузка запуск старт fast start warm производительность dex память"
            ) { presentFragment(MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_NETWORK)) },
            TileDef(
                R.drawable.msg_plugins,
                "Плагины",
                "Плагины Python, движок, проверка",
                "плагины plugins python движок"
            ) { presentFragment(PluginsActivity()) },
            TileDef(
                R.drawable.msg_download,
                "Обновления",
                "GitHub APK, синхронизация, пресеты",
                "обновления update github синхронизация sync пресеты presets"
            ) { presentFragment(MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_UPDATES)) },
            TileDef(
                R.drawable.msg_reactions2,
                "Смешнявки",
                "Коты Комару, басовые звуки, 3D",
                "смешнявки коты котики комару звуки bass сплеш онбординг 3d"
            ) { presentFragment(MawMediaEffectsPreferencesActivity()) }
        )

        gridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(gridContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        // Bottom full-width "★ Другое" tile (Screenshot 4!)
        otherRow = buildOtherRow(context)
        col.addView(otherRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 3f, 0f, 0f))

        // Support bot button: opens the chat with @MawGram_bot
        supportRow = buildSupportRow(context)
        col.addView(supportRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 6f, 0f, 0f))

        rebuildGrid(context, "")

        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                rebuildGrid(context, s?.toString()?.trim()?.lowercase() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        fragmentView = rootFrame
        return rootFrame
    }

    private fun rebuildGrid(context: Context, query: String) {
        gridContainer.removeAllViews()
        val filtered = if (query.isEmpty()) allTiles else allTiles.filter {
            it.title.lowercase().contains(query) ||
                it.subtitle.lowercase().contains(query) ||
                it.keywords.contains(query)
        }
        val rows = (filtered.size + 1) / 2
        val outerR = dpf2(18f)
        val innerR = dpf2(4f)

        for (r in 0 until rows) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (c in 0 until 2) {
                val idx = r * 2 + c
                if (idx >= filtered.size) {
                    rowLayout.addView(View(context), LayoutHelper.createLinear(0, 1, 1f))
                    continue
                }
                val tile = filtered[idx]
                val isTop = r == 0
                val isLeft = c == 0
                val tl = if (isTop && isLeft) outerR else innerR
                val tr = if (isTop && !isLeft) outerR else innerR
                val br = innerR
                val bl = innerR
                val card = buildTileView(context, tile, floatArrayOf(tl, tl, tr, tr, br, br, bl, bl))
                val lp = LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f)
                if (c == 0) lp.rightMargin = dp(2f) else lp.leftMargin = dp(2f)
                rowLayout.addView(card, lp)
            }
            val rowLp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT)
            if (r > 0) rowLp.topMargin = dp(4f)
            gridContainer.addView(rowLayout, rowLp)
        }
        otherRow.visibility = if (query.isEmpty() || "другое litegram кнопки шапка мастер".contains(query)) View.VISIBLE else View.GONE
        supportRow.visibility = if (query.isEmpty() || "поддержка бот support bot mawgram_bot".contains(query)) View.VISIBLE else View.GONE
    }

    private fun buildTileView(context: Context, tile: TileDef, radii: FloatArray): View {
        val dark = MawGlass.isDarkTheme()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(14f), dp(10f), dp(14f))
            background = GradientDrawable().apply {
                cornerRadii = radii
                setColor(MawGlassCards.cardFillColor())
                if (MawGlass.borderEnabled()) setStroke(1, MawGlass.glassBorderColor(dark, false))
            }
            setOnClickListener {
                MawBassSounds.play(MawBassSounds.Sound.CLICK)
                tile.action()
            }
        }
        val iconBg = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dpf2(12f)
                setColor(if (dark) Color.argb(60, 255, 255, 255) else Color.argb(30, 0, 0, 0))
            }
        }
        val iv = ImageView(context).apply {
            setImageResource(tile.iconRes)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), PorterDuff.Mode.SRC_IN)
        }
        iconBg.addView(iv, LayoutHelper.createLinear(20, 20))

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, 0, 0)
        }
        val t1 = TextView(context).apply {
            text = tile.title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            maxLines = 1
        }
        val t2 = TextView(context).apply {
            text = tile.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            maxLines = 2
        }
        texts.addView(t1)
        texts.addView(t2)

        box.addView(iconBg, LayoutHelper.createLinear(40, 40))
        box.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        return box
    }

    private fun buildOtherRow(context: Context): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = MawGlassCards.groupedDrawable(MawGlassCards.POS_BOTTOM)
            setOnClickListener {
                MawBassSounds.play(MawBassSounds.Sound.CLICK)
                presentFragment(MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_OTHER))
            }
        }
        val iv = ImageView(context).apply {
            setImageResource(R.drawable.msg_fave)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText), PorterDuff.Mode.SRC_IN)
        }
        val tv = TextView(context).apply {
            text = "Другое"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setPadding(dp(14f), 0, 0, 0)
        }
        row.addView(iv, LayoutHelper.createLinear(24, 24))
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        return row
    }

    private fun buildSupportRow(context: Context): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
            setOnClickListener { openSupportBot() }
        }
        val iv = ImageView(context).apply {
            setImageResource(R.drawable.msg_help)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText), PorterDuff.Mode.SRC_IN)
        }
        val tv = TextView(context).apply {
            text = "Поддержка — написать @${MawSettingsSync.BOT_USERNAME}"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText))
            setPadding(dp(14f), 0, 0, 0)
        }
        row.addView(iv, LayoutHelper.createLinear(24, 24))
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        return row
    }

    private fun openSupportBot() {
        openMawSupportBot(this)
    }
}

/**
 * Opens the MawGram support bot chat (@MawGram_bot) from any settings screen.
 * If the bot cannot be resolved (e.g. no network), a toast explains what happened instead of failing silently.
 */
internal fun openMawSupportBot(host: BaseFragment) {
    try {
        MawBassSounds.play(MawBassSounds.Sound.CLICK)
        val account = org.telegram.messenger.UserConfig.selectedAccount
        org.telegram.messenger.MessagesController.getInstance(account)
            .openByUserName(MawSettingsSync.BOT_USERNAME, host, 1)
    } catch (t: Throwable) {
        org.telegram.messenger.FileLog.e("MawGram: cannot open support bot", t)
        try {
            Toast.makeText(host.parentActivity, "Не удалось открыть бота поддержки @${MawSettingsSync.BOT_USERNAME}", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }
}

/**
 * Clean, 100% REAL sub-screens for the MawGram 2x4 Grid.
 * ZERO fake switches — EVERY single toggle/button here is wired to real runtime behavior!
 */
class MawCategoryPreferencesActivity(private val category: Int) : BaseFragment() {

    companion object {
        const val CAT_MESSAGES = 0
        const val CAT_PRIVACY = 1
        const val CAT_NETWORK = 2
        const val CAT_UPDATES = 3
        const val CAT_OTHER = 4
    }

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        actionBar?.setBackgroundColor(MawGlassCards.headerColor())
    }

    override fun createView(context: Context): View {
        val title = when (category) {
            CAT_MESSAGES -> "Сообщения"
            CAT_PRIVACY -> "Приватность"
            CAT_NETWORK -> "Сеть"
            CAT_UPDATES -> "Обновления и Синхронизация"
            else -> "Другое"
        }
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle(title)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setBackgroundColor(MawGlassCards.headerColor())
        // the white divider the container draws under the bar would cut a pale line through the accent header
        actionBar.setCastShadows(false)
        actionBar.setTitleColor(barFg)
        actionBar.setItemsColor(barFg, false)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val rootFrame = MawGlassRootFrame(context)
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(90f))
        }
        scroll.addView(col, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        rootFrame.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        when (category) {
            CAT_MESSAGES -> {
                addSectionTitle(col, "AyuGram — Сообщения и история")
                addGroupedToggles(col, listOf(
                    Triple("Сохранять удалённые сообщения", "ayu_keep_deleted", null),
                    Triple("Полупрозрачные удалённые сообщения", "translucent_deleted", null),
                    Triple("Обход защиты контента (пересылка/сохранение)", "ayu_bypass_protection", null),
                    Triple("Автосохранение View Once (TTL Saver)", "exd_save_ttl", null),
                    Triple("Результаты опросов до голосования", "poll_results_before_voting", null),
                    Triple("Безлимитные недавние стикеры", "unlimited_recent_stickers", null)
                ))
                // Вид пометки удалённых сообщений читался MawAyuController, но выбрать его было негде
                addCycleRow(
                    col,
                    "Пометка удалённых сообщений",
                    "deleted_mark",
                    arrayOf("Без пометки", "deleted", "🗑", "×"),
                    onChange = { MawGlass.notifyStyleChanged() },
                    display = arrayOf("Без пометки", "deleted", "Корзина", "×")
                )
                addSectionTitle(col, "Эффекты ввода и панель быстрых чатов")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_sparkles, "Настроить анимацию печати и живые обои") {
                        presentFragment(MawMediaEffectsPreferencesActivity())
                    }
                ))
                addGroupedToggles(col, listOf(
                    Triple("Нижняя панель быстрых чатов", "maw_quick_bar_enabled", null),
                    Triple("Показывать имена на панели быстрых чатов", "maw_quick_bar_show_names", null)
                ))
            }

            CAT_PRIVACY -> {
                addSectionTitle(col, "Режим призрака (Ghost Mode)")
                addGroupedToggles(col, listOf(
                    Triple("Включить весь режим призрака", "ayu_ghost") { on -> MawConfig.setGhostAll(on) },
                    Triple("Не читать сообщения (Ghost Read)", "ghost_read", null),
                    Triple("Не просматривать истории (Ghost Stories)", "ghost_stories", null),
                    Triple("Скрывать статус «В сети» (Ghost Online)", "ghost_online", null),
                    Triple("Скрывать «Печатает...» (Ghost Typing)", "ghost_typing", null),
                    Triple("Всегда оффлайн (Ghost Offline)", "ghost_offline", null),
                    Triple("Читать чат после отправки ответа", "ayu_ghost_read_after", null)
                ))

                addSectionTitle(col, "Свой номер телефона")
                addGroupedToggles(col, listOf(
                    Triple("Скрывать свой номер в профиле", "hide_phone", null)
                ))
                addCycleRow(
                    col,
                    "Как показывать скрытый номер",
                    "hide_phone_mode",
                    arrayOf("Unknown", "••••••••••", "Показывать как есть")
                )

                addSectionTitle(col, "Режим стримера (Streamer Mode)")
                addGroupedToggles(col, listOf(
                    Triple("Включить Streamer Mode", "streamer_mode") { on -> MawStreamer.setActive(on); MawGlass.notifyStyleChanged() },
                    Triple("Полное скрытие всех чатов", "streamer_full") { MawGlass.notifyStyleChanged() },
                    Triple("Скрывать аватарки личных чатов", "streamer_private_avatar") { MawGlass.notifyStyleChanged() },
                    Triple("Скрывать имена личных чатов", "streamer_private_name") { MawGlass.notifyStyleChanged() },
                    Triple("Скрывать текст сообщений в списке чатов", "streamer_private_text") { MawGlass.notifyStyleChanged() },
                    Triple("Скрывать группы в списке чатов", "streamer_groups_text") { MawGlass.notifyStyleChanged() },
                    Triple("Отключать уведомления при стриме", "streamer_notifications_off", null)
                ))

                // Настройки своего профиля читались MawStreamer, но выставить их было неоткуда:
                // все четыре висели на дефолте true, то есть стример всегда прятал себя целиком
                addSectionTitle(col, "Скрытие своего профиля (при стриме)")
                addGroupedToggles(col, listOf(
                    Triple("Скрывать своё имя", "streamer_name", { MawGlass.notifyStyleChanged() }),
                    Triple("Скрывать свою аватарку", "streamer_avatar", { MawGlass.notifyStyleChanged() }),
                    Triple("Скрывать свой профиль", "streamer_profile", { MawGlass.notifyStyleChanged() })
                ))
                addCycleRow(
                    col,
                    "Свой номер при стриме",
                    "streamer_phone",
                    arrayOf("Unknown", "••••••••••", "Показывать как есть"),
                    { MawGlass.notifyStyleChanged() }
                )
                addCycleRow(
                    col,
                    "Свой ID при стриме",
                    "streamer_id",
                    arrayOf("Частично", "Полностью", "Показывать"),
                    { MawGlass.notifyStyleChanged() }
                )
                addCycleRow(
                    col,
                    "Свой @username при стриме",
                    "streamer_username",
                    arrayOf("@••••••", "Скрыть целиком", "Показывать"),
                    { MawGlass.notifyStyleChanged() }
                )

                addSectionTitle(col, "Безопасность и Радар")
                addGroupedToggles(col, listOf(
                    Triple("Paste Guard (защита от утечки ключей/паролей)", "exd_paste_guard", null),
                    Triple("Link Hint (предупреждение о подмене ссылок)", "exd_link_hint", null),
                    Triple("Keyword Radar (уведомление по ключевым словам)", "exd_keyword_radar", null),
                    Triple("Радар на своё имя и @username", "exd_radar_name", null)
                ))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_radar, "Настроить слова Keyword Radar") {
                        showRadarWordsDialog(context)
                    }
                ))
            }

            CAT_NETWORK -> {
                // Warm start lives here rather than in a category of its own: it is the launch-time half of the
                // same "make the app fast" story as the download boost, and the grid stays a clean 2x4
                addSectionTitle(col, "Запуск и производительность")
                addGroupedToggles(col, listOf(
                    Triple("Быстрый запуск: держать процесс в памяти", "fast_start", { on ->
                        MawFastStart.syncState()
                        if (on) {
                            Toast.makeText(context, fastStartDetail(context), Toast.LENGTH_LONG).show()
                        }
                    }),
                    Triple("Отдавать память системе в фоне", "fast_start_trim", null)
                ))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_info, fastStartStatus(context)) {
                        Toast.makeText(context, fastStartDetail(context), Toast.LENGTH_LONG).show()
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_battery_charging, "Разрешить работу без оптимизации батареи") {
                        requestBatteryExemption(context)
                    }
                ))

                addSectionTitle(col, "Подключение и прокси")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_globe, "Настройки прокси (MTProto / SOCKS5 / WebProxy)") {
                        presentFragment(ProxyListActivity())
                    }
                ))
                addSectionTitle(col, "Скорость загрузки и отдачи")
                addGroupedToggles(col, listOf(
                    Triple("Ускорение загрузки файлов (Upload Boost)", "upload_boost", null),
                    Triple("Всегда отправлять фото в HD", "always_send_hd", null),
                    Triple("Предпочитать оригинальное качество", "prefer_original_quality", null)
                ))
            }

            CAT_UPDATES -> {
                addSectionTitle(col, "Обновления MawGram (GitHub)")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_refresh_cw, "Проверить обновления (${MawUpdater.currentTag()})") {
                        parentActivity?.let { MawUpdater.showUpdateDialog(it) }
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_palette, "Магазин пресетов оформления") {
                        presentFragment(MawPresetsStoreActivity())
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_download, "Проверить сейчас (авто-обновление)") {
                        MawUpdater.runAutoCheck(fromUser = true)
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_message_circle, "Поддержка MawGram — написать @${MawSettingsSync.BOT_USERNAME}") {
                        openMawSupportBot(this)
                    }
                ))
                addGroupedToggles(col, listOf(
                    Triple("Авто-обновление с GitHub", "auto_update", { on ->
                        MawUpdater.setAutoUpdateEnabled(on)
                        if (on) MawUpdater.scheduleAutoCheck(1500L)
                    }),
                    Triple("Проверять бета-релизы (Pre-release)", "exd_update_beta", null)
                ))
                val skipped = MawUpdater.skippedTag()
                if (skipped.isNotEmpty()) {
                    MawSettingsUi.addActions(col, listOf(
                        MawSettingsUi.Action(R.drawable.maw_ic_rotate_ccw, "Снова предлагать версию $skipped") {
                            MawUpdater.clearSkippedTag()
                            MawUpdater.scheduleAutoCheck(1000L)
                            Toast.makeText(context, "Версия $skipped снова будет предлагаться", Toast.LENGTH_SHORT).show()
                        }
                    ))
                }

                addSectionTitle(col, "Сохранение конфигов")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_save, "Сохранение конфигов: копии, экспорт и импорт") {
                        presentFragment(MawConfigBackupActivity())
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_archive, "Создать резервную копию сейчас") {
                        val file = MawConfigBackup.createBackup()
                        Toast.makeText(
                            context,
                            if (file != null) "Копия создана: ${file.name}" else "Не удалось создать копию",
                            Toast.LENGTH_LONG
                        ).show()
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_rotate_ccw, "Восстановить последнюю копию") {
                        val latest = MawConfigBackup.latestBackup()
                        if (latest == null) {
                            Toast.makeText(context, "Резервных копий ещё нет", Toast.LENGTH_SHORT).show()
                        } else {
                            AlertDialog.Builder(context)
                                .setTitle("Восстановить настройки?")
                                .setMessage("Будут применены настройки из копии ${latest.name}.")
                                .setPositiveButton("Восстановить") { _, _ ->
                                    if (MawConfigBackup.restore(latest)) {
                                        MawGlass.notifyStyleChanged()
                                        Toast.makeText(context, "Настройки восстановлены", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Не удалось восстановить копию", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .setNegativeButton("Отмена", null)
                                .show()
                        }
                    }
                ))

                addSectionTitle(col, "Синхронизация с ПК MawGram (qz_base64_v1)")
                addGroupedToggles(col, listOf(
                    Triple("Включать API-ключи при экспорте", "exd_sync_keys", null)
                ))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_share_2, "Экспорт настроек в буфер (совместим с ПК)") {
                        val encoded = MawSettingsSync.exportSyncEnvelopeBase64()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("MawGram Settings", encoded))
                        Toast.makeText(context, "Пакет qz_base64_v1 скопирован!", Toast.LENGTH_LONG).show()
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_clipboard_paste, "Импорт настроек из ПК или JSON") {
                        showSyncImportDialog(context)
                    }
                ))
            }

            else -> {
                addSectionTitle(col, "Шапка чатов и Мастер настройки")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_puzzle, "Настроить кнопки в шапке чатов") {
                        MawHeaderButtonsView.showEditorDialog(context)
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_sparkles, "Запустить 3D Мастер настройки (7 шагов)") {
                        val act = parentActivity ?: return@Action
                        val decor = act.window?.decorView as? ViewGroup ?: return@Action
                        decor.addView(MawOnboardingOverlay(act), LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
                    }
                ))

                addSectionTitle(col, "LiteGram — скрыть лишние пункты")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_eye_off, "Скрыть всё про деньги и промо (1 клик)") {
                        MawLiteGram.hideAllMoneyAndPromo()
                        MawGlass.notifyStyleChanged()
                        Toast.makeText(context, "Кошелёк, Звёзды, Подарки, Premium и Business скрыты", Toast.LENGTH_SHORT).show()
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_rotate_ccw, "Показать все кнопки обратно") {
                        MawLiteGram.showAllBack()
                        MawGlass.notifyStyleChanged()
                        Toast.makeText(context, "Все пункты возвращены", Toast.LENGTH_SHORT).show()
                    }
                ))
                addGroupedToggles(col, listOf(
                    Triple("Скрыть «Кошелёк» и TON", "maw_lite_hide_wallet") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть «Звёзды Telegram»", "maw_lite_hide_stars") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть «Подарки»", "maw_lite_hide_gifts") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть «Telegram Premium»", "maw_lite_hide_premium") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть «Telegram Business»", "maw_lite_hide_business") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть «Звонки» в меню", "maw_lite_hide_calls") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть «Контакты» в меню", "maw_lite_hide_contacts") { MawGlass.notifyStyleChanged() },
                    Triple("Скрыть кнопку эмодзи в поле ввода", "maw_lite_hide_emoji_btn", null),
                    Triple("Скрыть кнопку скрепки в поле ввода", "maw_lite_hide_attach_btn", null)
                ))

                addSectionTitle(col, "Поддержка MawGram")
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_message_circle, "Написать в поддержку — @${MawSettingsSync.BOT_USERNAME}") {
                        openMawSupportBot(this)
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_code, "GitHub репозиторий") {
                        try {
                            org.telegram.messenger.browser.Browser.openUrl(parentActivity, "https://github.com/mawwki/MawGram-Android")
                        } catch (_: Throwable) {
                        }
                    }
                ))
            }
        }

        fragmentView = rootFrame
        return rootFrame
    }

    private fun addSectionTitle(parent: LinearLayout, title: String) {
        parent.addView(MawSettingsUi.sectionTitle(parent.context, title))
    }

    private fun addGroupedToggles(parent: LinearLayout, items: List<Triple<String, String, ((Boolean) -> Unit)?>>) {
        val ctx = parent.context
        items.forEach { (label, key, cb) ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16f), dp(12f), dp(14f), dp(12f))
                background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
            }
            val tv = TextView(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                setLineSpacing(dp(1f).toFloat(), 1.1f)
                setPadding(0, 0, dp(10f), 0)
            }
            val sw = MawMd3ToggleView(ctx).apply {
                setChecked(MawConfig.boolValue(key), false)
                onCheckedChanged = { next ->
                    MawConfig.setBool(key, next)
                    cb?.invoke(next)
                }
            }
            row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
            row.addView(sw, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            row.setOnClickListener { sw.toggle(true) }
            MawSettingsUi.addCard(parent, row)
        }
    }

    private fun fastStartStatus(context: Context): String {
        if (!MawFastStart.isEnabled()) return "Состояние: быстрый запуск выключен"
        if (!MawFastStart.isServiceRunning()) return "Состояние: сервис не запущен"
        val age = formatProcessAge(MawFastStart.processAgeMs())
        val note = if (MawFastStart.isBatteryExempt(context)) "без уведомления" else "с уведомлением"
        return "Состояние: процесс тёплый $age, $note"
    }

    private fun fastStartDetail(context: Context): String {
        val sb = StringBuilder()
        sb.append("Процесс живёт: ").append(formatProcessAge(MawFastStart.processAgeMs())).append('\n')
        sb.append("Сервис: ").append(if (MawFastStart.isServiceRunning()) "запущен" else "остановлен").append('\n')
        sb.append("Оптимизация батареи: ")
            .append(if (MawFastStart.isBatteryExempt(context)) "отключена" else "включена").append('\n')
        sb.append("Память под обои в фоне: ")
            .append(if (MawConfig.boolValue("fast_start_trim")) "освобождается" else "удерживается")
        return sb.toString()
    }

    private fun formatProcessAge(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> "$s с"
            s < 3600 -> "${s / 60} мин"
            else -> "${s / 3600} ч ${(s % 3600) / 60} мин"
        }
    }

    /**
     * Without the exemption the process can only be kept warm by a foreground service, which means a notification.
     * With it, the notification is not needed at all - which is why this button is worth offering next to the toggle.
     */
    private fun requestBatteryExemption(context: Context) {
        if (MawFastStart.isBatteryExempt(context)) {
            Toast.makeText(context, "Оптимизация батареи уже отключена — уведомление не нужно", Toast.LENGTH_SHORT).show()
            MawFastStart.restart()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Throwable) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
                Toast.makeText(context, "Настройки батареи недоступны на этом устройстве", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Строка для настроек с более чем двумя значениями: тап перебирает варианты по кругу.
     *
     * Нужна потому, что [addGroupedToggles] умеет только Boolean, а половина ключей в MawConfig —
     * целочисленные (режим скрытия номера, вид пометки удалённых, способ маскировки). Без такой строки
     * эти ключи читаются кодом, но выставить их неоткуда — функция навсегда застревает на дефолте.
     */
    private fun addCycleRow(
        parent: LinearLayout,
        label: String,
        key: String,
        options: Array<String>,
        onChange: (() -> Unit)? = null,
        display: Array<String>? = null
    ) {
        val ctx = parent.context
        val labels = display ?: options
        val tv = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
        }
        fun render() {
            val idx = MawConfig.intValue(key).coerceIn(0, options.lastIndex)
            tv.text = "$label: ${labels.getOrElse(idx) { options[idx] }}"
        }
        render()
        tv.setOnClickListener {
            MawBassSounds.play(MawBassSounds.Sound.CLICK)
            val next = (MawConfig.intValue(key) + 1) % options.size
            MawConfig.setInt(key, next)
            render()
            onChange?.invoke()
        }
        MawSettingsUi.addCard(parent, tv)
    }

    private fun showRadarWordsDialog(context: Context) {
        val edit = EditText(context).apply {
            hint = "Слова через запятую (напр. срочно, дедлайн)"
            setText(MawConfig.stringValue("exd_radar_words"))
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        AlertDialog.Builder(context)
            .setTitle("Слова для Keyword Radar")
            .setView(edit)
            .setPositiveButton("Сохранить") { _, _ ->
                MawConfig.setString("exd_radar_words", edit.text.toString().trim())
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showSyncImportDialog(context: Context) {
        val edit = EditText(context).apply {
            hint = "Вставьте строку qz_base64_v1 или JSON из ПК MawGram..."
            minLines = 4
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        AlertDialog.Builder(context)
            .setTitle("Импорт настроек MawGram")
            .setView(edit)
            .setPositiveButton("Импортировать") { _, _ ->
                if (MawSettingsSync.importSyncEnvelope(edit.text.toString())) {
                    MawGlass.notifyStyleChanged()
                    Toast.makeText(context, "Настройки успешно применены!", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Ошибка разбора пакета настроек", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
