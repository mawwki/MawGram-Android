package com.exteragram.messenger.maw

import android.widget.Toast
import com.exteragram.messenger.maw.ui.MawCategoryPreferencesActivity
import com.exteragram.messenger.maw.ui.MawConfigBackupActivity
import com.exteragram.messenger.maw.ui.MawGlassPreferencesActivity
import com.exteragram.messenger.maw.ui.MawHubPreferencesActivity
import com.exteragram.messenger.maw.ui.MawMainPreferencesActivity
import com.exteragram.messenger.maw.ui.MawMediaEffectsPreferencesActivity
import com.exteragram.messenger.plugins.ui.PluginsActivity
import com.exteragram.messenger.preferences.GeneralPreferencesActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.LaunchActivity

/**
 * Deep links that open a MawGram settings screen directly:
 *
 *   t.me/MawGram-Android/setup            -> main MawGram settings grid
 *   t.me/MawGram-Android/setup/glass      -> glass / MD3 design screen
 *   t.me/MawGram-Android/setup/messages   -> Сообщения
 *   t.me/MawGram-Android/setup/privacy    -> Приватность
 *   t.me/MawGram-Android/setup/network    -> Сеть
 *   t.me/MawGram-Android/setup/updates    -> Обновления и синхронизация
 *   t.me/MawGram-Android/setup/other      -> Другое
 *   t.me/MawGram-Android/setup/effects    -> Обои, печать, звуки и котики
 *   t.me/MawGram-Android/setup/plugins    -> Плагины (Python, движок, проверка)
 *   t.me/MawGram-Android/setup/translate  -> Перевод (сервис, язык, весь чат)
 *   t.me/MawGram-Android/setup/presets    -> Магазин пресетов оформления
 *   t.me/MawGram-Android/setup/backup     -> Резервные копии настроек
 *   t.me/MawGram-Android/setup/setup      -> то же, что без хвоста (главный экран)
 *
 * Also accepts the same targets as ?target=... (or ?s=..., ?to=...) and through tg://resolve?domain=MawGram-Android&start=setup_<target>.
 */
object MawSetupLinks {

    const val CHANNEL_USERNAME = "MawGram-Android"
    const val SETUP_SEGMENT = "setup"
    const val START_PREFIX = "setup_"

    private val ALIASES: Map<String, String> = mapOf(
        "" to "main",
        "main" to "main",
        "home" to "main",
        "menu" to "main",
        "hub" to "main",
        "mawgram" to "main",
        "glass" to "glass",
        "md3" to "glass",
        "design" to "glass",
        "appearance" to "glass",
        "messages" to "messages",
        "chats" to "messages",
        "ghost" to "messages",
        "privacy" to "privacy",
        "streamer" to "privacy",
        "network" to "network",
        "proxy" to "network",
        "faststart" to "network",
        "updates" to "updates",
        "update" to "updates",
        "sync" to "updates",
        "other" to "other",
        "misc" to "other",
        "litegram" to "other",
        "effects" to "effects",
        "media" to "effects",
        "wallpapers" to "effects",
        "presets" to "presets",
        "store" to "presets",
        "plugins" to "plugins",
        "plugin" to "plugins",
        "python" to "plugins",
        "translate" to "translate",
        "translation" to "translate",
        "perevod" to "translate",
        "backup" to "backup",
        "config" to "backup",
        "configs" to "backup",
        "save" to "backup"
    )

    /** Normalises a raw target name to one of the canonical screens, or null when it is unknown. */
    @JvmStatic
    fun normalize(raw: String?): String? {
        val key = raw?.trim()?.trim('/')?.lowercase()?.replace('-', '_') ?: ""
        val direct = ALIASES[key]
        if (direct != null) return direct
        // allow "glass_settings", "messages_screen" and similar suffixes
        for ((alias, target) in ALIASES) {
            if (alias.isNotEmpty() && (key.startsWith(alias) || key.endsWith(alias))) {
                return target
            }
        }
        return null
    }

    /**
     * Returns true when [segments] is the t.me/MawGram-Android/setup/... link shape. The returned target may be
     * empty when the link points at the setup root ("" -> main screen).
     */
    @JvmStatic
    fun matchPath(segments: List<String>): String? {
        if (segments.size < 2) return null
        if (!segments[0].equals(CHANNEL_USERNAME, ignoreCase = true)) return null
        if (!segments[1].equals(SETUP_SEGMENT, ignoreCase = true)) return null
        return if (segments.size >= 3) segments[2] else ""
    }

    /**
     * Handles a t.me/MawGram-Android/setup/... (or tg://resolve?...&start=setup_...) link that is already known to
     * be a setup link. Returns true so the caller does not fall through to generic username resolution.
     */
    @JvmStatic
    fun handle(rawTarget: String?): Boolean {
        val target = normalize(rawTarget) ?: "main"
        AndroidUtilities.runOnUIThread {
            try {
                open(target)
            } catch (t: Throwable) {
                FileLog.e("MawSetupLinks: cannot open $target", t)
            }
        }
        return true
    }

    private fun open(target: String) {
        val activity = LaunchActivity.instance ?: return
        // Never put a settings screen over the passcode screen: if the app is locked, the link is dropped
        if (isLocked()) return
        val fragment: BaseFragment = when (target) {
            "glass" -> MawGlassPreferencesActivity()
            "messages" -> MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_MESSAGES)
            "privacy" -> MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_PRIVACY)
            "network" -> MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_NETWORK)
            "updates" -> MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_UPDATES)
            "other" -> MawCategoryPreferencesActivity(MawCategoryPreferencesActivity.CAT_OTHER)
            "effects" -> MawMediaEffectsPreferencesActivity()
            "plugins" -> PluginsActivity()
            "translate" -> GeneralPreferencesActivity()
            "presets" -> MawPresetsStoreActivity()
            "backup" -> MawConfigBackupActivity()
            else -> MawMainPreferencesActivity()
        }
        val last = LaunchActivity.getSafeLastFragment()
        // When a MawGram settings screen is already on top, replace it instead of stacking screens.
        // The replacement keeps the normal slide animation: forceWithoutAnimation leaves the previous
        // screen's action bar title half-faded behind the translucent glass bar.
        val fromMawSettings = last is MawMainPreferencesActivity || last is MawCategoryPreferencesActivity ||
            last is MawGlassPreferencesActivity || last is MawMediaEffectsPreferencesActivity ||
            last is MawPresetsStoreActivity || last is MawConfigBackupActivity || last is MawHubPreferencesActivity ||
            last is PluginsActivity || last is GeneralPreferencesActivity
        if (activity.presentFragment(fragment, fromMawSettings, false)) {
            try {
                Toast.makeText(activity, "MawGram: настройки «${titleOf(target)}»", Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
            }
        }
    }

    private fun isLocked(): Boolean {
        if (org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter) return true
        return org.telegram.messenger.SharedConfig.passcodeHash.isNotEmpty() &&
            org.telegram.messenger.SharedConfig.appLocked
    }

    private fun titleOf(target: String): String = when (target) {
        "glass" -> "Оформление"
        "messages" -> "Сообщения"
        "privacy" -> "Приватность"
        "network" -> "Сеть"
        "updates" -> "Обновления"
        "other" -> "Другое"
        "effects" -> "Эффекты"
        "plugins" -> "Плагины"
        "translate" -> "Перевод"
        "presets" -> "Пресеты"
        "backup" -> "Сохранение конфигов"
        else -> "Главная"
    }
}
