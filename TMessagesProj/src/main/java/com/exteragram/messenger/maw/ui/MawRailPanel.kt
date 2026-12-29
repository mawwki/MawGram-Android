package com.exteragram.messenger.maw.ui

import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.ai.ui.activities.MawAiChatActivity
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawHeaderButtonsView
import com.exteragram.messenger.maw.MawMessageActions
import com.exteragram.messenger.maw.MawMotion
import com.exteragram.messenger.maw.MawSideRail
import com.exteragram.messenger.plugins.ui.PluginsActivity
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.BuildVars
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.CallLogActivity
import org.telegram.ui.ChatActivity
import org.telegram.ui.ContactsActivity
import org.telegram.ui.DialogsActivity
import org.telegram.ui.ThemeActivity
import kotlin.math.cos
import kotlin.math.sin

/** A transient panel keeps the full chat list usable on narrow phones. */
internal object MawRailPanel {
    fun show(host: BaseFragment) {
        val context = host.parentActivity ?: return
        val actions = MawSideRail.activeIds().mapNotNull { MawSideRail.findItem(it) }
        val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val dialog = AlertDialog.Builder(context).setView(container).create()
        for (item in actions) {
            val row = MawSettingsUi.actionRow(context, MawSettingsUi.Action(item.icon, getString(item.label)) {
                dialog.dismiss()
                open(host, item.id)
            })
            if (MawSideRail.compact()) row.setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            MawSettingsUi.addCard(container, row, 3f)
        }
        MawSettingsUi.addActions(container, listOf(MawSettingsUi.Action(R.drawable.msg_settings,
            getString(R.string.MawRailEdit)) {
            dialog.dismiss()
            edit(host)
        }))
        if (MawConfig.boolValue("maw_radial_menu")) {
            MawSettingsUi.addActions(container, listOf(MawSettingsUi.Action(R.drawable.msg_customize,
                getString(R.string.MawPrefHeaderEdit)) {
                dialog.dismiss()
                MawHeaderButtonsView.showEditorDialog(context)
            }))
        }
        host.showDialog(dialog)
        dialog.window?.setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
    }

    /** First six enabled rail items clockwise from the top. The hub opens the complete list. */
    fun showRadial(host: BaseFragment) {
        val context = host.parentActivity ?: return
        val config = context.resources.configuration
        val actions = MawSideRail.activeIds().mapNotNull(MawSideRail::findItem).take(6)
        if (actions.size < 4 || config.screenWidthDp < 320 || config.screenHeightDp < 360 ||
            config.fontScale > 1.15f ||
            context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        ) return show(host)

        val ring = FrameLayout(context)
        val dialog = AlertDialog.Builder(context).setView(ring, 280).create()
        val tint = MawSettingsUi.iconTintColor()
        val badge = MawSettingsUi.iconBadgeColor()
        val ink = Theme.getColor(Theme.key_dialogTextBlack)
        val motion = MawMotion.enabled() && !MawMotion.systemReducedMotion()

        fun shortcut(label: Int, icon: Int, x: Float, y: Float, highlighted: Boolean, onClick: () -> Unit) {
            val name = getString(label)
            val button = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                translationX = x
                translationY = y
                contentDescription = name
                isFocusable = true
                background = Theme.createSimpleSelectorRoundRectDrawable(dp(20f), 0, badge)
                setOnClickListener {
                    if (dialog.isShowing) {
                        MawBassSounds.play(MawBassSounds.Sound.CLICK)
                        dialog.dismiss()
                        onClick()
                    }
                }
            }
            button.addView(ImageView(context).apply {
                background = Theme.createCircleDrawable(dp(36f), if (highlighted) MawGlass.withAlpha(tint, 84) else badge)
                setImageResource(icon)
                setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
                setColorFilter(if (highlighted) ink else tint)
            }, LinearLayout.LayoutParams(dp(36f), dp(36f)))
            button.addView(TextView(context).apply {
                text = name
                textSize = 12f
                includeFontPadding = false
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ink)
                importantForAccessibility = TextView.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, -2))
            ring.addView(button, FrameLayout.LayoutParams(dp(80f), dp(72f), Gravity.CENTER))
        }
        val radius = dp(if (actions.size == 6) 100f else 94f)
        for ((index, item) in actions.withIndex()) {
            val angle = 2 * Math.PI * index / actions.size
            shortcut(item.label, item.icon, (radius * sin(angle)).toFloat(), (-radius * cos(angle)).toFloat(),
                item.id == "ghost" && MawConfig.ghostActive()) { open(host, item.id) }
        }
        shortcut(R.string.MawMore, R.drawable.msg_customize, 0f, 0f, true) { show(host) }
        if (host.showDialog(dialog) != null && motion) {
            ring.scaleX = 0.84f
            ring.scaleY = 0.84f
            ring.animate().scaleX(1f).scaleY(1f).setDuration(MawMotion.duration(150L)).start()
        }
    }

    private fun open(host: BaseFragment, id: String) {
        val account = host.currentAccount
        fun show(fragment: BaseFragment) {
            fragment.setCurrentAccount(account)
            host.presentFragment(fragment)
        }
        when (id) {
            "chats" -> (host as? DialogsActivity)?.showSearch(false, false, true)
            "contacts" -> show(ContactsActivity(Bundle().apply {
                putBoolean("needPhonebook", true)
                putBoolean("needFinishFragment", false)
            }))
            "calls" -> show(CallLogActivity())
            "saved" -> {
                val owner = UserConfig.getInstance(account).clientUserId
                if (owner != 0L) show(ChatActivity(Bundle().apply { putLong("user_id", owner) }))
            }
            "settings" -> show(MawMainPreferencesActivity())
            "search" -> (host as? DialogsActivity)?.showSearch(true, false, true)
            "archive" -> show(DialogsActivity(Bundle().apply { putInt("folderId", 1) }))
            "plugins" -> if (!BuildVars.IS_LITE_VERSION) show(PluginsActivity())
            "night" -> show(ThemeActivity(ThemeActivity.THEME_TYPE_BASIC))
            "ai" -> show(MawAiChatActivity())
            "ghost" -> {
                val on = !MawConfig.ghostActive()
                MawConfig.setGhostAll(on)
                Toast.makeText(host.parentActivity, getString(if (on) R.string.MawRailOn else R.string.MawRailOff),
                    Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun edit(host: BaseFragment) {
        val choices = MawSideRail.ALL_ITEMS.associate { it.id to it.label }
        editOrder(host, R.string.MawRailEdit, choices, MawSideRail.activeIds(), null, MawSideRail::saveActiveIds)
    }

    fun editMessageActions(host: BaseFragment) {
        val choices = linkedMapOf(
            "reply" to R.string.Reply, "delete" to R.string.Delete, "copy" to R.string.Copy,
            "forward" to R.string.Forward, "pin" to R.string.PinMessage, "edit" to R.string.Edit,
            "link" to R.string.CopyLink, "select" to R.string.Select
        )
        val active = MawMessageActions.parse(MawConfig.stringValue("menu_quick_items"), choices.keys)
        editOrder(host, R.string.MawActionOrder, choices, active, R.string.MawActionHelp) {
            MawConfig.setString("menu_quick_items", it.joinToString(","))
        }
    }

    private fun editOrder(host: BaseFragment, title: Int, choices: Map<String, Int>,
                          active: MutableList<String>, help: Int?, save: (List<String>) -> Unit) {
        val context = host.parentActivity ?: return
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun render() {
            list.removeAllViews()
            if (help != null) list.addView(MawSettingsUi.sectionTitle(context, getString(help)))
            val all = active + choices.keys.filterNot { it in active }
            for (id in all) {
                val index = active.indexOf(id)
                val name = getString(choices.getValue(id))
                val row = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f), 0, dp(6f), 0)
                }
                row.addView(TextView(context).apply {
                    text = name
                    setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                    textSize = 15f
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                fun button(glyph: String, label: Int, onTap: () -> Unit) {
                    row.addView(TextView(context).apply {
                        gravity = Gravity.CENTER
                        textSize = 21f
                        text = glyph
                        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText))
                        contentDescription = getString(label) + " " + name
                        setOnClickListener { onTap(); save(active); render() }
                    }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
                }
                if (index > 0) button("↑", R.string.MawRailUp) { java.util.Collections.swap(active, index, index - 1) }
                if (index >= 0 && index < active.lastIndex) button("↓", R.string.MawRailDown) { java.util.Collections.swap(active, index, index + 1) }
                if (index >= 0) button("−", R.string.Hide) { active.removeAt(index) }
                else button("+", R.string.Add) { active.add(id) }
                list.addView(row)
            }
        }
        render()
        host.showDialog(AlertDialog.Builder(context).setTitle(getString(title))
            .setView(list).setPositiveButton(getString(R.string.Done), null).create())
    }
}
