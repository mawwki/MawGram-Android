package com.exteragram.messenger.maw.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.ColorPicker
import org.telegram.ui.Components.LayoutHelper
import java.util.Locale

/** One visual picker for theme, background gradient and Studio colors. Drafts never touch config. */
internal object MawColorPickerDialog {
    private val presets = intArrayOf(
        0xFFE57373.toInt(), 0xFFFFB74D.toInt(), 0xFFFFD54F.toInt(),
        0xFF81C784.toInt(), 0xFF57C7A5.toInt(), 0xFF4CC9F0.toInt(),
        0xFF64B5F6.toInt(), 0xFF9B72CF.toInt(), 0xFFBA68C8.toInt(),
        0xFFA6979C.toInt(), Color.WHITE, 0xFF202124.toInt()
    )

    fun hex(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

    fun show(host: BaseFragment, context: Context, title: String, current: Int,
             resetTitle: String? = null, onReset: (() -> Unit)? = null, onApply: (String) -> Unit) {
        var selected = current or Color.BLACK
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4f), 0, dp(8f))
        }
        val preview = View(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat(); setColor(selected) }
            contentDescription = hex(selected)
        }
        body.addView(preview, LayoutHelper.createLinear(-1, 36, 20f, 0f, 20f, 8f))
        val swatches = ArrayList<Pair<View, GradientDrawable>>(presets.size)
        fun update(color: Int) {
            selected = color or Color.BLACK
            (preview.background as GradientDrawable).setColor(selected)
            preview.contentDescription = hex(selected)
            for ((index, pair) in swatches.withIndex()) {
                val checked = presets[index] == selected
                pair.first.isSelected = checked
                pair.second.setStroke(dp(if (checked) 3f else 1f),
                    Theme.getColor(if (checked) Theme.key_dialogTextBlack else Theme.key_divider))
            }
        }
        // Telegram's native View picker supplies a continuous hue/saturation palette,
        // brightness slider, synchronized HEX field and touch handling in scroll containers.
        val picker = ColorPicker(context, false, object : ColorPicker.ColorPickerDelegate {
            override fun setColor(color: Int, num: Int, applyNow: Boolean) = update(color)
        }).apply {
            setResourcesProvider(host.resourceProvider)
            setType(0, false, 1, 1, false, 0, false)
            setColor(selected, 0)
        }
        for (row in 0..1) {
            val strip = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), 0, dp(12f), 0)
            }
            for (column in 0..5) {
                val color = presets[row * 6 + column]
                val fill = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
                val swatch = View(context).apply {
                    background = fill
                    contentDescription = hex(color)
                    setOnClickListener { picker.setColor(color, 0); update(color) }
                }
                // 44dp touch targets, with a smaller circle inside each target.
                val target = android.widget.FrameLayout(context)
                target.addView(swatch, LayoutHelper.createFrame(-1, -1f, Gravity.CENTER, 6f, 6f, 6f, 6f))
                target.contentDescription = hex(color)
                target.isFocusable = true
                target.setOnClickListener { swatch.performClick() }
                strip.addView(target, LinearLayout.LayoutParams(0, dp(44f), 1f))
                swatches.add(swatch to fill)
            }
            body.addView(strip, LayoutHelper.createLinear(-1, 44))
        }
        body.addView(picker, LayoutHelper.createLinear(-1, 300, 0f, 8f, 0f, 0f))
        update(selected)
        val scroll = ScrollView(context).apply {
            isFillViewport = false
            addView(body)
        }
        val builder = AlertDialog.Builder(context, host.resourceProvider)
            .setTitle(title).setView(scroll)
            .setPositiveButton(getString(R.string.ApplyTheme)) { _, _ -> onApply(hex(selected)) }
            .setNegativeButton(getString(R.string.Cancel), null)
        builder.makeCustomMaxHeight()
        if (resetTitle != null && onReset != null) builder.setNeutralButton(resetTitle) { _, _ -> onReset() }
        val dialog = builder.create()
        host.showDialog(dialog) { picker.hideKeyboard() }
    }
}
