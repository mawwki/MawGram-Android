package com.exteragram.messenger.maw

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_presets_store.h & maw_presets_store.cpp.
 * Remote catalog (raw.githubusercontent.com/mawwki/MawGram/main/presets/catalog.json),
 * strict key allowlist sanitizer, backup/restore, and JSON export/import.
 */
object MawPresetsStore {

    private const val CATALOG_URL = "https://raw.githubusercontent.com/mawwki/MawGram/main/presets/catalog.json"

    data class PresetItem(
        val id: String,
        val name: String,
        val author: String,
        val description: String,
        val accentHex: String,
        val settings: JSONObject
    )

    private val ALLOWED_BOOL_KEYS = setOf(
        "maw_glass", "md3", "maw_base_md3", "maw_frameless", "maw_glass_border",
        "maw_glass_unified_bg", "maw_bg_accent_tint", "maw_avatar_rotate", "maw_motion_blur",
        "maw_bg_figures_enabled", "maw_bg_gradient_enabled",
        "md3_switches", "md3_switches_muted", "md3_sliders", "material_design",
        "md3_google_sans", "md3_grouped", "md3_icons", "md3_rounded_selection",
        "md3_floating_field", "md3_drawer_corners", "md3_expressive",
        "maw_typing_anim", "maw_typing_erase_anim", "maw_typing_smooth_caret",
        "maw_rail_show_menu", "maw_rail_show_theme", "maw_rail_show_edit", "maw_rail_compact",
        "maw_quick_bar_enabled", "maw_quick_bar_show_names",
        "maw_lite_hide_wallet", "maw_lite_hide_stars", "maw_lite_hide_gifts",
        "maw_lite_hide_premium", "maw_lite_hide_business", "maw_lite_hide_calls",
        "maw_lite_hide_contacts", "maw_lite_hide_create", "maw_lite_hide_emoji_btn",
        "maw_lite_hide_attach_btn", "cats_enabled", "cats_scenes", "cats_interactions", "cats_pingpong"
    )

    private val ALLOWED_INT_RANGES: Map<String, IntRange> = mapOf(
        "maw_glass_blur" to 0..100,
        "maw_glass_opacity" to 10..95,
        "maw_glass_bubble_opacity" to 15..100,
        "maw_glass_radius" to 0..32,
        "maw_anim_intensity" to 0..2,
        "maw_avatar_shape" to 0..8,
        "maw_bg_shape" to 0..9,
        "maw_bg_gradient_angle" to 0..360,
        "maw_live_wallpaper" to 0..21,
        "maw_anim_fps" to 30..240,
        "maw_typing_style" to 0..5,
        "maw_typing_color_mode" to 0..4,
        "maw_typing_speed" to 25..250,
        "maw_typing_intensity" to 25..250,
        "maw_typing_size" to 50..200,
        "maw_rail_nav_pos" to 0..2,
        "cats_skin" to 0..3,
        "cats_count" to 1..12,
        "cats_size" to 60..260,
        "cats_speed" to 25..250,
        "cats_opacity" to 15..100
    )

    private val HEX_COLOR_RE = Regex("^#[0-9A-Fa-f]{6}$")

    private fun backupFile(): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        return File(ctx.filesDir, "maw_preset_backup.json")
    }

    @JvmStatic
    fun sanitize(raw: JSONObject): JSONObject {
        val safe = JSONObject()
        val it = raw.keys()
        while (it.hasNext()) {
            val k = it.next()
            val v = raw.opt(k) ?: continue
            when {
                ALLOWED_BOOL_KEYS.contains(k) -> {
                    val b = when (v) {
                        is Boolean -> v
                        is Number -> v.toInt() != 0
                        else -> continue
                    }
                    safe.put(k, b)
                }
                ALLOWED_INT_RANGES.containsKey(k) -> {
                    val range = ALLOWED_INT_RANGES[k]!!
                    val n = (v as? Number)?.toInt() ?: v.toString().toIntOrNull() ?: continue
                    safe.put(k, n.coerceIn(range.first, range.last))
                }
                k == "maw_accent_color" -> {
                    val s = v.toString().trim()
                    if (HEX_COLOR_RE.matches(s)) safe.put(k, s.uppercase())
                }
                k == "maw_bg_gradient_start" || k == "maw_bg_gradient_end" -> {
                    val s = v.toString().trim()
                    if (HEX_COLOR_RE.matches(s)) safe.put(k, s.uppercase())
                }
                k == "maw_rail_items" -> {
                    val clean = v.toString().split(',').map { it.trim() }.filter { MawSideRail.findItem(it) != null }
                    if (clean.isNotEmpty()) safe.put(k, clean.joinToString(","))
                }
            }
        }
        return safe
    }

    @JvmStatic
    fun exportCurrentSafe(): JSONObject = sanitize(MawConfig.exportJsonObject())

    @JvmStatic
    fun hasBackup(): Boolean = backupFile()?.exists() == true

    @JvmStatic
    fun applySafe(raw: JSONObject, createBackup: Boolean = true): Boolean {
        val safe = sanitize(raw)
        if (safe.length() == 0) return false
        if (createBackup) {
            try {
                backupFile()?.writeText(exportCurrentSafe().toString(2), Charsets.UTF_8)
            } catch (_: Throwable) {
            }
        }
        MawConfig.importJsonObject(safe)
        MawGlass.syncMd3Palette()
        MawGlass.invalidateCache()
        MawGlass.notifyStyleChanged()
        return true
    }

    @JvmStatic
    fun restoreBackup(): Boolean {
        val f = backupFile() ?: return false
        if (!f.exists()) return false
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            applySafe(obj, createBackup = false)
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun builtInPresets(): List<PresetItem> = listOf(
        PresetItem(
            "dusty_glass", "MawGram Glass", "mawwki",
            "Фирменное стекло MawGram + MD3E, пыльный лиловый #A6979C", "#A6979C",
            JSONObject().put("maw_glass", true).put("md3", true).put("maw_base_md3", false)
                .put("maw_accent_color", "#A6979C").put("maw_glass_blur", 30)
                .put("maw_glass_opacity", 42).put("maw_glass_bubble_opacity", 54)
                .put("maw_glass_radius", 18).put("maw_avatar_shape", 1)
        ),
        PresetItem(
            "md3e_violet", "MD3 Expressive Violet", "mawwki",
            "Чистый Material 3 Expressive без 1px-обводок с живыми фигурами", "#9B72F2",
            JSONObject().put("maw_glass", false).put("md3", true).put("maw_base_md3", false)
                .put("maw_accent_color", "#9B72F2").put("maw_avatar_shape", 3)
                .put("maw_typing_style", 0).put("maw_anim_intensity", 2)
        ),
        PresetItem(
            "peach_bloom", "Warm Peach Glass", "mawwki",
            "Тёплое персиковое стекло с мягкими пузырями и искрами при печати", "#E89B82",
            JSONObject().put("maw_glass", true).put("md3", true).put("maw_base_md3", false)
                .put("maw_accent_color", "#E89B82").put("maw_glass_blur", 34)
                .put("maw_glass_opacity", 46).put("maw_typing_style", 3).put("maw_avatar_shape", 4)
        ),
        PresetItem(
            "sage_minimal", "Sage Mint Lite", "mawwki",
            "Спокойный мятный MD3E + LiteGram без лишних кнопок", "#7DAEA3",
            JSONObject().put("maw_glass", false).put("md3", true).put("maw_base_md3", false)
                .put("maw_accent_color", "#7DAEA3").put("maw_lite_hide_wallet", true)
                .put("maw_lite_hide_stars", true).put("maw_lite_hide_gifts", true)
                .put("maw_lite_hide_premium", true).put("maw_avatar_shape", 1)
        ),
        PresetItem(
            "base_md3_ocean", "baseMD3 Ocean", "mawwki",
            "Классический стиль beta 0.5 с океанским акцентом", "#6BA3D6",
            JSONObject().put("maw_glass", false).put("md3", true).put("maw_base_md3", true)
                .put("maw_accent_color", "#6BA3D6").put("maw_avatar_shape", 8)
        )
    )

    @JvmStatic
    fun fetchCatalog(onLoaded: (List<PresetItem>) -> Unit) {
        Utilities.globalQueue.postRunnable {
            val result = mutableListOf<PresetItem>()
            result.addAll(builtInPresets())
            try {
                val conn = (URL(CATALOG_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("User-Agent", "MawGram-Android")
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                    val root = JSONObject(body)
                    val arr = root.optJSONArray("presets") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        val settings = p.optJSONObject("settings") ?: continue
                        val accent = settings.optString("maw_accent_color", "#A6979C")
                        result.add(
                            PresetItem(
                                id = p.optString("id", "remote_$i"),
                                name = p.optString("name", "Пресет #$i"),
                                author = p.optString("author", "Community"),
                                description = p.optString("description", ""),
                                accentHex = accent,
                                settings = settings
                            )
                        )
                    }
                }
                conn.disconnect()
            } catch (e: Throwable) {
                FileLog.e("MawPresetsStore fetch error", e)
            }
            AndroidUtilities.runOnUIThread { onLoaded(result) }
        }
    }
}

class MawPresetsStoreActivity : BaseFragment() {

    private var listLayout: LinearLayout? = null

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("Магазин пресетов MawGram")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(12f), dp(12f), dp(32f))
        }
        scroll.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))

        // Action bar row: Export / Import / Restore Backup
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(makeBtn(context, "Экспорт JSON") {
            val json = MawPresetsStore.exportCurrentSafe().toString(2)
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("MawGram Preset", json))
            Toast.makeText(context, "Пресет скопирован в буфер!", Toast.LENGTH_SHORT).show()
        }, LayoutHelper.createLinear(0, 42, 1f, 0, 0, 6, 0))

        actions.addView(makeBtn(context, "Импорт JSON") {
            showImportDialog(context)
        }, LayoutHelper.createLinear(0, 42, 1f, 0, 0, 6, 0))

        actions.addView(makeBtn(context, "Откатить") {
            if (MawPresetsStore.restoreBackup()) {
                Toast.makeText(context, "Предыдущий стиль восстановлен", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Резервная копия не найдена", Toast.LENGTH_SHORT).show()
            }
        }, LayoutHelper.createLinear(0, 42, 1f))
        root.addView(actions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        listLayout = list
        root.addView(list)

        MawPresetsStore.fetchCatalog { items ->
            renderCatalog(context, items)
        }

        listOf("export", "import", "restore").forEachIndexed { index, key ->
            MawSetupLinks.bind(actions.getChildAt(index), "presets/$key")
        }
        MawSetupLinks.locate(this, scroll)
        fragmentView = scroll
        return scroll
    }

    private fun renderCatalog(context: Context, items: List<MawPresetsStore.PresetItem>) {
        val container = listLayout ?: return
        container.removeAllViews()
        for (item in items) {
            val accent = try { Color.parseColor(item.accentHex) } catch (_: Throwable) { MawGlass.accentColor() }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                background = GradientDrawable().apply {
                    cornerRadius = dpf2(max(MawGlass.cornerRadius(), 18).toFloat())
                    setColor(Theme.getColor(Theme.key_windowBackgroundWhite))
                }
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
            }
            val title = TextView(context).apply {
                text = "${item.name}  ·  ${item.author}"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            }
            top.addView(dot, LayoutHelper.createLinear(18, 18, 0f, 0f, 10f, 0f))
            top.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
            card.addView(top)

            if (item.description.isNotEmpty()) {
                val desc = TextView(context).apply {
                    text = item.description
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                    setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                    setPadding(0, dp(6f), 0, dp(10f))
                }
                card.addView(desc)
            }

            val applyBtn = makeBtn(context, "Применить пресет") {
                MawPresetsStore.applySafe(item.settings, createBackup = true)
                Toast.makeText(context, "Пресет «${item.name}» применён!", Toast.LENGTH_SHORT).show()
            }
            if (item.id.matches(Regex("[a-zA-Z0-9_-]{1,90}"))) {
                MawSetupLinks.bind(applyBtn, "presets/item-${item.id}")
            }
            card.addView(applyBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 40))
            container.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 10f))
        }
        MawSetupLinks.locate(this, container)
    }

    private fun showImportDialog(context: Context) {
        val input = EditText(context).apply {
            hint = "Вставьте JSON пресета MawGram..."
            minLines = 4
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        AlertDialog.Builder(context)
            .setTitle("Импорт пресета")
            .setView(input)
            .setPositiveButton("Применить") { _, _ ->
                try {
                    val obj = JSONObject(input.text.toString().trim())
                    if (MawPresetsStore.applySafe(obj, createBackup = true)) {
                        Toast.makeText(context, "Пресет успешно импортирован!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Нет допустимых ключей", Toast.LENGTH_SHORT).show()
                    }
                } catch (_: Throwable) {
                    Toast.makeText(context, "Неверный формат JSON", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun makeBtn(context: Context, label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dpf2(12f)
                setColor(MawGlass.accentColor())
            }
            setOnClickListener { onClick() }
        }
    }
}
