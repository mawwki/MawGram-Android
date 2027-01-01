package com.exteragram.messenger.maw

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import java.util.concurrent.FutureTask
import com.exteragram.messenger.*
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap

/**
 * 1:1 port of Telegram/SourceFiles/extera/extera_config.h & extera_config.cpp (Defaults & Config).
 * Single source of truth for all MawGram / exDesktop keys and default values.
 */
object MawConfig {

    private const val FILE_NAME = "mawgram_config.json"
    private const val SAVE_DELAY_MS = 1000L

    fun interface ChangeListener {
        fun onConfigChanged(key: String)
    }

    @JvmField
    val DEFAULTS: Map<String, Any> = linkedMapOf(
        "md3_switches_muted" to true,
        "translate_button" to true,
        "translate_chats" to false,
        "translate_provider" to 0,
        "smooth_scroll_speed" to 1,
        "translate_target" to "",
        "translate_follow_app" to false,
        "translate_skip" to "",
        "disable_number_rounding" to false,
        "time_with_seconds" to true,
        "filter_zalgo" to true,
        "download_boost" to 2,
        "upload_boost" to true,
        "relative_last_seen" to false,
        "hide_phone" to true,
        "hide_phone_mode" to 0,
        "ayu_features" to true,
        "ayu_ghost" to false,
        "ayu_ghost_read" to true,
        "ayu_ghost_stories" to true,
        "ayu_ghost_online" to true,
        "ayu_ghost_typing" to true,
        "ayu_ghost_offline" to true,
        "ayu_ghost_read_after" to true,
        "ayu_save_deleted" to true,
        "ghost_read" to false,
        "ghost_stories" to false,
        "ghost_online" to false,
        "ghost_typing" to false,
        "ghost_offline" to false,
        "ayu_keep_deleted" to true,
        "plugins_guard" to 0,
        "ai_chat_main" to true,
        "ayu_edit_history" to false,
        "guard_llm_provider" to 0,
        "guard_llm_key" to "",
        "guard_llm_model" to "",
        "port_llm_provider" to 0,
        "port_llm_key" to "",
        "port_llm_model" to "",
        "port_llm_endpoint" to "",
        "port_llm_mode" to 0,
        "guard_model_check" to 0,
        "guard_model_version" to "",
        "plugins_guard_blocked" to "",
        "ayu_save_bots" to true,
        "ayu_bypass_protection" to true,
        "deleted_mark" to 2,
        "translucent_deleted" to true,
        "disable_colorful_replies" to false,
        "install_conf" to "ayu=0",
        "show_id_dc" to 1,
        "hide_archive" to false,

        // Warm start: keep the process alive after the user leaves, so the next launch skips Application.onCreate
        // and the loading of the 11 dex files. Off by default - it trades a little idle memory for launch time.
        "fast_start" to false,
        "fast_start_trim" to true,

        "avatar_corners" to 28,
        "single_corner_radius" to true,
        "hide_status" to false,
        "hide_stories" to false,
        "sender_mini_avatars" to false,
        "folder_title_style" to 0,
        "folder_counter" to 0,
        "hide_all_chats" to false,
        "streamer_mode" to false,
        "streamer_full" to false,
        "streamer_capture" to 0,
        "menu_order" to "",
        "menu_hidden" to "",
        "streamer_name" to true,
        "streamer_avatar" to true,
        "streamer_profile" to true,
        "streamer_private" to true,
        "streamer_channels" to true,
        "streamer_phone" to 0,
        "streamer_username" to 0,
        "streamer_id" to 0,
        "streamer_private_avatar" to true,
        "streamer_private_name" to true,
        "streamer_private_text" to true,
        "streamer_bots_avatar" to true,
        "streamer_bots_name" to true,
        "streamer_bots_text" to true,
        "streamer_groups_avatar" to true,
        "streamer_groups_name" to true,
        "streamer_groups_text" to true,
        "streamer_channels_avatar" to false,
        "streamer_channels_name" to false,
        "streamer_channels_text" to true,
        "streamer_shown" to "",
        "streamer_hidden" to "",
        "streamer_notifications_off" to true,
        "streamer_everywhere" to false,
        "streamer_presets" to "",
        "streamer_hotkey" to "",
        "streamer_hotkey_shot" to "",
        "feed_in_menu" to true,
        "feed_wide_posts" to true,
        "wide_posts_group" to true,
        "feed_unread_counter" to true,
        "feed_include_archived" to true,
        "feed_hidden" to "",
        "feed_categories" to "",
        "feed_category" to 0,
        "system_emoji" to false,

        "sticker_size" to 14,
        "sticker_time" to 0,
        "unlimited_recent_stickers" to true,
        "hide_reactions_private" to false,
        "hide_reactions_groups" to false,
        "hide_reactions_channels" to false,
        "double_click_incoming" to 0,
        "double_click_outgoing" to 0,
        "right_click_incoming" to 5,
        "right_click_outgoing" to 5,
        "disable_notification_delay" to false,
        "maw_md3_popup" to false,
        "cat_notify" to false,
        "disable_telegram_ai" to false,
        "disable_greeting_sticker" to false,
        "comma_after_mention" to false,
        "hide_copy_toast" to false,
        "capture_protection" to false,
        "sbx_leak_tokens" to false,
        "profile_music_cover" to true,
        "exd_profile_music_card" to true,
        "keep_locally_peers" to "",
        "chars_counter" to true,
        "maw_document_preview" to false,
        "maw_protect_screen" to false,
        "select_service" to true,
        "gif_bot" to "",
        "favorite_emoji" to "",
        "auto_update" to 1,
        "plugins_no_auto_safe" to false,
        "plugins_dev_server" to false,
        "quote_reply" to false,
        "margy_streaks" to true,
        "maw_smart_cache_enabled" to true,
        "maw_smart_cache_limit_mb" to 1024,
        "maw_smart_cache_days" to 3,
        "margy_markup" to false,
        "maw_share_other_account" to false,
        "name_accent" to false,
        "inline_math" to true,
        "hide_send_as" to false,
        "remove_message_tail" to false,
        "edited_icon" to true,
        "online_indicator" to true,
        "forward_count" to true,
        "hide_share_button" to false,
        "menu_copy_photo" to true,
        "menu_save" to true,
        "menu_repeat" to false,
        "menu_quick_row" to true,
        "menu_quick_items" to "reply,delete,copy,forward,pin",
        "menu_history" to true,
        "menu_details" to true,
        "always_send_hd" to true,
        "video_seek_step" to 5,
        "prefer_original_quality" to true,
        "pause_on_minimize_video" to false,
        "pause_on_minimize_voice" to false,
        "pause_on_minimize_round" to false,

        "md3_switches" to true,
        "md3_sliders" to true,
        "material_design" to true,
        "md3" to true,
        "md3_google_sans" to true,
        "md3_grouped" to true,
        "md3_icons" to true,
        "smooth_scroll" to true,
        "exd_text_preview" to true,
        "md3_intro_shown" to false,
        "md3_rounded_selection" to true,
        "md3_floating_field" to true,
        "md3_drawer_corners" to true,
        "md3_expressive" to true,
        "exd_sync_auto" to false,
        "exd_sync_keys" to false,
        "exd_sync_date" to 0,
        "exd_presets_changed" to 0,
        "exd_update_beta" to false,
        "exd_update_skip" to "",
        "custom_chat_themes" to true,
        "app_icon" to "",
        "app_icon_square" to false,
        "full_members" to true,
        "ws_proxy" to false,
        "ws_proxy_secret" to "",
        "ws_proxy_port" to 0,
        "ws_proxy_dc_ip" to "",
        "ws_proxy_buf_kb" to 256,
        "ws_proxy_pool" to 4,
        "ws_proxy_cf" to true,
        "ws_proxy_cf_domain" to "",
        "ws_proxy_cf_worker" to "",
        "ws_proxy_h2" to true,
        "ws_proxy_secure" to true,
        "ws_proxy_fake_tls" to "",
        "ws_proxy_log" to false,
        "welcome_shown" to false,
        "wizard_shown" to true,
        "changelog_seen" to 700400402,
        "notify_sound" to "",
        "ringtone_sound" to "",
        "cats_enabled" to true,
        "cats_skin" to 1,
        "cats_count" to 5,
        "cats_size" to 115,
        "cats_speed" to 100,
        "cats_jump_height" to 115,
        "cats_jump_chance" to 100,
        "cats_wave_amp" to 100,
        "cats_opacity" to 100,
        "cats_direction" to 0,
        "cats_scenes" to true,
        "cats_interactions" to true,
        "cats_pingpong" to true,
        "cats_scope" to 0,
        "local_premium_emoji" to true,
        "local_premium" to false,
        "premium_no_ads" to true,
        "transcribe_provider" to 0,
        "premium_wizard_shown" to false,
        "poll_results_before_voting" to true,
        "bottom_button" to 0,
        "exd_round_size" to 0,
        "maw_header_buttons" to MawHeaderButtonsView.DEFAULT_BUTTONS,
        "wide_posts" to false,
        "ai_chat_key" to "",
        "ai_chat_model" to 0,
        "ai_chat_role" to 0,
        "ai_chat_history" to 3,
        "ai_chat_streaming" to true,
        "ai_chat_temperature" to 10,
        "plugins_enabled" to true,
        "plugins_pinned" to "",
        "plugins_developer_mode" to true,
        "plugins_compact_view" to false,
        "plugins_window_sort" to 0,
        "exd_paste_guard" to true,
        "maw_secret_typing_hint" to true,
        "exd_link_hint" to true,
        "exd_keyword_radar" to false,
        "exd_noise_collapse" to false,
        "exd_shot_background" to true,
        "exd_save_ttl" to false,
        "exd_radar_name" to true,
        "exd_radar_words" to "",
        "ai_chat_llm_provider" to 12,
        "ai_chat_llm_key" to "",
        "ai_chat_llm_model" to "opencode/big-pickle",
        "ai_chat_llm_endpoint" to "",
        "plugins_unknown_sources" to true,
        "plugins_safe_mode" to false,
        "plugins_guard_level" to 2,
        "maw_guard_strict" to false,
        "maw_guard_block_network" to false,
        "maw_guard_block_files" to false,
        "maw_guard_block_account" to false,
        "maw_guard_block_messages" to false,
        "maw_guard_block_device" to false,


        // MawGram Glass + MD3E
        "maw_glass" to true,
        "maw_base_md3" to false,
        "maw_frameless" to true,
        "maw_glass_blur" to 30,
        "maw_glass_opacity" to 42,
        "maw_glass_bubble_opacity" to 54,
        "maw_glass_border" to true,
        "maw_glass_unified_bg" to true,
        "maw_glass_radius" to 18,
        "maw_accent_color" to "#A6979C",
        "maw_installed_tag" to "",
        "maw_anim_enabled" to true,
        "maw_anim_intensity" to 2,
        "maw_anim_speed" to 100,
        "maw_anim_hover" to true,
        "maw_anim_messages" to true,
        "maw_anim_splash" to true,
        "maw_avatar_shape" to 1,
        "maw_bg_shape" to 0,
        "maw_bg_accent_tint" to true,
        "maw_bg_figures_enabled" to true,
        "maw_bg_gradient_enabled" to false,
        "maw_bg_gradient_start" to "#6C5CE7",
        "maw_bg_gradient_end" to "#00BCD4",
        "maw_bg_gradient_angle" to 135,
        "maw_onboarding_done" to false,
        "maw_live_wallpaper" to 0,
        "maw_studio_bg_style" to 0,
        "maw_studio_bg_fps" to 60,
        "maw_studio_bg_speed" to 100,
        "maw_studio_bg_theme" to 0,
        "maw_studio_bg_accent" to "",
        "maw_anim_fps" to 60,
        "maw_motion_blur" to true,
        "maw_avatar_rotate" to false,
        "maw_hide_chatlist_avatars" to false,
        "maw_opt_static_md3e" to false,
        "maw_bass_sounds" to false,
        "maw_bass_volume" to 70,
        "maw_bass_sound_scroll" to true,
        "maw_bass_sound_click" to true,
        "maw_bass_sound_send" to true,
        "maw_bass_sound_switch" to true,
        "maw_bass_sound_open" to true,
        "maw_bass_sound_back" to true,

        // Typing animation
        "maw_typing_anim" to true,
        "maw_typing_erase_anim" to true,
        "maw_typing_style" to 0,
        "maw_typing_color_mode" to 0,
        "maw_typing_smooth_caret" to true,
        "maw_typing_speed" to 100,
        "maw_typing_intensity" to 100,
        "maw_typing_size" to 100,

        // Video background
        "maw_video_bg_enabled" to false,
        "maw_video_bg_path" to "",
        "maw_video_bg_dim" to 25,
        "maw_video_bg_blur" to 0,
        "maw_video_bg_speed" to 100,
        "maw_video_bg_fps" to 30,
        "maw_video_bg_fit" to 0,
        "maw_video_bg_zoom" to 100,
        "maw_video_bg_tint" to 15,
        "maw_video_bg_saturation" to 100,
        "maw_video_bg_flip" to false,
        "maw_video_bg_pause_inactive" to true,

        // Quick chats bar
        "maw_quick_bar_enabled" to false,
        "maw_quick_bar_show_names" to true,
        "maw_quick_bar_peers" to "",

        // LiteGram
        "maw_lite_hide_wallet" to false,
        "maw_lite_hide_stars" to false,
        "maw_lite_hide_gifts" to false,
        "maw_lite_hide_premium" to false,
        "maw_lite_hide_business" to false,
        "maw_lite_hide_calls" to false,
        "maw_lite_hide_contacts" to false,
        "maw_lite_hide_create" to false,
        "maw_lite_hide_emoji_btn" to false,
        "maw_lite_hide_attach_btn" to false,

        // Side rail / Mobile adaptive navigation
        "maw_radial_menu" to false,
        "maw_rail_header" to false,
        "maw_rail_items" to "chats,contacts,calls,saved,plugins,ai,settings",
        "maw_rail_bottom_items" to "",
        "maw_rail_nav_pos" to 0,
        "maw_rail_show_menu" to true,
        "maw_rail_show_theme" to false,
        "maw_rail_show_edit" to true,
        "maw_rail_compact" to false
    )

    @JvmField
    val GHOST_KEYS: List<String> = listOf(
        "ghost_read",
        "ghost_stories",
        "ghost_online",
        "ghost_typing",
        "ghost_offline"
    )

    private val values = ConcurrentHashMap<String, Any>()
    private val listeners = CopyOnWriteArrayList<ChangeListener>()
    private val ghostReadAllowed = ConcurrentHashMap.newKeySet<Long>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { saveAsync() }
    private val lock = Any()
    private val writeLock = Any()
    private var revision = 0L
    @Volatile private var savedRevision = 0L
    @Volatile private var loaded = false
    @Volatile private var pendingLoad: FutureTask<Map<String, Any>>? = null

    /** Start before native/class initialization. Never publish a partially populated configuration. */
    @JvmStatic
    fun preload() {
        if (loaded || pendingLoad != null) return
        val context = ApplicationLoader.applicationContext ?: return
        synchronized(lock) {
            if (loaded || pendingLoad != null) return
            val task = FutureTask { readConfig(context) }
            pendingLoad = task
            Thread(task, "MawConfig-Read").start()
        }
    }

    private fun readConfig(context: Context): Map<String, Any> {
        val file = File(context.filesDir, FILE_NAME)
        val atomic = AtomicFile(file)
        return try {
            val raw = atomic.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
            val obj = JSONObject(raw)
            val parsed = HashMap<String, Any>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.opt(key)
                if (value != null && value !== JSONObject.NULL) parsed[key] = value
            }
            parsed
        } catch (_: java.io.FileNotFoundException) {
            emptyMap()
        } catch (e: Exception) {
            // FileLog depends on AndroidUtilities, which may itself be waiting for these values.
            org.telegram.messenger.PrivateLog.w(e)
            runCatching { file.copyTo(File(file.parentFile, "$FILE_NAME.corrupt"), overwrite = true) }
            emptyMap()
        }
    }

    @JvmStatic
    fun init() {
        ensureLoaded()
        MawGlass.syncMd3Palette()
        syncToExteraConfig()
    }

    private fun ensureLoaded() {
        if (loaded) return
        preload()
        val task = pendingLoad ?: return // The application context may not yet be attached.
        var interrupted = false
        try {
            while (true) {
                try {
                    val parsed = task.get()
                    synchronized(lock) {
                        if (loaded) return
                        for ((key, value) in parsed) values.putIfAbsent(key, value)
                        loaded = true
                        pendingLoad = null
                    }
                    return
                } catch (_: InterruptedException) {
                    interrupted = true
                } catch (e: java.util.concurrent.ExecutionException) {
                    synchronized(lock) {
                        if (pendingLoad === task) pendingLoad = null
                    }
                    org.telegram.messenger.PrivateLog.w(e.cause)
                    return
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    @JvmStatic fun smartCacheEnabled(): Boolean = boolValue("maw_smart_cache_enabled")
    @JvmStatic fun smartCacheLimitMb(): Int = when (val value = intValue("maw_smart_cache_limit_mb")) {
        512, 1024, 2048, 4096 -> value
        else -> 1024
    }
    @JvmStatic fun smartCacheDays(): Int = when (val value = intValue("maw_smart_cache_days")) {
        1, 3, 7 -> value
        else -> 3
    }

    internal fun snapshotValues(): Map<String, Any> {
        ensureLoaded()
        return synchronized(lock) { DEFAULTS + values }
    }

    @JvmStatic
    fun boolValue(key: String): Boolean {
        ensureLoaded()
        val v = values[key] ?: DEFAULTS[key]
        return when (v) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            else -> false
        }
    }

    @JvmStatic
    fun intValue(key: String): Int {
        ensureLoaded()
        val v = values[key] ?: DEFAULTS[key]
        return when (v) {
            is Number -> v.toInt()
            is Boolean -> if (v) 1 else 0
            is String -> v.toIntOrNull() ?: 0
            else -> 0
        }
    }

    @JvmStatic
    fun stringValue(key: String): String {
        ensureLoaded()
        val v = values[key] ?: DEFAULTS[key]
        return v?.toString() ?: ""
    }

    @JvmStatic
    fun isBoolKey(key: String): Boolean = DEFAULTS[key] is Boolean

    @JvmStatic
    fun hasKey(key: String): Boolean = DEFAULTS.containsKey(key)

    @JvmStatic
    fun setBool(key: String, value: Boolean) = setValue(key, value)

    @JvmStatic
    fun setInt(key: String, value: Int) = setValue(key, value)

    @JvmStatic
    fun setString(key: String, value: String) = setValue(key, value)

    @JvmStatic
    fun setValue(key: String, value: Any) {
        setValues(mapOf(key to value))
    }

    @JvmStatic
    fun setValues(updates: Map<String, Any>) {
        ensureLoaded()
        val changed = synchronized(lock) {
            updates.filter { (key, value) -> storeLocked(key, value) }.keys.toList()
        }
        if (changed.isEmpty()) return
        if (changed.any { it.startsWith("maw_") || it.startsWith("md3") }) MawGlass.refreshFastCache()
        scheduleSave()
        changed.forEach { key ->
            bridgeKeyToExtera(key)
            notifyListeners(key)
        }
    }

    private fun storeLocked(key: String, value: Any): Boolean {
        if (DEFAULTS[key] == value) {
            if (values.remove(key) == null) return false
        } else {
            if (values[key] == value) return false
            values[key] = value
        }
        revision++
        return true
    }

    private fun scheduleSave() {
        mainHandler.removeCallbacks(saveRunnable)
        mainHandler.postDelayed(saveRunnable, SAVE_DELAY_MS)
    }

    @JvmStatic
    fun saveAsync() {
        mainHandler.removeCallbacks(saveRunnable)
        if (synchronized(lock) { savedRevision == revision }) return
        org.telegram.messenger.Utilities.globalQueue.postRunnable {
            if (synchronized(lock) { savedRevision != revision }) saveNow()
        }
    }

    /** Explicit synchronous flush for workers. Take the snapshot inside the writer lock so
     * an earlier request cannot overwrite the result of a more recent flush. */
    @JvmStatic
    fun saveNow() {
        saveBlocking()
    }

    internal fun saveBlocking(): Boolean {
        ensureLoaded()
        if (!loaded) return false
        val context = ApplicationLoader.applicationContext ?: return false
        return synchronized(writeLock) {
            val generation = synchronized(lock) { revision }
            val file = AtomicFile(File(context.filesDir, FILE_NAME))
            var stream: java.io.FileOutputStream? = null
            try {
                val data = exportJsonString(pretty = true).toByteArray(Charsets.UTF_8)
                stream = file.startWrite()
                stream.write(data)
                file.finishWrite(stream)
                savedRevision = generation
                true
            } catch (e: Exception) {
                file.failWrite(stream)
                FileLog.e("MawConfig save error", e)
                false
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun exportJsonString(pretty: Boolean = true): String {
        ensureLoaded()
        val obj = JSONObject()
        synchronized(lock) {
            for ((k, v) in values) {
                obj.put(k, v)
            }
        }
        return if (pretty) obj.toString(2) else obj.toString()
    }

    @JvmStatic
    fun exportJsonObject(): JSONObject {
        ensureLoaded()
        val obj = JSONObject()
        synchronized(lock) {
            for ((k, v) in values) {
                obj.put(k, v)
            }
        }
        return obj
    }

    @JvmStatic
    fun importJson(json: String): Boolean {
        return try {
            val obj = JSONObject(json)
            importJsonObject(obj)
        } catch (e: Exception) {
            FileLog.e("MawConfig importJson error", e)
            false
        }
    }

    internal fun parseSettings(obj: JSONObject, portable: Boolean): Map<String, Any> {
        val result = LinkedHashMap<String, Any>()
        for (key in obj.keys()) {
            val default = DEFAULTS[key] ?: continue
            if (MawSettingsSync.requiresLocalChoice(key) || (portable && MawSettingsSync.isLocalKey(key))) continue
            val raw = obj.opt(key)
            val value: Any = when (default) {
                is Boolean -> when (raw) {
                    is Boolean -> raw
                    is Number -> raw.toInt() != 0
                    is String -> when {
                        raw == "1" || raw.equals("true", true) -> true
                        raw == "0" || raw.equals("false", true) -> false
                        else -> continue
                    }
                    else -> continue
                }
                is Int -> when (raw) {
                    is Number -> raw.toInt()
                    is String -> raw.toIntOrNull() ?: continue
                    else -> continue
                }
                is String -> if (raw is String || raw is Boolean || raw is Number) raw.toString() else continue
                else -> continue
            }
            result[key] = value
        }
        return result
    }

    @JvmStatic
    fun importJsonObject(obj: JSONObject): Boolean {
        val changes = parseSettings(obj, portable = false)
        if (changes.isEmpty()) return obj.length() == 0
        applySettings(changes, replace = false)
        return true
    }

    // Publish a snapshot in one writer transaction. Listeners see the final state, never a
    // temporary reset to defaults. Refreshing the theme once avoids decoding dozens of backdrops.
    internal fun applySettings(settings: Map<String, Any>, replace: Boolean) {
        ensureLoaded()
        val changed = ArrayList<String>()
        synchronized(lock) {
            if (replace) {
                for (k in values.keys.toList()) {
                    val default = DEFAULTS[k] ?: continue
                    if (k in settings || MawSettingsSync.isLocalKey(k) || MawSettingsSync.isSecretKey(k)) continue
                    if (storeLocked(k, default)) changed.add(k)
                }
            }
            for ((k, value) in settings) {
                if (storeLocked(k, value)) changed.add(k)
            }
        }
        if (changed.isEmpty()) return
        scheduleSave()
        MawGlass.syncMd3Palette()
        MawGlass.invalidateCache()
        for (k in changed) {
            bridgeKeyToExtera(k)
            notifyListeners(k)
        }
    }

    @JvmStatic
    fun reset() {
        ensureLoaded()
        val keys = synchronized(lock) {
            val keys = values.keys.toList()
            values.clear()
            if (keys.isNotEmpty()) revision++
            keys
        }
        saveAsync()
        MawGlass.syncMd3Palette()
        MawGlass.invalidateCache()
        for (k in keys) {
            bridgeKeyToExtera(k)
            notifyListeners(k)
        }
    }

    @JvmStatic
    fun addListener(listener: ChangeListener) {
        listeners.addIfAbsent(listener)
    }

    @JvmStatic
    fun removeListener(listener: ChangeListener) {
        listeners.remove(listener)
    }

    private fun notifyListeners(key: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { notifyListeners(key) }
            return
        }
        for (l in listeners) {
            try {
                l.onConfigChanged(key)
            } catch (e: Exception) {
                FileLog.e(e)
            }
        }
    }

    private fun syncToExteraConfig() {
        // Keep startup and live changes on exactly the same bridge, including avatar corners,
        // compose preferences and pause-on-minimize options. Never overwrite absent overrides.
        for (key in values.keys) bridgeKeyToExtera(key)
    }

    private fun bridgeKeyToExtera(key: String) {
        try {
            when (key) {
                "hide_stories" -> hideStories = boolValue(key)
                "filter_zalgo" -> filterZalgo = boolValue(key)
                "download_boost" -> downloadSpeedBoost = intValue(key)
                "upload_boost" -> uploadSpeedBoost = boolValue(key)
                "unlimited_recent_stickers" -> unlimitedRecentStickers = boolValue(key)
                "poll_results_before_voting" -> showResultsBeforeVoting = boolValue(key)
                "wide_posts" -> widePostsInChannels = boolValue(key)
                "feed_wide_posts" -> widePostsInFeed = boolValue(key)
                "feed_in_menu" -> showFeedTab = boolValue(key)
                "feed_unread_counter" -> showFeedUnreadCounter = boolValue(key)
                "always_send_hd" -> alwaysSendInHD = boolValue(key)
                "prefer_original_quality" -> preferOriginalQuality = boolValue(key)
                "disable_number_rounding" -> disableNumberRounding = boolValue(key)
                "time_with_seconds" -> formatTimeWithSeconds = boolValue(key)
                "relative_last_seen" -> relativeLastSeen = boolValue(key)
                "hide_phone" -> hidePhoneNumber = boolValue(key)
                "show_id_dc" -> showIdAndDc = intValue(key)
                "hide_archive" -> hideArchiveFolder = boolValue(key)
                "hide_all_chats" -> hideAllChats = boolValue(key)
                "remove_message_tail" -> removeMessageTail = boolValue(key)
                "edited_icon" -> replaceEditedWithIcon = boolValue(key)
                "online_indicator" -> showOnlineStatus = boolValue(key)
                "forward_count" -> showForwardsCount = boolValue(key)
                "hide_share_button" -> hideShareButton = boolValue(key)
                "hide_send_as" -> hideSendAsPeer = boolValue(key)
                "md3_switches" -> newSwitchStyle = boolValue(key)
                "md3_sliders" -> newSliderStyle = boolValue(key)
                "avatar_corners" -> avatarCorners = intValue(key).toFloat()
                "single_corner_radius" -> singleCornerRadius = boolValue(key)
                "sender_mini_avatars" -> senderMiniAvatars = boolValue(key)
                "disable_colorful_replies" -> replyColors = !boolValue(key)
                "pause_on_minimize_video" -> pauseOnMinimizeVideo = boolValue(key)
                "pause_on_minimize_voice" -> pauseOnMinimizeVoice = boolValue(key)
                "pause_on_minimize_round" -> pauseOnMinimizeRound = boolValue(key)
                "inline_math" -> inlineMathResult = boolValue(key)
                "comma_after_mention" -> addCommaAfterMention = boolValue(key)
                "disable_greeting_sticker" -> disableGreetingSticker = boolValue(key)
                "disable_notification_delay" -> disableNotificationDelay = boolValue(key)
                "hide_reactions_private" -> hideReactionsInPrivateChats = boolValue(key)
                "hide_reactions_groups" -> hideReactionsInGroups = boolValue(key)
                "hide_reactions_channels" -> hideReactionsInChannels = boolValue(key)
            }
        } catch (_: Throwable) {
            // Safe during early static init before ExteraConfig preferences are ready.
        }
    }

    // --- Ayu / Ghost helpers (1:1 with extera_config.cpp) ---

    @JvmStatic
    fun ghostActive(): Boolean = GHOST_KEYS.any { boolValue(it) }

    @JvmStatic
    fun setGhostAll(enabled: Boolean) {
        for (k in GHOST_KEYS) {
            setBool(k, enabled)
        }
        setBool("ayu_ghost", enabled)
    }

    @JvmStatic
    fun ghostRead(): Boolean = boolValue("ghost_read")

    @JvmStatic
    fun ghostStories(): Boolean = boolValue("ghost_stories")

    @JvmStatic
    fun ghostOnline(): Boolean = boolValue("ghost_online")

    @JvmStatic
    fun ghostTyping(): Boolean = boolValue("ghost_typing")

    @JvmStatic
    fun ghostOffline(): Boolean = boolValue("ghost_offline")

    @JvmStatic
    fun ghostReadAfterAction(): Boolean = boolValue("ayu_ghost_read_after")

    @JvmStatic
    fun saveDeleted(): Boolean = boolValue("ayu_keep_deleted")

    @JvmStatic
    fun allowGhostRead(peerId: Long) {
        ghostReadAllowed.add(peerId)
    }

    @JvmStatic
    fun consumeGhostRead(peerId: Long): Boolean = ghostReadAllowed.remove(peerId)

    @JvmStatic
    fun keepLocallyFor(peerId: Long): Boolean {
        val raw = stringValue("keep_locally_peers")
        if (raw.isEmpty()) return false
        val needle = peerId.toString()
        return raw.split(',').any { it.trim() == needle }
    }

    @JvmStatic
    fun setKeepLocallyFor(peerId: Long, keep: Boolean) {
        val list = stringValue("keep_locally_peers")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        val idStr = peerId.toString()
        list.remove(idStr)
        if (keep) list.add(idStr)
        setString("keep_locally_peers", list.joinToString(","))
    }

    @JvmStatic
    fun recentStickersLimit(serverLimit: Int): Int {
        return if (boolValue("unlimited_recent_stickers")) maxOf(serverLimit, 1000) else serverLimit
    }
}
