package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.ui.MawMainPreferencesActivity
import com.exteragram.messenger.maw.ui.MawRailPanel
import org.telegram.messenger.LocaleController.getString
import com.exteragram.messenger.plugins.ui.PluginsActivity
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.BuildVars
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.FragmentFloatingButton
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.DialogsActivity
import org.telegram.ui.NotificationsSettingsActivity
import org.telegram.ui.SessionsActivity

/**
 * Customizable compact Liquid Glass quick-action buttons bar positioned in DialogsActivity's
 * top ActionBar right of the "MawGram" title (and left of Search / Menu).
 *
 * - Tap any button for instant action (Saved Messages, Ghost toggle, Plugins, QR Login, etc.)
 * - Hold a button to edit the header. The optional navigation button can also open the radial menu.
 */
class MawHeaderButtonsView(
    context: Context,
    private val hostFragment: BaseFragment
) : HorizontalScrollView(context) {

    data class ActionDef(
        val id: String,
        val titleRes: Int,
        val iconRes: Int,
        val isToggle: Boolean = false
    )

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT
        setPadding(dp(2f), 0, dp(2f), 0)
    }

    private val listener = MawConfig.ChangeListener { key ->
        if (key == CONFIG_KEY || key == "maw_rail_header" || key == "ayu_ghost" || key == "streamer_mode" || key == "maw_quick_bar_enabled" ||
            key.startsWith("maw_glass") || key == "maw_accent_color"
        ) {
            post { rebuild() }
        }
    }

    private var hostVisibility = 1f

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(8f))
        addView(row, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT.toFloat()))
        rebuild()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = minOf(dp(156f), (resources.displayMetrics.widthPixels * 0.42f).toInt())
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val cappedSpec = when (mode) {
            MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec(minOf(size, maxW), MeasureSpec.EXACTLY)
            MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(minOf(size, maxW), MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
        }
        super.onMeasure(cappedSpec, heightMeasureSpec)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MawConfig.addListener(listener)
        rebuild()
    }

    override fun onDetachedFromWindow() {
        MawConfig.removeListener(listener)
        super.onDetachedFromWindow()
    }

    // Rebuilding after a preference change must respect an open forum or search.
    fun setHostVisibility(factor: Float) {
        hostVisibility = factor.coerceIn(0f, 1f)
        FragmentFloatingButton.setAnimatedVisibility(this, if (row.childCount > 0) hostVisibility else 0f)
    }

    fun rebuild() {
        row.removeAllViews()
        val ids = activeButtonIds()
        if (MawConfig.boolValue("maw_rail_header")) ids.add(0, "rail")
        if (ids.isEmpty()) {
            setHostVisibility(hostVisibility)
            return
        }

        val dark = MawGlass.isDarkTheme()
        val accent = MawGlass.accentColor()
        val size = if (MawGlass.enabled()) 40 else 32
        val iconSize = if (MawGlass.enabled()) 20 else 18
        val fgNormal = if (dark) Color.rgb(242, 240, 248) else Color.rgb(28, 26, 36)

        for (id in ids) {
            val def = if (id == "rail") ActionDef(id, R.string.MawRail, R.drawable.msg_customize)
                else ALL_ACTIONS.firstOrNull { it.id == id } ?: continue
            val isOn = isActionActive(id)

            val btn = FrameLayout(context).apply {
                contentDescription = getString(def.titleRes)
                background = if (MawGlass.enabled()) GlassControlDrawable(isOn) else GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (isOn) {
                        setColor(MawGlass.withAlpha(accent, if (dark) 190 else 215))
                    } else {
                        setColor(if (dark) Color.argb(34, 255, 255, 255) else Color.argb(125, 255, 255, 255))
                    }
                }
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    executeAction(id)
                }
                setOnLongClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.OPEN)
                    if (id == "rail" && MawConfig.boolValue("maw_radial_menu")) {
                        MawRailPanel.showRadial(hostFragment)
                    } else {
                        showEditorDialog(context)
                    }
                    true
                }
            }

            val icon = ImageView(context).apply {
                setImageResource(def.iconRes)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val ink = if (MawGlass.enabled()) Theme.getColor(Theme.key_actionBarDefaultIcon)
                    else if (isOn) Color.WHITE else fgNormal
                colorFilter = PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN)
            }
            btn.addView(icon, LayoutHelper.createFrame(iconSize, iconSize, Gravity.CENTER))
            row.addView(btn, LayoutHelper.createLinear(size, size, Gravity.CENTER_VERTICAL, 3, 0, 3, 0))
        }
        setHostVisibility(hostVisibility)
    }

    private fun isActionActive(id: String): Boolean = when (id) {
        "ghost" -> MawConfig.boolValue("ayu_ghost")
        "streamer" -> MawStreamer.active()
        "quick_bar" -> MawQuickChatsBarView.isEnabledConfig()
        else -> false
    }

    private fun executeAction(id: String) {
        val ctx = context
        fun open(fragment: BaseFragment) {
            fragment.setCurrentAccount(hostFragment.currentAccount)
            hostFragment.presentFragment(fragment)
        }
        try {
            when (id) {
                "rail" -> MawRailPanel.show(hostFragment)
                "ghost" -> {
                    val next = !MawConfig.boolValue("ayu_ghost")
                    MawConfig.setGhostAll(next)
                    Toast.makeText(ctx, getString(if (next) R.string.MawRailOn else R.string.MawRailOff), Toast.LENGTH_SHORT).show()
                    rebuild()
                }
                "saved" -> {
                    val selfId = UserConfig.getInstance(hostFragment.currentAccount).clientUserId
                    val args = Bundle().apply { putLong("user_id", selfId) }
                    open(ChatActivity(args))
                }
                "plugins" -> {
                    open(PluginsActivity())
                }
                "maw_settings" -> {
                    open(MawMainPreferencesActivity())
                }
                "qr" -> {
                    open(SessionsActivity(0))
                }
                "notifications" -> {
                    open(NotificationsSettingsActivity())
                }
                "streamer" -> {
                    val next = !MawStreamer.active()
                    MawStreamer.setActive(next)
                    MawGlass.notifyStyleChanged()
                    Toast.makeText(ctx, getString(if (next) R.string.MawHeaderStreamOn else R.string.MawHeaderStreamOff), Toast.LENGTH_SHORT).show()
                    rebuild()
                }
                "quick_bar" -> {
                    val next = !MawQuickChatsBarView.isEnabledConfig()
                    MawConfig.setBool("maw_quick_bar_enabled", next)
                    Toast.makeText(ctx, getString(if (next) R.string.MawHeaderQuickOn else R.string.MawHeaderQuickOff), Toast.LENGTH_SHORT).show()
                    rebuild()
                }
                "archive" -> {
                    val args = Bundle().apply { putInt("folderId", 1) }
                    open(DialogsActivity(args))
                }
                "customize" -> {
                    showEditorDialog(ctx)
                }
            }
        } catch (t: Throwable) {
            org.telegram.messenger.FileLog.e("MawHeaderButtonsView action=$id", t)
        }
    }

    companion object {
        const val CONFIG_KEY = "maw_header_buttons"
        const val DEFAULT_BUTTONS = "ghost,saved,plugins"

        @JvmField
        val ALL_ACTIONS: List<ActionDef> = listOf(
            ActionDef("ghost", R.string.MawRailGhost, R.drawable.msg_stories_stealth, true),
            ActionDef("saved", R.string.SavedMessages, R.drawable.msg_saved),
            ActionDef("plugins", R.string.MawGuardManager, R.drawable.msg_plugins),
            ActionDef("maw_settings", R.string.MawPreferences, R.drawable.ic_mawgram_settings),
            ActionDef("qr", R.string.MawHeaderQR, R.drawable.msg_qrcode),
            ActionDef("notifications", R.string.Notifications, R.drawable.msg_notifications),
            ActionDef("streamer", R.string.MawPrefStreamTitle, R.drawable.msg_secret, true),
            ActionDef("quick_bar", R.string.MawQuickBar, R.drawable.msg_discussion, true),
            ActionDef("archive", R.string.ArchivedChats, R.drawable.msg_archive),
            ActionDef("customize", R.string.MawPrefHeaderEdit, R.drawable.msg_settings)
        ).filterNot { it.id == "plugins" && BuildVars.IS_LITE_VERSION }

        @JvmStatic
        fun activeButtonIds(): MutableList<String> {
            val raw = MawConfig.stringValue(CONFIG_KEY).trim()
            if (raw.isEmpty()) return mutableListOf()
            val valid = ALL_ACTIONS.map { it.id }.toHashSet()
            return raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && valid.contains(it) }
                .distinct()
                .toMutableList()
        }

        @JvmStatic
        fun saveButtonIds(ids: List<String>) {
            MawConfig.setString(CONFIG_KEY, ids.joinToString(","))
        }

        @JvmStatic
        fun showEditorDialog(context: Context) {
            val scroll = ScrollView(context)
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(8f), dp(16f), dp(12f))
            }
            scroll.addView(root)

            val dark = MawGlass.isDarkTheme()
            val fg = Theme.getColor(Theme.key_dialogTextBlack)
            val sub = Theme.getColor(Theme.key_dialogTextGray3)
            val accent = MawGlass.accentColor()

            fun renderList() {
                root.removeAllViews()
                val active = activeButtonIds()

                val tip = TextView(context).apply {
                    text = getString(R.string.MawHeaderTip)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
                    setTextColor(sub)
                    setPadding(0, 0, 0, dp(10f))
                }
                root.addView(tip)

                val h1 = TextView(context).apply {
                    text = org.telegram.messenger.LocaleController.formatString(R.string.MawHeaderActive, active.size)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accent)
                    setPadding(0, dp(2f), 0, dp(6f))
                }
                root.addView(h1)

                if (active.isEmpty()) {
                    val empty = TextView(context).apply {
                        text = getString(R.string.MawHeaderEmpty)
                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                        setTextColor(sub)
                        setPadding(0, dp(4f), 0, dp(8f))
                    }
                    root.addView(empty)
                }

                active.forEachIndexed { idx, id ->
                    val def = ALL_ACTIONS.firstOrNull { it.id == id } ?: return@forEachIndexed
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10f), dp(8f), dp(8f), dp(8f))
                        background = if (MawGlass.enabled()) GlassControlDrawable(true, dpf2(12f)) else GradientDrawable().apply {
                            cornerRadius = dpf2(12f)
                            setColor(if (dark) Color.argb(32, 255, 255, 255) else Color.argb(22, 0, 0, 0))
                        }
                    }

                    val ic = ImageView(context).apply {
                        setImageResource(def.iconRes)
                        colorFilter = PorterDuffColorFilter(fg, PorterDuff.Mode.SRC_IN)
                    }
                    val tv = TextView(context).apply {
                        text = getString(def.titleRes)
                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                        setTextColor(fg)
                        setPadding(dp(10f), 0, dp(6f), 0)
                    }

                    fun miniBtn(label: String, tint: Int, enabled: Boolean, onClick: () -> Unit): TextView {
                        return TextView(context).apply {
                            text = label
                            gravity = Gravity.CENTER
                            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(if (enabled) tint else MawGlass.withAlpha(sub, 90))
                            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
                            isEnabled = enabled
                            setOnClickListener {
                                MawBassSounds.play(MawBassSounds.Sound.CLICK)
                                onClick()
                            }
                        }
                    }

                    val leftBtn = miniBtn("◀", fg, idx > 0) {
                        val next = active.toMutableList()
                        val tmp = next[idx - 1]
                        next[idx - 1] = next[idx]
                        next[idx] = tmp
                        saveButtonIds(next)
                        renderList()
                    }
                    val rightBtn = miniBtn("▶", fg, idx < active.lastIndex) {
                        val next = active.toMutableList()
                        val tmp = next[idx + 1]
                        next[idx + 1] = next[idx]
                        next[idx] = tmp
                        saveButtonIds(next)
                        renderList()
                    }
                    val delBtn = miniBtn("✕", Color.rgb(235, 90, 95), true) {
                        val next = active.toMutableList()
                        next.removeAt(idx)
                        saveButtonIds(next)
                        renderList()
                    }

                    row.addView(ic, LayoutHelper.createLinear(20, 20))
                    row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
                    row.addView(leftBtn)
                    row.addView(rightBtn)
                    row.addView(delBtn)
                    root.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 6f))
                }

                val inactive = ALL_ACTIONS.filter { !active.contains(it.id) }
                if (inactive.isNotEmpty()) {
                    val h2 = TextView(context).apply {
                        text = getString(R.string.MawHeaderAdd)
                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(accent)
                        setPadding(0, dp(10f), 0, dp(6f))
                    }
                    root.addView(h2)

                    for (def in inactive) {
                        val row = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(10f), dp(9f), dp(12f), dp(9f))
                            background = if (MawGlass.enabled()) GlassControlDrawable(false, dpf2(12f)) else GradientDrawable().apply {
                                cornerRadius = dpf2(12f)
                                setColor(if (dark) Color.argb(18, 255, 255, 255) else Color.argb(12, 0, 0, 0))
                            }
                            setOnClickListener {
                                MawBassSounds.play(MawBassSounds.Sound.CLICK)
                                val next = active.toMutableList()
                                next.add(def.id)
                                saveButtonIds(next)
                                renderList()
                            }
                        }
                        val ic = ImageView(context).apply {
                            setImageResource(def.iconRes)
                            colorFilter = PorterDuffColorFilter(sub, PorterDuff.Mode.SRC_IN)
                        }
                        val tv = TextView(context).apply {
                            text = getString(def.titleRes)
                            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                            setTextColor(fg)
                            setPadding(dp(10f), 0, dp(8f), 0)
                        }
                        val plus = TextView(context).apply {
                            text = "+ " + getString(R.string.Add)
                            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(accent)
                        }
                        row.addView(ic, LayoutHelper.createLinear(20, 20))
                        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
                        row.addView(plus)
                        root.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 5f))
                    }
                }
            }

            renderList()

            AlertDialog.Builder(context)
                .setTitle(getString(R.string.MawPrefHeaderEdit))
                .setView(scroll)
                .setNeutralButton(getString(R.string.Reset)) { _, _ ->
                    MawConfig.setString(CONFIG_KEY, DEFAULT_BUTTONS)
                }
                .setPositiveButton(getString(R.string.Done), null)
                .show()
        }
    }
}
