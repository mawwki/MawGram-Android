package com.exteragram.messenger.maw

import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import com.exteragram.messenger.maw.ui.MawCustomizationPreferencesActivity
import com.exteragram.messenger.maw.ui.MawGiftPreferencesActivity
import com.exteragram.messenger.preferences.utils.SettingsRegistry
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import com.exteragram.messenger.maw.ui.MawCategoryPreferencesActivity
import com.exteragram.messenger.maw.ui.MawConfigBackupActivity
import com.exteragram.messenger.maw.ui.MawGlassPreferencesActivity
import com.exteragram.messenger.maw.ui.MawHubPreferencesActivity
import com.exteragram.messenger.maw.ui.MawMainPreferencesActivity
import com.exteragram.messenger.maw.ui.MawMediaEffectsPreferencesActivity
import com.exteragram.messenger.plugins.ui.PluginsActivity
import com.exteragram.messenger.preferences.GeneralPreferencesActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildVars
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
        "ghost" to "privacy",
        "privacy" to "privacy",
        "streamer" to "privacy",
        "network" to "network",
        "proxy" to "network",
        "faststart" to "optimization",
        "updates" to "updates",
        "update" to "updates",
        "sync" to "transfer",
        "other" to "other",
        "misc" to "other",
        "litegram" to "navigation",
        "effects" to "effects",
        "media" to "effects",
        "wallpapers" to "wallpapers",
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
        "save" to "backup",
        "telegram" to "telegram", "customize" to "customize", "gift" to "gift", "setting" to "setting"
    )

    private val pages = listOf("messages", "privacy", "network", "updates", "other",
        "visual", "guard", "input", "navigation", "notifications", "ai", "transfer", "optimization")
    fun page(category: Int): String = pages[category]

    private val systemRows = mapOf(
        1 to "account", 2 to "chats", 3 to "privacy", 5 to "alerts", 6 to "data", 7 to "folders",
        8 to "devices", 9 to "power", 10 to "language", 11 to "premium", 12 to "stars", 13 to "earnings",
        15 to "business", 16 to "gift", 17 to "support", 18 to "faq", 19 to "policy", 23 to "features",
        24 to "round-video", 25 to "wallet", 26 to "audio", 27 to "header", 20 to "logs", 21 to "last-logs", 22 to "clear-logs"
    )

    @JvmStatic fun settingsUrl(id: Int): String? {
        val route = if (id == -1) "main" else "telegram/" + (systemRows[id] ?: return null)
        return "https://t.me/$CHANNEL_USERNAME/setup/$route"
    }

    private val requested = java.util.WeakHashMap<BaseFragment, String>()
    private val routes = java.util.WeakHashMap<View, String>()
    private val slug = Regex("[a-zA-Z0-9_-]{1,100}")

    @JvmStatic fun normalize(raw: String?): String? {
        val parts = raw.orEmpty().trim('/').split('/')
        if (parts.size == 3) {
            if (!parts[0].equals("telegram", true) || MawNativeSettings.find(parts[1]) == null ||
                !slug.matches(parts[2])) return null
            return "telegram/${parts[1]}/${parts[2]}"
        }
        if (parts.size > 2) return null
        val name = parts.first().lowercase()
        val page = ALIASES[name] ?: name.takeIf { it in pages } ?: return null
        return if (parts.size == 1) page else {
            val key = parts[1].takeIf { slug.matches(it) } ?: return null
            when {
                page == "visual" && key == "MawOptimization" -> "optimization"
                page == "visual" && key == "MawPrefPresets" -> "presets"
                page == "network" && (key == "MawPerformance" || key in setOf("fast_start", "fast_start_trim", "startup", "battery")) -> "optimization/$key"
                page == "input" && key in setOf("maw_quick_bar_enabled", "maw_quick_bar_show_names") -> "navigation/$key"
                page == "other" && (key.startsWith("maw_lite_") || key in setOf("hide", "restore")) -> "navigation/$key"
                else -> "$page/$key"
            }
        }
    }

    @JvmStatic fun matchPath(segments: List<String>): String? {
        if (segments.size !in 2..5 || !segments[0].equals(CHANNEL_USERNAME, true) ||
            !segments[1].equals(SETUP_SEGMENT, true) || segments.drop(2).any { !slug.matches(it) }) return null
        val path = segments.drop(2).joinToString("/")
        return if (segments.size == 5) normalize(path) else path
    }

    /** Route keys are explicit, never derived from translated text, current values or user data. */
    fun bind(view: View, route: String) {
        routes[view] = route
        // Canvas strips handle taps in onTouchEvent, so they bypass View's usual long-click timer.
        val custom = view !is ViewGroup && view !is android.widget.TextView && !view.isClickable
        if (custom) {
            var copied = false
            var x = 0f
            var y = 0f
            val slop = android.view.ViewConfiguration.get(view.context).scaledTouchSlop
            val hold = Runnable { if (view.isAttachedToWindow) copied = view.performLongClick() }
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        copied = false
                        x = event.x
                        y = event.y
                        v.postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    android.view.MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(x-event.x) > slop || kotlin.math.abs(y-event.y) > slop)
                        v.removeCallbacks(hold)
                    else -> v.removeCallbacks(hold)
                }
                copied && event.actionMasked == android.view.MotionEvent.ACTION_UP
            }
        }
        view.setOnLongClickListener {
            if (AndroidUtilities.addToClipboard("https://t.me/$CHANNEL_USERNAME/setup/$route")) {
                Toast.makeText(it.context, LocaleController.getString(R.string.LinkCopied), Toast.LENGTH_SHORT).show()
            }
            true
        }
    }

    fun locate(host: BaseFragment, root: View) {
        val target = requested[host] ?: return
        fun find(v: View): View? {
            if (routes[v] == target) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        val row = find(root) ?: return
        requested.remove(host)
        row.post {
            if (!row.isAttachedToWindow) return@post
            val rect = android.graphics.Rect(0, -AndroidUtilities.dp(96f), row.width, row.height + AndroidUtilities.dp(72f))
            row.requestRectangleOnScreen(rect, true)
            row.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
            val highlight = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(14f).toFloat()
                setColor(MawGlass.withAlpha(MawGlass.accentColor(), 65))
                setStroke(AndroidUtilities.dp(2f), MawGlass.accentColor())
                setBounds(0, 0, row.width, row.height)
            }
            row.overlay.add(highlight)
            row.postDelayed({ row.overlay.remove(highlight) }, 1800L)
        }
    }

    /**
     * Handles a t.me/MawGram-Android/setup/... (or tg://resolve?...&start=setup_...) link that is already known to
     * be a setup link. Returns true so the caller does not fall through to generic username resolution.
     */
    @JvmStatic
    fun handle(rawTarget: String?): Boolean {
        val target = normalize(rawTarget) ?: return true
        val screen = if (target == "plugins" && BuildVars.IS_LITE_VERSION) "main" else target
        AndroidUtilities.runOnUIThread {
            try {
                open(screen)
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
        val page = target.substringBefore('/')
        val key = target.substringAfter('/', "")
        if (page == "setting" && key.isNotEmpty()) {
            SettingsRegistry.getInstance().handleLink(key, null)
            return
        }
        val fragment: BaseFragment = when (page) {
            in pages -> MawCategoryPreferencesActivity(pages.indexOf(page))
            "telegram" -> if ('/' in key) {
                val destination = MawNativeSettings.find(key.substringBefore('/')) ?: return
                destination.open(key.substringAfter('/'))
            } else org.telegram.ui.SettingsActivity().apply {
                setupRowId = systemRows.entries.firstOrNull { it.value == key }?.key ?: 0
            }
            "glass" -> MawGlassPreferencesActivity()
            "customize" -> MawCustomizationPreferencesActivity()
            "gift" -> MawGiftPreferencesActivity()
            "effects" -> MawMediaEffectsPreferencesActivity(MawMediaEffectsPreferencesActivity.sectionForRoute(key))
            "wallpapers" -> MawMediaEffectsPreferencesActivity(MawMediaEffectsPreferencesActivity.WALLPAPERS)
            "plugins" -> PluginsActivity()
            "translate" -> GeneralPreferencesActivity(GeneralPreferencesActivity.Section.TRANSLATION)
            "presets" -> MawPresetsStoreActivity()
            "backup" -> MawConfigBackupActivity()
            else -> MawMainPreferencesActivity()
        }
        if (key.isNotEmpty() && page != "telegram") requested[fragment] = target
        val last = LaunchActivity.getSafeLastFragment()
        // When a MawGram settings screen is already on top, replace it instead of stacking screens.
        // The replacement keeps the normal slide animation: forceWithoutAnimation leaves the previous
        // screen's action bar title half-faded behind the translucent glass bar.
        val fromMawSettings = last is MawMainPreferencesActivity || last is MawCategoryPreferencesActivity ||
            last is MawGlassPreferencesActivity || last is MawMediaEffectsPreferencesActivity ||
            last is MawPresetsStoreActivity || last is MawConfigBackupActivity || last is MawHubPreferencesActivity ||
            last is PluginsActivity || last is GeneralPreferencesActivity
        activity.presentFragment(fragment, fromMawSettings || last is MawCustomizationPreferencesActivity, false)
    }

    private fun isLocked(): Boolean {
        if (org.telegram.messenger.SharedConfig.isWaitingForPasscodeEnter) return true
        return org.telegram.messenger.SharedConfig.passcodeHash.isNotEmpty() &&
            org.telegram.messenger.SharedConfig.appLocked
    }
}
