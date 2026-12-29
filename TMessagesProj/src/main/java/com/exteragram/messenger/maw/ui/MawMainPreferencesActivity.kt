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
import android.text.Layout
import android.text.TextUtils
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
import com.exteragram.messenger.disableNotificationDelay
import com.exteragram.messenger.groupMessageMenu
import com.exteragram.messenger.maw.*
import com.exteragram.messenger.plugins.ui.PluginsActivity
import com.exteragram.messenger.preferences.GeneralPreferencesActivity
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.BuildVars
import com.exteragram.messenger.ai.ui.activities.AiPreferencesActivity
import com.exteragram.messenger.ai.ui.activities.AiHistoryActivity
import com.exteragram.messenger.ai.ui.activities.MawAiChatActivity
import org.telegram.messenger.R
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.SmartCacheCleaner
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.LocaleController.formatString
import org.telegram.ui.NotificationsSettingsActivity
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.ProxyListActivity

/**
 * 1:1 port of Desktop MawGram "Настройки MawGram" 2x4 Glass Grid Hub (Screenshot 4)!
 * Unified blurred glass background, MawGram squircle logo, version badge, live search pill,
 * Searchable categories in a two-column grid, followed by additional options and support.
 */
class MawMainPreferencesActivity : BaseFragment() {

    private data class TileDef(
        val route: String,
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
        actionBar.setTitle(getString(R.string.MawPreferences))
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
        MawSetupLinks.bind(logo, "updates/check")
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
            hint = getString(R.string.Search)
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

        col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawSetupLinkHint)))
        allTiles = listOf(
            TileDef("visual",
                R.drawable.msg_theme,
                getString(R.string.MawVisual),
                getString(R.string.MawVisualInfo),
                "оформление стиль glass стекло md3e basemd3 telegram акцент цвет обои анимации fps аватар производительность оптимизация кэш память storage cache performance"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_VISUAL) },
            TileDef("customize",
                R.drawable.maw_ic_palette,
                getString(R.string.MawCustomize),
                getString(R.string.MawCustomizeInfo),
                "кастом кастомайз фон фигуры градиент цвета customize background gradient"
            ) { presentFragment(MawCustomizationPreferencesActivity()) },
            TileDef("navigation", R.drawable.msg_customize,
                getString(R.string.MawSetupNav), getString(R.string.MawSetupNavInfo),
                "навигация шапка вкладки меню navigation tabs rail"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_NAV) },
            TileDef("messages",
                R.drawable.msg_discussion,
                getString(R.string.MawMessages),
                getString(R.string.MawMessagesInfo),
                "сообщения ayugram ghost удаленные история редактирований печать typing ttl"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_MESSAGES) },
            TileDef("input",
                R.drawable.msg_media,
                getString(R.string.MawMediaInput),
                getString(R.string.MawMediaInputInfo),
                "input emoji round media ввод видео кружки эмодзи символы счётчик margy стили радуга"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_INPUT) },
            TileDef("translate",
                R.drawable.msg_translate,
                getString(R.string.MawTranslate),
                getString(R.string.MawTranslateInfo),
                "перевод translate язык сервис"
            ) { presentFragment(GeneralPreferencesActivity()) },
            TileDef("privacy",
                R.drawable.msg_secret,
                getString(R.string.MawPrivate),
                getString(R.string.MawPrivateInfo),
                "приватность streamer стример ghost призрак paste guard link hint radar радар"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_PRIVACY) },
            TileDef("notifications", R.drawable.msg_discussion,
                getString(R.string.MawSetupAlerts), getString(R.string.MawSetupAlertsInfo),
                "звуки уведомления notifications"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_ALERTS) },
            TileDef("network",
                R.drawable.msg_speed,
                getString(R.string.MawNetwork),
                getString(R.string.MawNetworkInfo),
                "сеть proxy прокси ускорение boost загрузка запуск старт fast start warm производительность dex память"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_NETWORK) },
            TileDef("ai", R.drawable.maw_ic_sparkles,
                getString(R.string.MawSetupAI), getString(R.string.MawSetupAIInfo),
                "сервисы история искусственный интеллект chat ai"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_AI) },
            TileDef("guard",
                if (BuildVars.IS_LITE_VERSION) R.drawable.maw_ic_sparkles else R.drawable.msg_plugins,
                getString(if (BuildVars.IS_LITE_VERSION) R.string.MawAiChat else R.string.MawPluginGuard),
                getString(if (BuildVars.IS_LITE_VERSION) R.string.MawAiSettings else R.string.MawGuardSubtitle),
                if (BuildVars.IS_LITE_VERSION) "ии ai" else "плагины plugins python движок защита проверка guard"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_GUARD) },
            TileDef("transfer", R.drawable.maw_ic_save,
                getString(R.string.MawSetupTransfer), getString(R.string.MawSetupTransferInfo),
                "конфиг резервная копия синхронизация импорт экспорт пресеты presets backups sync"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_TRANSFER) },
            TileDef("updates",
                R.drawable.msg_download,
                getString(R.string.MawUpdates),
                getString(R.string.MawUpdatesInfo),
                "обновления update github apk"
            ) { openCategory(MawCategoryPreferencesActivity.CAT_UPDATES) },
            TileDef("effects",
                R.drawable.msg_reactions2,
                getString(R.string.MawEffects),
                getString(R.string.MawEffectsInfo),
                "смешнявки коты котики комару звуки bass сплеш онбординг 3d"
            ) { presentFragment(MawMediaEffectsPreferencesActivity()) }
        )

        gridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(gridContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        val inner = dpf2(4f)
        val outer = dpf2(18f)
        otherRow = buildTileView(context, TileDef("other",R.drawable.msg_fave, getString(R.string.MawMore), "", "") {
            openCategory(MawCategoryPreferencesActivity.CAT_OTHER)
        }, FloatArray(8) { inner })
        supportRow = buildTileView(context, TileDef("main/support",R.drawable.msg_help,
            formatString(R.string.MawPrefSupportChat, MawSettingsSync.BOT_USERNAME), "", "") {
            openMawSupportBot(this)
        }, floatArrayOf(inner, inner, inner, inner, outer, outer, outer, outer))
        for (row in listOf(otherRow, supportRow)) {
            col.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 0f))
        }

        rebuildGrid(context, "")

        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                rebuildGrid(context, s?.toString()?.trim()?.lowercase() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        MawSetupLinks.locate(this, rootFrame)
        fragmentView = rootFrame
        return rootFrame
    }

    private fun openCategory(category: Int, target: Int = 0) {
        val screen = MawCategoryPreferencesActivity(category, target)
        screen.setCurrentAccount(currentAccount)
        presentFragment(screen)
    }

    private fun rebuildGrid(context: Context, query: String) {
        gridContainer.removeAllViews()
        if (query.isNotEmpty()) {
            val words = query.replace('ё', 'е').split(' ').filter { it.isNotBlank() }
            val results = MawCategoryPreferencesActivity.entries().filter { entry ->
                val aliases = when (entry.label) {
                    R.string.MawMargyTags -> "размер шрифта радуга градиент стили rainbow gradient text size"
                    R.string.MawStudio -> "живые студийные обои фон live wallpaper studio"
                    R.string.MawPrefPresets -> "пресеты магазин presets store"
                    R.string.MawOptimization -> "оптимизация производительность память кэш кеш cache storage performance"
                    R.string.MawSmartCache -> "память озу ram cache кеш оптимизация автовыгрузка"
                    R.string.MawCacheDays -> "хранение срок кэш кеш медиа cache days"
                    R.string.MawCacheLimit -> "кеш память диск disk cache size"
                    R.string.MawCacheClean -> "очистка кэш кеш память clear cache now"
                    else -> ""
                }
                val text = (getString(entry.label) + " " + aliases + " " + entry.key.orEmpty().replace('_', ' '))
                    .lowercase().replace('ё', 'е')
                words.all { it in text }
            }
            MawSettingsUi.addActions(gridContainer, results.map { entry ->
                MawSettingsUi.Action(entry.icon, getString(entry.label), entry.route(context)) {
                    openCategory(entry.category, entry.label)
                }
            })
        }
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
                val lp = LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1f)
                if (c == 0) lp.rightMargin = dp(2f) else lp.leftMargin = dp(2f)
                rowLayout.addView(card, lp)
            }
            val rowLp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT)
            if (r > 0) rowLp.topMargin = dp(4f)
            gridContainer.addView(rowLayout, rowLp)
        }
        otherRow.visibility = if (query.isEmpty() || "другое litegram кнопки шапка мастер more other header wizard".contains(query)) View.VISIBLE else View.GONE
        supportRow.visibility = if (query.isEmpty() || "поддержка бот support bot mawgram_bot".contains(query)) View.VISIBLE else View.GONE
    }

    private fun buildTileView(context: Context, tile: TileDef, radii: FloatArray): View {
        val dark = MawGlass.isDarkTheme()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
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
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        }
        val t2 = TextView(context).apply {
            text = tile.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
        }
        texts.addView(t1)
        if (tile.subtitle.isNotEmpty()) texts.addView(t2)

        box.addView(iconBg, LayoutHelper.createLinear(36, 36))
        box.addView(texts, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        MawSetupLinks.bind(box, tile.route)
        return box
    }


}

/**
 * Opens the MawGram support bot chat (@MawGram_bot) from any settings screen.
 * If the bot cannot be resolved (e.g. no network), a toast explains what happened instead of failing silently.
 */
internal fun openMawSupportBot(host: BaseFragment) {
    try {
        MawBassSounds.play(MawBassSounds.Sound.CLICK)
        val account = host.currentAccount
        org.telegram.messenger.MessagesController.getInstance(account)
            .openByUserName(MawSettingsSync.BOT_USERNAME, host, 1)
    } catch (t: Throwable) {
        org.telegram.messenger.FileLog.e("MawGram: cannot open support bot", t)
        try {
            Toast.makeText(host.parentActivity, formatString(R.string.MawPrefSupportError, MawSettingsSync.BOT_USERNAME), Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }
}

class MawCategoryPreferencesActivity(private val category: Int, private val target: Int = 0) : BaseFragment() {
    internal data class Entry(val category: Int, val label: Int, val key: String? = null, val icon: Int = R.drawable.msg_theme) {
        fun route(context: Context): String = when (label) {
            R.string.MawPrefPresets -> "presets"
            R.string.MawStyleEdit -> "glass"
            R.string.MawRoundSize -> "input/exd_round_size"
            R.string.MawOptimization -> "optimization"
            R.string.MawCacheDays -> "optimization/retention"
            R.string.MawCacheLimit -> "optimization/disk-limit"
            R.string.MawCacheClean -> "optimization/clean"
            else -> MawSetupLinks.page(category) + "/" + (key ?: context.resources.getResourceEntryName(label))
        }
    }

    companion object {
        const val CAT_MESSAGES = 0
        const val CAT_PRIVACY = 1
        const val CAT_NETWORK = 2
        const val CAT_UPDATES = 3
        const val CAT_OTHER = 4
        const val CAT_VISUAL = 5
        const val CAT_GUARD = 6
        const val CAT_INPUT = 7
        const val CAT_NAV = 8
        const val CAT_ALERTS = 9
        const val CAT_AI = 10
        const val CAT_TRANSFER = 11
        const val CAT_OPTIMIZATION = 12

        // The same entries build the category and its searchable results.
        internal fun entries() = listOf(
            Entry(CAT_GUARD, R.string.MawGuardManager, icon = R.drawable.msg_plugins),
            Entry(CAT_GUARD, R.string.MawGuardHashList, icon = R.drawable.msg_secret),
            Entry(CAT_GUARD, R.string.MawGuardStrict, "maw_guard_strict", R.drawable.msg_secret),
            Entry(CAT_GUARD, R.string.MawGuardNetwork, "maw_guard_block_network", R.drawable.msg_secret),
            Entry(CAT_GUARD, R.string.MawGuardFiles, "maw_guard_block_files", R.drawable.msg_secret),
            Entry(CAT_GUARD, R.string.MawGuardAccount, "maw_guard_block_account", R.drawable.msg_secret),
            Entry(CAT_GUARD, R.string.MawGuardMessages, "maw_guard_block_messages", R.drawable.msg_secret),
            Entry(CAT_GUARD, R.string.MawGuardDevice, "maw_guard_block_device", R.drawable.msg_secret),
            Entry(CAT_AI, R.string.MawAiChat, icon = R.drawable.msg_discussion),
            Entry(CAT_AI, R.string.MawAiSettings, icon = R.drawable.maw_ic_sparkles),
            Entry(CAT_AI, R.string.MawAiHistory, icon = R.drawable.msg_discussion),
            Entry(CAT_VISUAL, R.string.MawStyleEdit),
            Entry(CAT_VISUAL, R.string.MawOptimization, icon = R.drawable.msg_speed),
            Entry(CAT_TRANSFER, R.string.MawPrefPresets, icon = R.drawable.maw_ic_palette),
            Entry(CAT_NAV, R.string.MawRailHeader, "maw_rail_header", R.drawable.msg_customize),
            Entry(CAT_NAV, R.string.MawRadial, "maw_radial_menu", R.drawable.msg_customize),
            Entry(CAT_NAV, R.string.MawRailEdit, icon = R.drawable.msg_customize),
            Entry(CAT_NAV, R.string.MawRailCompact, "maw_rail_compact", R.drawable.msg_customize),
            Entry(CAT_NAV, R.string.MawNavSettings, icon = R.drawable.msg_settings),
            Entry(CAT_VISUAL, R.string.MawChatVideo, icon = R.drawable.msg_background),
            Entry(CAT_VISUAL, R.string.MawStudio, icon = R.drawable.maw_ic_palette),
            Entry(CAT_VISUAL, R.string.MawStudioRate, icon = R.drawable.msg_speed),
            Entry(CAT_VISUAL, R.string.MawStudioSpeed, icon = R.drawable.msg_speed),
            Entry(CAT_VISUAL, R.string.MawStudioTheme, icon = R.drawable.msg_theme),
            Entry(CAT_VISUAL, R.string.MawStudioAccent, icon = R.drawable.maw_ic_palette),
            Entry(CAT_OPTIMIZATION, R.string.MawSmartCache, "maw_smart_cache_enabled", R.drawable.msg_clearcache),
            Entry(CAT_OPTIMIZATION, R.string.MawCacheLimit, icon = R.drawable.msg_clearcache),
            Entry(CAT_OPTIMIZATION, R.string.MawCacheDays, icon = R.drawable.msg_media),
            Entry(CAT_OPTIMIZATION, R.string.MawCacheClean, icon = R.drawable.msg_clearcache),
            Entry(CAT_OPTIMIZATION, R.string.MawPerformance, icon = R.drawable.msg_speed),
            Entry(CAT_VISUAL, R.string.MawNoDialogAvatars, "maw_hide_chatlist_avatars"),
            Entry(CAT_MESSAGES, R.string.GroupMessageMenu, "groupMessageMenu", R.drawable.msg_customize),
            Entry(CAT_MESSAGES, R.string.MawActionOrder, icon = R.drawable.msg_customize),
            Entry(CAT_MESSAGES, R.string.MawCrossEnable, "maw_share_other_account", R.drawable.msg_shareout),
            Entry(CAT_MESSAGES, R.string.MawAutoQuoteReply, "quote_reply", R.drawable.msg_discussion),
            Entry(CAT_INPUT, R.string.MawMargyTags, "margy_markup", R.drawable.msg_discussion),
            Entry(CAT_MESSAGES, R.string.MawDMStreaks, "margy_streaks", R.drawable.msg_discussion),
            Entry(CAT_MESSAGES, R.string.MawFlood, "exd_noise_collapse", R.drawable.msg_discussion),
            Entry(CAT_MESSAGES, R.string.MawHistorySave, "ayu_edit_history", R.drawable.msg_discussion),
            Entry(CAT_MESSAGES, R.string.MawHistoryClear, icon = R.drawable.maw_ic_archive),
            Entry(CAT_INPUT, R.string.MawCharsCounter, "chars_counter", R.drawable.msg_media),
            Entry(CAT_INPUT, R.string.MawSendRoundVideo, icon = R.drawable.msg_media),
            Entry(CAT_INPUT, R.string.MawRoundSize, icon = R.drawable.msg_media),
            Entry(CAT_INPUT, R.string.MawDocumentPreview, "maw_document_preview", R.drawable.msg_media),
            Entry(CAT_INPUT, R.string.MawPhotoHd, "always_send_hd", R.drawable.msg_media),
            Entry(CAT_INPUT, R.string.MawOriginalQuality, "prefer_original_quality", R.drawable.msg_media),
            Entry(CAT_INPUT, R.string.MawEmojiHelp, icon = R.drawable.msg_reactions2),
            Entry(CAT_INPUT, R.string.MawQuickBar, "maw_quick_bar_enabled", R.drawable.msg_discussion),
            Entry(CAT_INPUT, R.string.MawQuickNames, "maw_quick_bar_show_names", R.drawable.msg_discussion),
            Entry(CAT_PRIVACY, R.string.MawLocalPasteGuard, "exd_paste_guard", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawSecretTypingHintSetting, "maw_secret_typing_hint", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawLocalLinkHint, "exd_link_hint", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawScreenProtect, "maw_protect_screen", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawKeepUnread, icon = R.drawable.msg_markunread),
            Entry(CAT_PRIVACY, R.string.MawStreamPrivate, "streamer_private_avatar", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamBots, "streamer_bots_avatar", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamGroups, "streamer_groups_avatar", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamChannels, "streamer_channels_avatar", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamBotName, "streamer_bots_name", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamGroupName, "streamer_groups_name", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamChannelName, "streamer_channels_name", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamBotText, "streamer_bots_text", R.drawable.msg_secret),
            Entry(CAT_PRIVACY, R.string.MawStreamChannelText, "streamer_channels_text", R.drawable.msg_secret),
            Entry(CAT_ALERTS, R.string.DisableNotificationDelay, "disable_notification_delay", R.drawable.msg_speed),
            Entry(CAT_ALERTS, R.string.MawMd3Popup, "maw_md3_popup", R.drawable.msg_discussion),
            Entry(CAT_ALERTS, R.string.MawPostman, "cat_notify", R.drawable.msg_discussion),
            Entry(CAT_NETWORK, R.string.MawProxySettings, icon = R.drawable.maw_ic_globe),
            Entry(CAT_ALERTS, R.string.MawNotificationSettings, icon = R.drawable.msg_discussion),
        ).filterNot {
            BuildVars.IS_LITE_VERSION && (it.key?.startsWith("maw_guard_") == true ||
                it.label == R.string.MawGuardManager || it.label == R.string.MawGuardHashList)
        }
    }

    private fun openOption(context: Context, entry: Entry) {
        when (entry.label) {
            R.string.MawActionOrder -> MawRailPanel.editMessageActions(this)
            R.string.MawGuardHashList -> {
                val hashes = MawBlockedFiles.hashes().sorted()
                val builder = AlertDialog.Builder(context)
                    .setTitle(getString(entry.label)).setNegativeButton(getString(R.string.Close), null)
                if (hashes.isEmpty()) {
                    builder.setMessage(getString(R.string.MawGuardHashEmpty))
                } else {
                    builder.setMessage(getString(R.string.MawGuardHashIntro))
                    builder.setItems(hashes.map { it.take(18) + "…" + it.takeLast(8) }.toTypedArray()) { _, index ->
                        val hash = hashes[index]
                        showDialog(AlertDialog.Builder(context)
                            .setTitle(getString(R.string.MawGuardHashRemove)).setMessage(hash)
                            .setPositiveButton(getString(R.string.Remove)) { _, _ -> MawBlockedFiles.setBlocked(hash, false) }
                            .setNegativeButton(getString(R.string.Cancel), null).create())
                    }
                }
                showDialog(builder.create())
            }
            R.string.MawGuardManager -> presentFragment(PluginsActivity().also { it.setCurrentAccount(currentAccount) })
            R.string.MawAiChat -> presentFragment(MawAiChatActivity().also { it.setCurrentAccount(currentAccount) })
            R.string.MawAiSettings -> presentFragment(AiPreferencesActivity().also { it.setCurrentAccount(currentAccount) })
            R.string.MawAiHistory -> presentFragment(AiHistoryActivity().also { it.setCurrentAccount(currentAccount) })
            R.string.MawHistoryClear -> showDialog(AlertDialog.Builder(context)
                .setTitle(getString(entry.label)).setMessage(getString(R.string.MawHistoryClearInfo))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Delete)) { _, _ ->
                    MessagesStorage.getInstance(currentAccount).clearMawEditHistory { success ->
                        val message = if (success) R.string.MawHistoryCleared else R.string.MawHistoryClearError
                        Toast.makeText(context.applicationContext, getString(message), Toast.LENGTH_SHORT).show()
                    }
                }.create())
            R.string.MawKeepUnread -> showDialog(AlertDialog.Builder(context)
                .setTitle(getString(entry.label)).setMessage(getString(R.string.MawKeepUnreadInfo))
                .setPositiveButton(getString(R.string.OK), null).create())
            R.string.MawChatVideo -> showDialog(AlertDialog.Builder(context)
                .setTitle(getString(entry.label)).setMessage(getString(R.string.MawChatVideoGuide))
                .setPositiveButton(getString(R.string.OK), null).create())
            R.string.MawSendRoundVideo -> showDialog(AlertDialog.Builder(context)
                .setTitle(getString(entry.label)).setMessage(getString(R.string.MawRoundVideoGuide))
                .setPositiveButton(getString(R.string.OK), null).create())
            R.string.MawEmojiHelp -> showDialog(AlertDialog.Builder(context)
                .setTitle(getString(entry.label)).setMessage(getString(R.string.MawEmojiGuide))
                .setPositiveButton(getString(R.string.OK), null).create())
            R.string.MawRailEdit -> MawRailPanel.edit(this)
            R.string.MawNavSettings -> presentFragment(
                com.exteragram.messenger.preferences.appearance.AppNavigationPreferencesActivity().also {
                    it.setCurrentAccount(currentAccount)
                })
            R.string.MawPrefPresets -> presentFragment(MawPresetsStoreActivity())
            R.string.MawStyleEdit -> presentFragment(MawGlassPreferencesActivity())
            R.string.MawProxySettings -> presentFragment(ProxyListActivity().also { it.setCurrentAccount(currentAccount) })
            R.string.MawNotificationSettings -> presentFragment(NotificationsSettingsActivity().also { it.setCurrentAccount(currentAccount) })
            R.string.MawStudio, R.string.MawStudioRate, R.string.MawStudioSpeed,
            R.string.MawStudioTheme, R.string.MawStudioAccent ->
                MawStudioOptions.show(this, context, entry.label)
            R.string.MawOptimization -> presentFragment(MawCategoryPreferencesActivity(CAT_OPTIMIZATION))
            R.string.MawPerformance -> {
                val names = intArrayOf(R.string.MawProfileUltra, R.string.MawProfileBalance,
                    R.string.MawProfileLow, R.string.MawProfileTurbo).map { getString(it) }.toTypedArray()
                showDialog(AlertDialog.Builder(context)
                    .setTitle(getString(entry.label))
                    .setMessage(getString(R.string.MawProfileInfo))
                    .setItems(names) { _, which ->
                        MawPerformance.apply(which, parentActivity?.window)
                        Toast.makeText(context, names[which], Toast.LENGTH_SHORT).show()
                    }
                    .create())
            }
        }
    }

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        actionBar?.setBackgroundColor(MawGlassCards.headerColor())
    }

    override fun createView(context: Context): View {
        val title = when (category) {
            CAT_NAV -> getString(R.string.MawSetupNav)
            CAT_ALERTS -> getString(R.string.MawSetupAlerts)
            CAT_AI -> getString(R.string.MawSetupAI)
            CAT_TRANSFER -> getString(R.string.MawSetupTransfer)
            CAT_MESSAGES -> getString(R.string.MawMessages)
            CAT_PRIVACY -> getString(R.string.MawPrivate)
            CAT_NETWORK -> getString(R.string.MawNetwork)
            CAT_UPDATES -> getString(R.string.MawUpdates)
            CAT_GUARD -> getString(if (BuildVars.IS_LITE_VERSION) R.string.MawAiChat else R.string.MawPluginGuard)
            CAT_INPUT -> getString(R.string.MawMediaInput)
            CAT_VISUAL -> getString(R.string.MawVisualTitle)
            CAT_OPTIMIZATION -> getString(R.string.MawOptimization)
            else -> getString(R.string.MawMore)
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

        for (entry in entries().filter { it.category == category }) {
            val label = getString(entry.label)
            if (entry.label == R.string.MawCacheLimit || entry.label == R.string.MawCacheDays) {
                addCacheSelector(col, entry)
            } else if (entry.label == R.string.MawCacheClean) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawCacheInfo)))
                addCleanupButton(col, entry)
            } else if (entry.label == R.string.MawRoundSize) {
                addCycleRow(col, label, "exd_round_size",
                    arrayOf(getString(R.string.MawRoundSizeSmall), getString(R.string.MawRoundSizeMedium),
                        getString(R.string.MawRoundSizeLarge)), onChange = {
                        org.telegram.messenger.AndroidUtilities.updateRoundMessageSize()
                        MawGlass.notifyStyleChanged()
                    })
            } else if (entry.key != null) {
                addGroupedToggles(col, listOf(Triple(label, entry.key) {
                    if (entry.key == "margy_streaks") com.exteragram.messenger.maw.MawStreaks.refresh(currentAccount)
                    if (category == CAT_PRIVACY || category == CAT_VISUAL || category == CAT_NAV) MawGlass.notifyStyleChanged()
                }))
            } else {
                MawSettingsUi.addActions(col, listOf(MawSettingsUi.Action(entry.icon, label, entry.route(context)) {
                    openOption(context, entry)
                }))
            }
            if (entry.label == target) {
                val row = col.getChildAt(col.childCount - 1)
                row.post {
                    scroll.scrollTo(0, (row.top - dp(16f)).coerceAtLeast(0))
                    row.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
                }
            }
            if (!BuildVars.IS_LITE_VERSION && entry.label == R.string.MawGuardManager) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawGuardInfo)))
            }
            if (entry.label == R.string.MawSmartCache) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawCacheRule)).apply {
                    typeface = Typeface.DEFAULT
                })
            }
            if (entry.label == R.string.MawSecretTypingHintSetting) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawSecretTypingHintInfo)))
            }
            if (entry.label == R.string.MawScreenProtect) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawScreenProtectInfo)))
            }
            if (entry.label == R.string.MawPostman) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawPostmanInfo)))
            }
            if (entry.label == R.string.MawAutoQuoteReply) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawAutoQuoteHelp)))
            }
            if (entry.label == R.string.MawMargyTags) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawMargyTagsHelp)))
            }
            if (entry.label == R.string.MawDMStreaks) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawDMStreaksHelp)))
            }
            if (entry.label == R.string.MawHistorySave) {
                col.addView(MawSettingsUi.sectionTitle(context, getString(R.string.MawHistoryInfo)))
            }
        }
        when (category) {
            CAT_VISUAL, CAT_GUARD, CAT_ALERTS, CAT_AI, CAT_OPTIMIZATION -> Unit
            CAT_NAV -> {
                addSectionTitle(col, getString(R.string.MawPrefHeaderTitle))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_puzzle, getString(R.string.MawPrefHeaderEdit), "navigation/header") {
                        MawHeaderButtonsView.showEditorDialog(context)
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_sparkles, getString(R.string.MawPrefWizard), "navigation/wizard") {
                        val act = parentActivity ?: return@Action
                        val decor = act.window?.decorView as? ViewGroup ?: return@Action
                        decor.addView(MawOnboardingOverlay(act), LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
                    }
                ))
            }
            CAT_MESSAGES -> {
                addSectionTitle(col, getString(R.string.MawPrefAyuSection))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefDeletedSave), "ayu_keep_deleted", null),
                    Triple(getString(R.string.MawPrefDeletedFade), "translucent_deleted", null),
                    Triple(getString(R.string.MawPrefCopyOverride), "ayu_bypass_protection", null),
                    Triple(getString(R.string.MawPrefViewOnce), "exd_save_ttl", null),
                    Triple(getString(R.string.MawPrefPollEarly), "poll_results_before_voting", null),
                    Triple(getString(R.string.MawPrefRecentStickers), "unlimited_recent_stickers", null)
                ))
                // Вид пометки удалённых сообщений читался MawAyuController, но выбрать его было негде
                addCycleRow(
                    col,
                    getString(R.string.MawPrefDeletedStyle),
                    "deleted_mark",
                    arrayOf(getString(R.string.MawPrefDeletedNone), "deleted", "🗑", "×"),
                    onChange = { MawGlass.notifyStyleChanged() },
                    display = arrayOf(getString(R.string.MawPrefDeletedNone), "deleted", getString(R.string.MawPrefTrash), "×")
                )
            }

            CAT_INPUT -> {
                addSectionTitle(col, getString(R.string.MawPrefInputEffects))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_sparkles, getString(R.string.MawPrefInputLive), "effects") {
                        presentFragment(MawMediaEffectsPreferencesActivity())
                    }
                ))
            }

            CAT_PRIVACY -> {
                addSectionTitle(col, getString(R.string.MawPrefGhostMode))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefGhostAll), "ayu_ghost") { on -> MawConfig.setGhostAll(on) },
                    Triple(getString(R.string.MawPrefGhostRead), "ghost_read", null),
                    Triple(getString(R.string.MawPrefGhostStories), "ghost_stories", null),
                    Triple(getString(R.string.MawPrefGhostOnline), "ghost_online", null),
                    Triple(getString(R.string.MawPrefGhostTyping), "ghost_typing", null),
                    Triple(getString(R.string.MawPrefGhostOffline), "ghost_offline", null),
                    Triple(getString(R.string.MawPrefGhostReply), "ayu_ghost_read_after", null)
                ))

                addSectionTitle(col, getString(R.string.MawPrefPhoneTitle))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefPhoneHide), "hide_phone", null)
                ))
                addCycleRow(
                    col,
                    getString(R.string.MawPrefPhoneMask),
                    "hide_phone_mode",
                    arrayOf("Unknown", "••••••••••", getString(R.string.MawPrefShowOriginal))
                )

                addSectionTitle(col, getString(R.string.MawPrefStreamTitle))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefStreamActivate), "streamer_mode") { on -> MawStreamer.setActive(on); MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefStreamHide), "streamer_full") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefStreamNames), "streamer_private_name") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefStreamText), "streamer_private_text") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefStreamGroupList), "streamer_groups_text") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefStreamSilent), "streamer_notifications_off", null)
                ))

                // Настройки своего профиля читались MawStreamer, но выставить их было неоткуда:
                // все четыре висели на дефолте true, то есть стример всегда прятал себя целиком
                addSectionTitle(col, getString(R.string.MawPrefStreamMe))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefStreamMyName), "streamer_name", { MawGlass.notifyStyleChanged() }),
                    Triple(getString(R.string.MawPrefStreamMyAvatar), "streamer_avatar", { MawGlass.notifyStyleChanged() }),
                    Triple(getString(R.string.MawPrefStreamMyProfile), "streamer_profile", { MawGlass.notifyStyleChanged() })
                ))
                addCycleRow(
                    col,
                    getString(R.string.MawPrefStreamMyNumber),
                    "streamer_phone",
                    arrayOf("Unknown", "••••••••••", getString(R.string.MawPrefShowOriginal)),
                    { MawGlass.notifyStyleChanged() }
                )
                addCycleRow(
                    col,
                    getString(R.string.MawPrefStreamMyID),
                    "streamer_id",
                    arrayOf(getString(R.string.MawPrefPartial), getString(R.string.MawPrefFull), getString(R.string.MawPrefShow)),
                    { MawGlass.notifyStyleChanged() }
                )
                addCycleRow(
                    col,
                    getString(R.string.MawPrefStreamMyHandle),
                    "streamer_username",
                    arrayOf("@••••••", getString(R.string.MawPrefHidden), getString(R.string.MawPrefShow)),
                    { MawGlass.notifyStyleChanged() }
                )

                addSectionTitle(col, getString(R.string.MawPrefRadarTitle))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefRadarEnable), "exd_keyword_radar", null),
                    Triple(getString(R.string.MawPrefRadarSelf), "exd_radar_name", null)
                ))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_radar, getString(R.string.MawPrefRadarWords), "privacy/radar-words") {
                        showRadarWordsDialog(context)
                    }
                ))
            }

            CAT_NETWORK -> {
                // Warm start lives here rather than in a category of its own: it is the launch-time half of the
                // same "make the app fast" story as the download boost, and the grid stays a clean 2x4
                addSectionTitle(col, getString(R.string.MawPrefStartTitle))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefFastStart), "fast_start", { on ->
                        MawFastStart.syncState()
                        if (on) {
                            Toast.makeText(context, fastStartDetail(context), Toast.LENGTH_LONG).show()
                        }
                    }),
                    Triple(getString(R.string.MawPrefTrim), "fast_start_trim", null)
                ))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_info, fastStartStatus(context), "network/startup") {
                        Toast.makeText(context, fastStartDetail(context), Toast.LENGTH_LONG).show()
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_battery_charging, getString(R.string.MawPrefBatteryAllow), "network/battery") {
                        requestBatteryExemption(context)
                    }
                ))

                addSectionTitle(col, getString(R.string.MawPrefTransfer))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefBoost), "upload_boost", null)
                ))
            }

            CAT_UPDATES -> {
                addSectionTitle(col, getString(R.string.MawPrefUpdatesTitle))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_refresh_cw, formatString(R.string.MawPrefCheck, MawUpdater.currentTag()), "updates/check") {
                        parentActivity?.let { MawUpdater.showUpdateDialog(it) }
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_download, getString(R.string.MawPrefCheckAuto), "updates/manual-check") {
                        MawUpdater.runAutoCheck(fromUser = true)
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_message_circle, formatString(R.string.MawPrefSupportLong, MawSettingsSync.BOT_USERNAME), "updates/support") {
                        openMawSupportBot(this)
                    }
                ))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefAutoUpdates), "auto_update", { on ->
                        MawUpdater.setAutoUpdateEnabled(on)
                        if (on) MawUpdater.scheduleAutoCheck(1500L)
                    }),
                    Triple(getString(R.string.MawPrefBeta), "exd_update_beta", null)
                ))
                val skipped = MawUpdater.skippedTag()
                if (skipped.isNotEmpty()) {
                    MawSettingsUi.addActions(col, listOf(
                        MawSettingsUi.Action(R.drawable.maw_ic_rotate_ccw, formatString(R.string.MawPrefOfferVersion, skipped), "updates/unskip") {
                            MawUpdater.clearSkippedTag()
                            MawUpdater.scheduleAutoCheck(1000L)
                            Toast.makeText(context, formatString(R.string.MawPrefVersionReset, skipped), Toast.LENGTH_SHORT).show()
                        }
                    ))
                }

            }

            CAT_TRANSFER -> {
                addSectionTitle(col, getString(R.string.MawPrefBackupTitle))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_save, getString(R.string.MawPrefBackupSettings), "backup") {
                        presentFragment(MawConfigBackupActivity())
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_archive, getString(R.string.MawPrefCreateBackup), "transfer/create") {
                        backupTask({ MawConfigBackup.createBackup() }) { file ->
                            Toast.makeText(context,
                                if (file != null) formatString(R.string.MawPrefBackupCreated, file.name) else getString(R.string.MawPrefBackupError),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_rotate_ccw, getString(R.string.MawPrefRestoreLast), "transfer/restore") {
                        backupTask({ MawConfigBackup.latestBackup() }) { latest ->
                            if (latest == null) {
                                Toast.makeText(context, getString(R.string.MawPrefNoBackup), Toast.LENGTH_SHORT).show()
                            } else {
                                showDialog(AlertDialog.Builder(context)
                                    .setTitle(getString(R.string.MawPrefRestoreQuestion))
                                    .setMessage(formatString(R.string.MawPrefRestoreConfirm, latest.name))
                                    .setPositiveButton(getString(R.string.MawPrefRestore)) { _, _ ->
                                        importBackup(getString(R.string.MawPrefRestored), getString(R.string.MawPrefRestoreError)) {
                                            MawConfigBackup.prepareRestore(latest)
                                        }
                                    }
                                    .setNegativeButton(getString(R.string.Cancel), null)
                                    .create())
                            }
                        }
                    }
                ))

                addSectionTitle(col, getString(R.string.MawPrefSyncTitle))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefExportKeys), "exd_sync_keys", null)
                ))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_share_2, getString(R.string.MawPrefExportToClipboard), "transfer/export") {
                        backupTask({ MawSettingsSync.exportSyncEnvelopeBase64() }) { encoded ->
                            if (encoded == null) {
                                Toast.makeText(context, getString(R.string.MawPrefBackupError), Toast.LENGTH_SHORT).show()
                                return@backupTask
                            }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("MawGram Settings", encoded))
                            Toast.makeText(context, getString(R.string.MawPrefCopied), Toast.LENGTH_LONG).show()
                        }
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_clipboard_paste, getString(R.string.MawPrefImportDesktop), "transfer/import") {
                        showSyncImportDialog(context)
                    }
                ))
            }

            else -> {
                addSectionTitle(col, getString(R.string.MawPrefLiteTitle))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_eye_off, getString(R.string.MawPrefLiteMoney), "other/hide") {
                        MawLiteGram.hideAllMoneyAndPromo()
                        MawGlass.notifyStyleChanged()
                        Toast.makeText(context, getString(R.string.MawPrefLiteHidden), Toast.LENGTH_SHORT).show()
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_rotate_ccw, getString(R.string.MawPrefLiteRestore), "other/restore") {
                        MawLiteGram.showAllBack()
                        MawGlass.notifyStyleChanged()
                        Toast.makeText(context, getString(R.string.MawPrefLiteRestored), Toast.LENGTH_SHORT).show()
                    }
                ))
                addGroupedToggles(col, listOf(
                    Triple(getString(R.string.MawPrefLiteWallet), "maw_lite_hide_wallet") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLiteStars), "maw_lite_hide_stars") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLiteGifts), "maw_lite_hide_gifts") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLitePremium), "maw_lite_hide_premium") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLiteBusiness), "maw_lite_hide_business") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLiteCalls), "maw_lite_hide_calls") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLiteContacts), "maw_lite_hide_contacts") { MawGlass.notifyStyleChanged() },
                    Triple(getString(R.string.MawPrefLiteEmoji), "maw_lite_hide_emoji_btn", null),
                    Triple(getString(R.string.MawPrefLiteAttach), "maw_lite_hide_attach_btn", null)
                ))

                addSectionTitle(col, getString(R.string.MawPrefSupportTitle))
                MawSettingsUi.addActions(col, listOf(
                    MawSettingsUi.Action(R.drawable.maw_ic_message_circle, formatString(R.string.MawPrefSupportWrite, MawSettingsSync.BOT_USERNAME), "other/support") {
                        openMawSupportBot(this)
                    },
                    MawSettingsUi.Action(R.drawable.maw_ic_code, getString(R.string.MawPrefRepo), "other/repository") {
                        try {
                            org.telegram.messenger.browser.Browser.openUrl(parentActivity, "https://github.com/mawwki/MawGram-Android")
                        } catch (_: Throwable) {
                        }
                    }
                ))
            }
        }

        MawSetupLinks.locate(this, rootFrame)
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
                setChecked(when (key) {
                    "disable_notification_delay" -> disableNotificationDelay
                    "groupMessageMenu" -> groupMessageMenu
                    else -> MawConfig.boolValue(key)
                }, false)
                onCheckedChanged = { next ->
                    when (key) {
                        "disable_notification_delay" -> disableNotificationDelay = next
                        "groupMessageMenu" -> groupMessageMenu = next
                        else -> MawConfig.setBool(key, next)
                    }
                    cb?.invoke(next)
                }
            }
            row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
            row.addView(sw, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            row.setOnClickListener { sw.toggle(true) }
            MawSetupLinks.bind(row, "${MawSetupLinks.page(category)}/$key")
            MawSettingsUi.addCard(parent, row)
        }
    }

    private fun addCacheSelector(parent: LinearLayout, entry: Entry) {
        val ctx = parent.context
        val disk = entry.label == R.string.MawCacheLimit
        val options = if (disk) intArrayOf(512, 1024, 2048, 4096) else intArrayOf(1, 3, 7)
        val labels = if (disk) options.map {
            if (it == 512) getString(R.string.MawCacheMb) else formatString(R.string.MawCacheGb, it / 1024)
        } else listOf(getString(R.string.MawCacheDay), getString(R.string.MawCacheDays3), getString(R.string.MawCacheDays7))
        val key = if (disk) "maw_smart_cache_limit_mb" else "maw_smart_cache_days"
        fun selected() = options.indexOf(if (disk) MawConfig.smartCacheLimitMb() else MawConfig.smartCacheDays())
        val value = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(MawSettingsUi.iconTintColor())
            setPadding(0, 0, dp(6f), 0)
            text = labels[selected()]
        }
        val row = MawSettingsUi.actionRow(ctx, MawSettingsUi.Action(entry.icon, getString(entry.label), entry.route(ctx)) {
            val choices = labels.mapIndexed { i, title -> if (i == selected()) "✓  $title" else title }
            showDialog(AlertDialog.Builder(ctx).setTitle(getString(entry.label))
                .setItems(choices.toTypedArray()) { _, which ->
                    MawConfig.setInt(key, options[which])
                    value.text = labels[which]
                }.setNegativeButton(getString(R.string.Cancel), null).create())
        }, trailing = value)
        MawSettingsUi.addCard(parent, row)
    }

    private fun addCleanupButton(parent: LinearLayout, entry: Entry) {
        val ctx = parent.context
        val app = ctx.applicationContext
        val title = getString(entry.label)
        var running = false
        lateinit var status: TextView
        val row = MawSettingsUi.actionRow(ctx, MawSettingsUi.Action(entry.icon, title, entry.route(ctx)) {
            if (!running) {
                running = true
                status.text = getString(R.string.MawCacheWorking)
                val label = java.lang.ref.WeakReference(status)
                SmartCacheCleaner.cleanNow { bytes, complete ->
                    running = false
                    label.get()?.text = title
                    val mb = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
                    val amount = if (bytes in 1L..10485L) "<" + mb.format(.01) else mb.format(bytes / 1048576.0)
                    val message = formatString(if (complete) R.string.MawCacheResult else R.string.MawCachePartial, amount)
                    Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                }
            }
        }, showChevron = false, onLabel = { status = it })
        MawSettingsUi.addCard(parent, row)
    }

    private fun fastStartStatus(context: Context): String {
        if (!MawFastStart.isEnabled()) return getString(R.string.MawPrefFastOff)
        if (!MawFastStart.isServiceRunning()) return getString(R.string.MawPrefFastStopped)
        val age = formatProcessAge(MawFastStart.processAgeMs())
        val note = if (MawFastStart.isBatteryExempt(context)) getString(R.string.MawPrefNoNotification) else getString(R.string.MawPrefWithNotification)
        return formatString(R.string.MawPrefWarm, age, note)
    }

    private fun fastStartDetail(context: Context): String {
        val sb = StringBuilder()
        sb.append(getString(R.string.MawPrefUptime)).append(" · ").append(formatProcessAge(MawFastStart.processAgeMs())).append('\n')
        sb.append(getString(R.string.MawPrefService)).append(" · ").append(if (MawFastStart.isServiceRunning()) getString(R.string.MawPrefRunning) else getString(R.string.MawPrefStopped)).append('\n')
        sb.append(getString(R.string.MawPrefBattery)).append(" · ")
            .append(if (MawFastStart.isBatteryExempt(context)) getString(R.string.MawPrefDisabled) else getString(R.string.MawPrefEnabled)).append('\n')
        sb.append(getString(R.string.MawPrefWallpaperMemory)).append(" · ")
            .append(if (MawConfig.boolValue("fast_start_trim")) getString(R.string.MawPrefReleased) else getString(R.string.MawPrefRetained))
        return sb.toString()
    }

    private fun formatProcessAge(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> formatString(R.string.MawPrefSeconds, s)
            s < 3600 -> formatString(R.string.MawPrefMinutes, s / 60)
            else -> formatString(R.string.MawPrefHours, s / 3600, (s % 3600) / 60)
        }
    }

    /**
     * Without the exemption the process can only be kept warm by a foreground service, which means a notification.
     * With it, the notification is not needed at all - which is why this button is worth offering next to the toggle.
     */
    private fun requestBatteryExemption(context: Context) {
        if (MawFastStart.isBatteryExempt(context)) {
            Toast.makeText(context, getString(R.string.MawPrefBatteryOff), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(context, getString(R.string.MawPrefBatteryError), Toast.LENGTH_SHORT).show()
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
        MawSetupLinks.bind(tv, "${MawSetupLinks.page(category)}/$key")
        MawSettingsUi.addCard(parent, tv)
    }

    private fun showRadarWordsDialog(context: Context) {
        val edit = EditText(context).apply {
            hint = getString(R.string.MawPrefWordsHint)
            setText(MawConfig.stringValue("exd_radar_words"))
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        AlertDialog.Builder(context)
            .setTitle(getString(R.string.MawPrefWordsTitle))
            .setView(edit)
            .setPositiveButton(getString(R.string.Save)) { _, _ ->
                MawConfig.setString("exd_radar_words", edit.text.toString().trim())
            }
            .setNegativeButton(getString(R.string.Cancel), null)
            .show()
    }

    private fun showSyncImportDialog(context: Context) {
        val edit = EditText(context).apply {
            hint = getString(R.string.MawPrefImportHint)
            minLines = 4
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        AlertDialog.Builder(context)
            .setTitle(getString(R.string.MawPrefImportTitle))
            .setView(edit)
            .setPositiveButton(getString(R.string.MawPrefImportAction)) { _, _ ->
                val input = edit.text.toString()
                importBackup(getString(R.string.MawPrefImportOK), getString(R.string.MawPrefImportError)) {
                    MawConfigBackup.prepareImport(input, sync = true)
                }
            }
            .setNegativeButton(getString(R.string.Cancel), null)
            .show()
    }
}
