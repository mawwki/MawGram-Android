package com.exteragram.messenger.maw.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.*
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.R
import org.telegram.messenger.LocaleController.getString
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Switch
import kotlin.math.max

/**
 * Central MawGram Features Hub — full working controls for ALL Stage 5 modules:
 * - 3D Onboarding Wizard (15 steps)
 * - Presets Store (catalog + import/export/backup)
 * - MawGram AI Agent (OpenCode / multi-provider streaming)
 * - AyuGram / Ghost Mode / Deleted Preservation / Edit History / Bypass Protection / TTL Saver
 * - Streamer Mode (Full + per-category + masking)
 * - Navigation (SideRail -> Mobile) & Quick Chats Bar
 * - LiteGram (all 10 switches + 1-click hide money & promo)
 * - Safety (Paste Guard, Link Hint) & Keyword Radar
 * - TG-WS-Proxy (loopback MTProto/WS proxy)
 * - PC-Compatible Settings Sync (qz_base64_v1)
 * - GitHub Releases Updater (SHA-256 verification)
 */
class MawHubPreferencesActivity : BaseFragment() {

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("Функции MawGram")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val glass = MawGlass.enabled()
        if (glass) MawGlassCards.applyHeader(actionBar)
        val scroll = MawSettingsScrollView(context).apply {
            isFillViewport = true
            if (!glass) setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(12f), dp(12f), dp(36f))
        }
        scroll.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))

        // 1. Quick Actions Card (Onboarding, Presets Store, AI Agent, Updates)
        val quickCard = createCard(context)
        addHeader(quickCard, "MawGram — Быстрый доступ")
        addActionRow(quickCard, "✨ Запустить 3D Мастер настройки (15 шагов)") {
            val act = parentActivity ?: return@addActionRow
            val decor = act.window?.decorView as? ViewGroup ?: return@addActionRow
            val wizard = MawOnboardingOverlay(act)
            decor.addView(wizard, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
        }
        addActionRow(quickCard, "🎨 Магазин пресетов оформления") {
            presentFragment(MawPresetsStoreActivity())
        }
        addActionRow(quickCard, "🧩 Настроить кнопки в шапке чатов") {
            MawHeaderButtonsView.showEditorDialog(context)
        }
        addActionRow(quickCard, "⬆️ Проверить обновления на GitHub (${MawUpdater.currentTag()})") {
            parentActivity?.let { MawUpdater.showUpdateDialog(it) }
        }
        addActionRow(quickCard, "💾 Сохранение конфигов (копии, экспорт/импорт)") {
            presentFragment(MawConfigBackupActivity())
        }
        addActionRow(quickCard, "💬 Поддержка MawGram — написать @${MawSettingsSync.BOT_USERNAME}") {
            openMawSupportBot(this)
        }
        root.addView(quickCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 2. AyuGram / Ghost Mode / TTL Saver
        val ayuCard = createCard(context)
        addHeader(ayuCard, "AyuGram и Режим призрака (Ghost Mode)")
        addToggle(ayuCard, "Включить все опции призрака", "ayu_ghost") { on ->
            MawConfig.setGhostAll(on)
        }
        addToggle(ayuCard, "Не читать сообщения (Ghost Read)", "ghost_read") {}
        addToggle(ayuCard, "Не просматривать истории (Ghost Stories)", "ghost_stories") {}
        addToggle(ayuCard, "Скрывать статус «В сети» (Ghost Online)", "ghost_online") {}
        addToggle(ayuCard, "Скрывать «Печатает...» (Ghost Typing)", "ghost_typing") {}
        addToggle(ayuCard, "Всегда оффлайн (Ghost Offline)", "ghost_offline") {}
        addToggle(ayuCard, "Читать после отправки ответа", "ayu_ghost_read_after") {}
        addToggle(ayuCard, "Сохранять удалённые сообщения", "ayu_keep_deleted") {}
        addToggle(ayuCard, "Полупрозрачные удалённые сообщения", "translucent_deleted") {}
        addToggle(ayuCard, "История редактирований сообщений", "ayu_edit_history") {}
        addToggle(ayuCard, "Обход защиты контента (пересылка/сохранение)", "ayu_bypass_protection") {}
        addToggle(ayuCard, "Автосохранение View Once (TTL Saver)", "exd_save_ttl") {}
        root.addView(ayuCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 3. Streamer Mode
        val streamerCard = createCard(context)
        addHeader(streamerCard, "Режим стримера (Streamer Mode)")
        addToggle(streamerCard, "Включить Streamer Mode", "streamer_mode") { MawStreamer.setActive(it) }
        addToggle(streamerCard, "Полное скрытие всех чатов", "streamer_full") {}
        addToggle(streamerCard, "Скрывать личные чаты (аватар)", "streamer_private_avatar") {}
        addToggle(streamerCard, "Скрывать личные чаты (имя)", "streamer_private_name") {}
        addToggle(streamerCard, "Скрывать личные чаты (текст)", "streamer_private_text") {}
        addToggle(streamerCard, "Скрывать группы (имя/текст)", "streamer_groups_text") {}
        addToggle(streamerCard, "Отключать уведомления при стриме", "streamer_notifications_off") {}
        root.addView(streamerCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 4. Quick Chats Bar & Mobile Navigation
        val navCard = createCard(context)
        addHeader(navCard, "Навигация и Quick Chats Bar")
        addToggle(navCard, "Включить панель быстрых чатов", "maw_quick_bar_enabled") {}
        addToggle(navCard, "Показывать имена под аватарками", "maw_quick_bar_show_names") {}
        addToggle(navCard, "Компактная панель навигации", "maw_rail_compact") {}
        addToggle(navCard, "Кнопка смены темы на панели", "maw_rail_show_theme") {}
        root.addView(navCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 5. LiteGram (all 10 switches + 1-click presets)
        val liteCard = createCard(context)
        addHeader(liteCard, "LiteGram — убрать лишние кнопки")
        addActionRow(liteCard, "🧹 Скрыть всё про деньги и промо (1 клик)") {
            MawLiteGram.hideAllMoneyAndPromo()
            Toast.makeText(context, "Деньги, звёзды, подарки, Premium и Business скрыты", Toast.LENGTH_SHORT).show()
        }
        addActionRow(liteCard, "↩️ Показать все кнопки обратно") {
            MawLiteGram.showAllBack()
            Toast.makeText(context, "Все кнопки возвращены", Toast.LENGTH_SHORT).show()
        }
        addToggle(liteCard, "Скрыть «Кошелёк» и TON", "maw_lite_hide_wallet") {}
        addToggle(liteCard, "Скрыть «Звёзды Telegram»", "maw_lite_hide_stars") {}
        addToggle(liteCard, getString(R.string.MawPrefLiteGifts), "maw_lite_hide_gifts") {}
        addToggle(liteCard, "Скрыть «Telegram Premium»", "maw_lite_hide_premium") {}
        addToggle(liteCard, "Скрыть «Telegram Business»", "maw_lite_hide_business") {}
        addToggle(liteCard, "Скрыть «Звонки» в меню", "maw_lite_hide_calls") {}
        addToggle(liteCard, "Скрыть «Контакты» в меню", "maw_lite_hide_contacts") {}
        addToggle(liteCard, "Скрыть «Создать группу/канал»", "maw_lite_hide_create") {}
        addToggle(liteCard, "Скрыть кнопку эмодзи в поле ввода", "maw_lite_hide_emoji_btn") {}
        addToggle(liteCard, "Скрыть кнопку вложений (скрепка)", "maw_lite_hide_attach_btn") {}
        root.addView(liteCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 6. Safety, Keyword Radar & Extras
        val safetyCard = createCard(context)
        addHeader(safetyCard, "Безопасность, Радар и Плюшки")
        addToggle(safetyCard, "Paste Guard (защита от утечки токенов/паролей)", "exd_paste_guard") {}
        addToggle(safetyCard, "Link Hint (предупреждение о подмене ссылок)", "exd_link_hint") {}
        addToggle(safetyCard, "Keyword Radar (отслеживание ключевых слов)", "exd_keyword_radar") {}
        addToggle(safetyCard, "Радар на своё имя и @username", "exd_radar_name") {}
        addActionRow(safetyCard, "🔎 Настроить слова для Keyword Radar") {
            showRadarWordsDialog(context)
        }
        addToggle(safetyCard, "Результаты опросов до голосования", "poll_results_before_voting") {}
        addToggle(safetyCard, "Безлимитные недавние стикеры", "unlimited_recent_stickers") {}
        addToggle(safetyCard, "Ускорение скачивания/загрузки (Boost)", "upload_boost") {}
        addToggle(safetyCard, "Локальный Premium без рекламы", "premium_no_ads") {}
        addToggle(safetyCard, "Фон в Message Shot (скриншоты сообщений)", "exd_shot_background") {}
        root.addView(safetyCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        // 7. TG-WS-Proxy & PC-Compatible Settings Sync
        val syncCard = createCard(context)
        addHeader(syncCard, "TG-WS-Proxy и Синхронизация с ПК MawGram")
        // this one is applied before the switch moves: a proxy pointed at a dead port cuts the connection
        addCheckedToggle(
            syncCard,
            "Встроенный TG-WS-Proxy (127.0.0.1:1443+)",
            MawConfig.boolValue("ws_proxy"),
            onCheck = { next -> MawWsProxy.setEnabled(next) },
            onRejected = {
                Toast.makeText(
                    context,
                    "WS-прокси не запущен на этом порту — Telegram продолжит работать напрямую",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
        addToggle(syncCard, "Включать API-ключи при синхронизации", "exd_sync_keys") {}
        addActionRow(syncCard, "📤 Экспорт настроек (формат PC qz_base64_v1)") {
            backupTask({ MawSettingsSync.exportSyncEnvelopeBase64() }) { encoded ->
                if (encoded == null) {
                    Toast.makeText(context, getString(R.string.MawPrefBackupError), Toast.LENGTH_SHORT).show()
                    return@backupTask
                }
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("MawGram Settings Sync", encoded))
                Toast.makeText(context, "Синхро-пакет скопирован (совместим с ПК MawGram)!", Toast.LENGTH_LONG).show()
            }
        }
        addActionRow(syncCard, "📥 Импорт настроек (из ПК или JSON)") {
            showSyncImportDialog(context)
        }
        root.addView(syncCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        val content = if (glass) MawGlassRootFrame(context).apply {
            addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
        } else scroll
        fragmentView = content
        return content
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
                val input = edit.text.toString()
                importBackup(getString(R.string.MawPrefImportOK), getString(R.string.MawPrefImportError)) {
                    MawConfigBackup.prepareImport(input, sync = true)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun createCard(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6f), 0, dp(6f))
        background = if (MawGlass.enabled()) MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE) else GradientDrawable().apply {
            cornerRadius = dpf2(max(MawGlass.cornerRadius(), 18).toFloat())
            setColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        }
    }

    private fun addHeader(parent: LinearLayout, title: String) {
        parent.addView(TextView(parent.context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
            setPadding(dp(16f), dp(10f), dp(16f), dp(6f))
        })
    }

    private fun addActionRow(parent: LinearLayout, title: String, onClick: () -> Unit) {
        parent.addView(TextView(parent.context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            setOnClickListener {
                MawBassSounds.play(MawBassSounds.Sound.CLICK)
                onClick()
            }
        })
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
        val sw = Switch(ctx).apply { setChecked(MawConfig.boolValue(key), false) }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(sw, LayoutHelper.createLinear(44, 28, Gravity.CENTER_VERTICAL))
        row.setOnClickListener {
            val next = !sw.isChecked
            sw.setChecked(next, true)
            MawConfig.setBool(key, next)
            onChanged(next)
        }
        parent.addView(row)
    }

    /**
     * A switch that moves only after [onCheck] accepted the change: the caller applies the setting itself, so a
     * rejected change leaves both the switch and the preference as they were.
     */
    private fun addCheckedToggle(
        parent: LinearLayout,
        title: String,
        checked: Boolean,
        onCheck: (Boolean) -> Boolean,
        onRejected: () -> Unit
    ) {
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
        val sw = Switch(ctx).apply { setChecked(checked, false) }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(sw, LayoutHelper.createLinear(44, 28, Gravity.CENTER_VERTICAL))
        row.setOnClickListener {
            val next = !sw.isChecked
            if (onCheck(next)) {
                sw.setChecked(next, true)
            } else {
                onRejected()
            }
        }
        parent.addView(row)
    }
}
