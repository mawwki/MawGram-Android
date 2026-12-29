package com.exteragram.messenger.maw.ui

import com.exteragram.messenger.maw.MawSetupLinks

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawGlass
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

/** Separate "Custom" tab: backdrop figures, gradient colours and angle. */
class MawCustomizationPreferencesActivity : BaseFragment() {

    override fun createView(context: Context): View {
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("Кастомайз")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setBackgroundColor(MawGlassCards.headerColor())
        actionBar.setCastShadows(false)
        actionBar.setTitleColor(barFg)
        actionBar.setItemsColor(barFg, false)
        actionBar.setAddToContainer(false)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val glassRoot = MawGlassRootFrame(context)
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(12f), dp(12f), dp(92f))
        }
        scroll.addView(col, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        glassRoot.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
        val contentRoot = col
        actionBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val height = bottom - top
            if (height > 0 && (height != oldBottom - oldTop || top != oldTop)) {
                contentRoot.setPadding(dp(12f), height + dp(12f), dp(12f), dp(92f))
            }
        }
        glassRoot.addView(actionBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP))

        addSection(col, "Фигуры на заднем фоне")
        val figures = createCard(context)
        addSwitch(figures, "Показывать фигуры", "maw_bg_figures_enabled") {
            refresh()
        }
        addInfo(figures, "Форма фигур", "выбирается в разделе Оформление → Фон")
        addInfo(figures, "Без фигур", "остаётся чистый фон или твой градиент")
        val shapes = MawGlassPreferencesActivity.BackgroundShapeStrip(context) { idx ->
            MawConfig.setInt("maw_bg_shape", idx)
            refresh()
        }
        MawSetupLinks.bind(shapes, "customize/shapes")
        figures.addView(shapes, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 82, 0f, 2f, 0f, 4f))
        shapes.post { shapes.centerOnSelected() }
        addCard(col, figures)

        addSection(col, "Градиент фона")
        val gradient = createCard(context)
        addSwitch(gradient, "Включить свой градиент", "maw_bg_gradient_enabled") {
            refresh()
        }
        addActionRow(gradient, "Цвет 1", "start", { MawConfig.stringValue("maw_bg_gradient_start").uppercase() }) {
            showColorDialog(context, "maw_bg_gradient_start", MawGlass.bgGradientStart())
        }
        addActionRow(gradient, "Цвет 2", "end", { MawConfig.stringValue("maw_bg_gradient_end").uppercase() }) {
            showColorDialog(context, "maw_bg_gradient_end", MawGlass.bgGradientEnd())
        }
        addActionRow(gradient, "Пресеты", "presets", { "нажми, чтобы выбрать" }) {
            showPresetDialog(context)
        }
        addCard(col, gradient)

        val angleCard = createCard(context)
        val angleTitle = TextView(context).apply {
            text = "Угол градиента · ${MawGlass.bgGradientAngle()}°"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setPadding(dp(16f), dp(12f), dp(16f), dp(4f))
        }
        MawSetupLinks.bind(angleCard, "customize/angle")
        angleCard.addView(angleTitle)
        val seek = SeekBar(context).apply {
            max = 360
            progress = MawGlass.bgGradientAngle()
            setPadding(dp(10f), dp(4f), dp(10f), dp(6f))
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                angleTitle.text = "Угол градиента · $progress°"
                if (fromUser) {
                    MawConfig.setInt("maw_bg_gradient_angle", progress)
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {
                refresh()
            }
        })
        angleCard.addView(seek, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44))
        addCard(col, angleCard)

        val actions = createCard(context)
        addActionRow(actions, "Сбросить градиент", "reset", { "вернуть стандартные цвета" }) {
            MawConfig.setString("maw_bg_gradient_start", "#6C5CE7")
            MawConfig.setString("maw_bg_gradient_end", "#00BCD4")
            MawConfig.setInt("maw_bg_gradient_angle", 135)
            refresh()
            Toast.makeText(context, "Градиент сброшен", Toast.LENGTH_SHORT).show()
        }
        addActionRow(actions, "Убрать все фигуры", "clear", { "чистый фон" }) {
            MawConfig.setBool("maw_bg_figures_enabled", false)
            refresh()
            Toast.makeText(context, "Фигуры скрыты", Toast.LENGTH_SHORT).show()
        }
        addCard(col, actions)

        MawSetupLinks.locate(this, glassRoot)
        fragmentView = glassRoot
        return glassRoot
    }

    private fun refresh() {
        MawGlass.refreshFastCache()
        MawGlass.invalidateCache()
        MawGlass.notifyStyleChanged()
    }

    private fun showColorDialog(context: Context, key: String, current: Int) {
        val edit = EditText(context).apply {
            setText(String.format("#%06X", 0xFFFFFF and current))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            hint = "#RRGGBB"
        }
        val wrap = LinearLayout(context).apply {
            setPadding(dp(20f), dp(8f), dp(20f), 0)
            addView(edit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }
        AlertDialog.Builder(context)
            .setTitle("Цвет градиента")
            .setView(wrap)
            .setPositiveButton("Применить") { _, _ ->
                val raw = edit.text?.toString()?.trim().orEmpty()
                val hex = if (raw.startsWith("#")) raw else "#$raw"
                try {
                    Color.parseColor(hex)
                    MawConfig.setString(key, hex.uppercase())
                    refresh()
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, "Нужен формат #RRGGBB", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showPresetDialog(context: Context) {
        val names = arrayOf("Sunset", "Ocean", "Violet Dream", "Mint", "Carbon", "Candy")
        val starts = arrayOf("#FF512F", "#0072FF", "#7F00FF", "#11998E", "#232526", "#FF6FD8")
        val ends = arrayOf("#DD2476", "#00C6FF", "#E100FF", "#38EF7D", "#414345", "#3813C2")
        AlertDialog.Builder(context)
            .setTitle("Готовые градиенты")
            .setItems(names) { _, which ->
                MawConfig.setString("maw_bg_gradient_start", starts[which])
                MawConfig.setString("maw_bg_gradient_end", ends[which])
                MawConfig.setBool("maw_bg_gradient_enabled", true)
                refresh()
            }
            .show()
    }

    private fun addSection(parent: LinearLayout, title: String) {
        parent.addView(TextView(parent.context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
            setPadding(dp(16f), dp(12f), dp(16f), dp(6f))
        })
    }

    private fun createCard(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6f), 0, dp(6f))
        background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
    }

    private fun addCard(parent: LinearLayout, card: View) {
        val lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT)
        lp.topMargin = dp(8f)
        parent.addView(card, lp)
    }

    private fun addSwitch(parent: LinearLayout, title: String, key: String, onChange: () -> Unit) {
        val ctx = parent.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        }
        row.addView(TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(Switch(ctx).apply {
            isChecked = MawConfig.boolValue(key)
            setOnCheckedChangeListener { _, checked ->
                MawConfig.setBool(key, checked)
                onChange()
            }
        }, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        MawSetupLinks.bind(row, "customize/$key")
        parent.addView(row)
    }

    private fun addInfo(parent: LinearLayout, title: String, value: String) {
        addRow(parent, title, value, null)
    }

    private fun addActionRow(parent: LinearLayout, title: String, key: String, value: () -> String, onClick: () -> Unit) {
        addRow(parent, title, value(), onClick)
        MawSetupLinks.bind(parent.getChildAt(parent.childCount - 1), "customize/$key")
    }

    private fun addRow(parent: LinearLayout, title: String, value: String, onClick: (() -> Unit)?) {
        val ctx = parent.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            if (onClick != null) setOnClickListener { onClick() }
            isClickable = onClick != null
            isFocusable = onClick != null
        }
        row.addView(TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(TextView(ctx).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(10f), 0, 0, 0)
        }, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        parent.addView(row)
    }
}
