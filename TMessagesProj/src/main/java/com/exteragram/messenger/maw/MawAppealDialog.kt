package com.exteragram.messenger.maw

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.telegram.messenger.AndroidUtilities

/**
 * Appeal input sheet in the same bottom-sheet style as [MawBanDialog]:
 * drag handle, MawGram logo in a red prohibition sign, rounded input and accent button.
 */
class MawAppealDialog(
    private val activity: Activity,
    private val onSubmit: (String) -> Unit
) {
    private val dialog = Dialog(activity)
    private val input: EditText
    private var shownAt = 0L

    private fun dp(value: Float): Int = AndroidUtilities.dp(value)

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val dark = MawGlass.isDarkTheme()
        val accent = MawGlass.accentColor()
        val sheetBg = if (dark) Color.parseColor("#1B1B1F") else Color.WHITE
        val textPrimary = if (dark) Color.WHITE else Color.parseColor("#111114")
        val textSecondary = if (dark) Color.parseColor("#A2A2AA") else Color.parseColor("#6B6B73")
        val handleColor = if (dark) Color.parseColor("#3A3A40") else Color.parseColor("#D8D8DD")
        val secondaryBg = if (dark) Color.parseColor("#2A2A2F") else Color.parseColor("#F0F0F3")

        val r = Color.red(accent)
        val g = Color.green(accent)
        val b = Color.blue(accent)
        val luminance = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        val onAccent = if (luminance > 0.62f) Color.parseColor("#161616") else Color.WHITE

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(sheetBg)
                cornerRadii = floatArrayOf(
                    dp(26f).toFloat(), dp(26f).toFloat(),
                    dp(26f).toFloat(), dp(26f).toFloat(),
                    0f, 0f, 0f, 0f
                )
            }
            setPadding(dp(24f), dp(14f), dp(24f), dp(26f))
        }

        root.addView(
            View(activity).apply {
                background = GradientDrawable().apply {
                    setColor(handleColor)
                    cornerRadius = dp(2f).toFloat()
                }
            },
            LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14f)
            }
        )

        root.addView(
            MawBanLogoView(activity, 76f),
            LinearLayout.LayoutParams(dp(76f), dp(76f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12f)
            }
        )

        root.addView(
            TextView(activity).apply {
                text = "Апелляция"
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = AndroidUtilities.bold()
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(
            TextView(activity).apply {
                text = "на платформе MawGram"
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = AndroidUtilities.bold()
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2f) }
        )

        root.addView(
            TextView(activity).apply {
                text = "Опишите ситуацию. Апелляцию можно отправить только один раз."
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setLineSpacing(dp(2f).toFloat(), 1f)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        )

        input = EditText(activity).apply {
            hint = "Опишите ситуацию"
            setHintTextColor(textSecondary)
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(2000))
            minLines = 4
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f).toFloat()
                setColor(secondaryBg)
            }
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        root.addView(
            input,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16f) }
        )

        val submitButton = TextView(activity).apply {
            text = "Отправить"
            gravity = Gravity.CENTER
            setTextColor(onAccent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = AndroidUtilities.bold()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f).toFloat()
                setColor(accent)
            }
            isClickable = true
            isFocusable = true
        }
        root.addView(
            submitButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(52f)
            ).apply { topMargin = dp(18f) }
        )

        val cancelButton = TextView(activity).apply {
            text = "Отмена"
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = AndroidUtilities.bold()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16f).toFloat()
                setColor(secondaryBg)
            }
            isClickable = true
            isFocusable = true
        }
        root.addView(
            cancelButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(52f)
            ).apply { topMargin = dp(10f) }
        )

        // A scroll container lets the window resize for the IME on older Android too.
        dialog.setContentView(ScrollView(activity).apply {
            isScrollContainer = true
            addView(root)
        })
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = 0.62f }
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }

        submitButton.setOnClickListener {
            // Ignore a stray click that may arrive with the same tap that opened the sheet.
            if (SystemClock.uptimeMillis() - shownAt < 350L) return@setOnClickListener
            val text = MawControlApi.sanitizeText(input.text?.toString().orEmpty(), 2000)
            if (text.isEmpty()) {
                Toast.makeText(activity, "Введите текст апелляции", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dismiss()
            onSubmit(text)
        }
        cancelButton.setOnClickListener { dismiss() }
    }

    fun show() {
        if (!dialog.isShowing) {
            try {
                shownAt = SystemClock.uptimeMillis()
                dialog.show()
                input.requestFocus()
            } catch (_: Throwable) {
            }
        }
    }

    fun dismiss() {
        try {
            if (dialog.isShowing) dialog.dismiss()
        } catch (_: Throwable) {
        }
    }
}
