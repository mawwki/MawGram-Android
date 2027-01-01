package com.exteragram.messenger.maw.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawStudio
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme

internal object MawStudioOptions {
    private const val STYLE = "maw_studio_bg_style"
    private const val RATE = "maw_studio_bg_fps"
    private const val SPEED = "maw_studio_bg_speed"
    private const val MODE = "maw_studio_bg_theme"
    private const val ACCENT = "maw_studio_bg_accent"
    private val styles = intArrayOf(0, -1, 1, 2, 3, 4, 5, 6)
    private val labels = intArrayOf(
        R.string.MawStudioOff, R.string.MawStudioRandom, R.string.MawStudioFan,
        R.string.MawStudioOptical, R.string.MawStudioLiquid, R.string.MawStudioCrystal,
        R.string.MawStudioVelvet, R.string.MawStudioChroma
    )


    fun show(host: BaseFragment, context: Context, label: Int) {
        when (label) {
            R.string.MawStudio -> showStyle(host, context)
            R.string.MawStudioSpeed -> showSpeed(host, context)
            R.string.MawStudioAccent -> showAccent(host, context)
            R.string.MawStudioRate -> host.showDialog(AlertDialog.Builder(context)
                .setTitle(getString(label))
                .setMessage(getString(R.string.MawStudioRateAuto))
                .setPositiveButton(getString(R.string.OK), null).create())
            R.string.MawStudioTheme -> showChoices(host, context, label,
                intArrayOf(R.string.MawStudioThemeAuto, R.string.MawStudioThemeDark, R.string.MawStudioThemeLight)
                    .map { getString(it) }, MawConfig.intValue(MODE)) { MawConfig.setInt(MODE, it) }
        }
    }

    private fun changed() {
        MawGlass.invalidateCache()
        MawGlass.notifyStyleChanged()
    }

    private fun body(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20f), dp(8f), dp(20f), dp(8f))
    }

    private fun label(context: Context) = TextView(context).apply {
        setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        textSize = 15f
        gravity = Gravity.CENTER
        setPadding(0, dp(6f), 0, dp(6f))
    }

    private fun showChoices(host: BaseFragment, context: Context, title: Int, names: List<String>,
                            selected: Int, apply: (Int) -> Unit) {
        host.showDialog(AlertDialog.Builder(context).setTitle(getString(title))
            .setItems(names.mapIndexed { i, name -> if (i == selected) "✓ $name" else name }.toTypedArray()) { _, i ->
                apply(i)
                changed()
            }.setNegativeButton(getString(R.string.Cancel), null).create())
    }

    private fun showStyle(host: BaseFragment, context: Context) {
        var selected = styles.indexOf(MawConfig.intValue(STYLE)).coerceAtLeast(0)
        val layout = body(context)
        val help = label(context).apply { text = getString(R.string.MawStudioHelp) }
        layout.addView(help, LinearLayout.LayoutParams(-1, -2))
        val preview = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                MawStudio.paintPreview(canvas, this, styles[selected])
            }
        }.apply {
            background = GradientDrawable().also {
                it.cornerRadius = dp(16f).toFloat()
                it.setColor(Theme.getColor(Theme.key_windowBackgroundWhite))
            }
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        layout.addView(preview, LinearLayout.LayoutParams(-1, dp(140f)))
        val title = label(context).apply {
            setTypeface(typeface, Typeface.BOLD)
            minLines = 2
            maxLines = 2
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun choose(delta: Int) {
            selected = (selected + delta + styles.size) % styles.size
            title.text = getString(labels[selected])
            preview.invalidate()
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun arrow(symbol: String, description: Int, delta: Int) = Button(context).apply {
            text = symbol
            contentDescription = getString(description)
            minWidth = 0
            minimumWidth = 0
            setPadding(0, 0, 0, 0)
            setOnClickListener { choose(delta) }
        }
        row.addView(arrow("‹", R.string.MawStudioPrevious, -1), LinearLayout.LayoutParams(dp(48f), dp(48f)))
        row.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(arrow("›", R.string.MawStudioNext, 1), LinearLayout.LayoutParams(dp(48f), dp(48f)))
        layout.addView(row, LinearLayout.LayoutParams(-1, -2))
        choose(0)
        host.showDialog(AlertDialog.Builder(context).setTitle(getString(R.string.MawStudio)).setView(layout)
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.ApplyTheme)) { _, _ ->
                if (styles[selected] != 0) MawConfig.setBool("maw_video_bg_enabled", false)
                MawConfig.setInt(STYLE, styles[selected])
                changed()
            }.create())
    }

    private fun showSpeed(host: BaseFragment, context: Context) {
        val layout = body(context)
        val caption = label(context)
        val slider = SeekBar(context).apply {
            max = 44
            progress = ((MawConfig.intValue(SPEED) + 2) / 5).coerceIn(0, max)
            contentDescription = getString(R.string.MawStudioSpeed)
        }
        fun update(value: Int) { caption.text = "${value * 5}%" }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = update(progress)
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        update(slider.progress)
        layout.addView(caption, LinearLayout.LayoutParams(-1, -2))
        layout.addView(slider, LinearLayout.LayoutParams(-1, dp(48f)))
        host.showDialog(AlertDialog.Builder(context).setTitle(getString(R.string.MawStudioSpeed)).setView(layout)
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.OK)) { _, _ ->
                MawConfig.setInt(SPEED, slider.progress * 5)
                changed()
            }.create())
    }

    private fun showAccent(host: BaseFragment, context: Context) {
        val current = runCatching { android.graphics.Color.parseColor(MawConfig.stringValue(ACCENT)) }
            .getOrDefault(MawGlass.accentColor())
        MawColorPickerDialog.show(host, context, getString(R.string.MawStudioAccent), current,
            resetTitle = getString(R.string.MawStudioAccentAuto),
            onReset = { MawConfig.setString(ACCENT, ""); changed() }) { hex ->
            MawConfig.setString(ACCENT, hex)
            changed()
        }
    }
}
