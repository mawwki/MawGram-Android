package com.exteragram.messenger.maw

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog

/**
 * Non-dismissible bottom-sheet ban screen for the MawGram platform ban.
 *
 * Layout: drag handle, MawGram logo inside a red prohibition sign, title, reason and
 * two actions: "Подать апелляцию" (only once per ban) and "Выйти из аккаунта".
 * Back press and outside taps are blocked; the sheet rises from the bottom of the screen.
 */
class MawBanDialog(
    private val activity: Activity,
    private val onAppeal: () -> Unit,
    private val onLogout: () -> Unit
) {
    private val dialog = Dialog(activity)
    private val reasonView: TextView
    private val noteView: TextView
    private val appealButton: TextView
    private var appealSubmitted = false
    private var appealable = true
    private var appealStatus: String? = null
    private var banId = -1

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

        // Contrast text on the accent-colored primary button.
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
                bottomMargin = dp(16f)
            }
        )

        root.addView(
            MawBanLogoView(activity, 104f),
            LinearLayout.LayoutParams(dp(104f), dp(104f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(16f)
            }
        )

        root.addView(
            TextView(activity).apply {
                text = "Аккаунт заблокирован"
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = AndroidUtilities.bold()
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4f) }
        )

        reasonView = TextView(activity).apply {
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        root.addView(
            reasonView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14f) }
        )

        noteView = TextView(activity).apply {
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        root.addView(
            noteView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        )

        appealButton = TextView(activity).apply {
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
            appealButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(52f)
            ).apply { topMargin = dp(22f) }
        )

        val logoutButton = TextView(activity).apply {
            text = "Выйти из аккаунта"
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
            logoutButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(52f)
            ).apply { topMargin = dp(10f) }
        )

        dialog.setContentView(root)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnKeyListener { _, keyCode, _ -> keyCode == KeyEvent.KEYCODE_BACK }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = 0.62f }
        }

        appealButton.setOnClickListener {
            if (appealable && !appealSubmitted && appealStatus != "rejected") onAppeal()
        }
        logoutButton.setOnClickListener { onLogout() }
        setAppealState(false)
    }

    /** Returns true when the sheet is actually shown (false -> caller should retry). */
    fun show(): Boolean {
        if (isShowing()) return true
        return try {
            if (activity.isFinishing || activity.isDestroyed) return false
            val window = activity.window ?: return false
            if (window.decorView.windowToken == null) return false
            dialog.show()
            true
        } catch (t: Throwable) {
            FileLog.e("MawBanDialog show", t)
            false
        }
    }

    fun dismiss() {
        try {
            if (dialog.isShowing) dialog.dismiss()
        } catch (_: Throwable) {
        }
    }

    fun isShowing(): Boolean = try {
        dialog.isShowing
    } catch (_: Throwable) {
        false
    }

    fun update(ban: MawControlApi.Ban?, submitted: Boolean, status: String? = null) {
        val reason = MawControlApi.sanitizeText(ban?.reason.orEmpty(), 1000)
        if (reason.isNotEmpty()) {
            reasonView.text = "Причина: $reason"
            reasonView.visibility = View.VISIBLE
        } else {
            reasonView.visibility = View.GONE
        }
        appealable = ban?.appealable ?: true
        val newBanId = ban?.id ?: -1
        if (newBanId != banId) {
            banId = newBanId
            appealStatus = status
        } else if (status != null) {
            appealStatus = status
        }
        setAppealState(submitted, appealStatus)
    }

    /** The server refused an appeal for this ban: hide the appeal action for good. */
    fun setNotAppealable() {
        appealable = false
        setAppealState(appealSubmitted, appealStatus)
    }

    fun setAppealState(submitted: Boolean, status: String? = null) {
        appealSubmitted = submitted
        if (status != null) appealStatus = status
        if (!appealable) {
            appealButton.visibility = View.GONE
            appealButton.isEnabled = false
            appealButton.isClickable = false
            noteView.text = "Апелляция для этого бана недоступна."
            return
        }
        appealButton.visibility = View.VISIBLE
        when {
            appealStatus == "rejected" -> {
                appealButton.text = "Апелляция отклонена"
                appealButton.isEnabled = false
                appealButton.isClickable = false
                appealButton.alpha = 0.55f
                noteView.text = "Администрация отклонила апелляцию. Решение окончательное."
            }
            appealStatus == "resolved" -> {
                appealButton.text = "Апелляция одобрена"
                appealButton.isEnabled = false
                appealButton.isClickable = false
                appealButton.alpha = 0.55f
                noteView.text = "Апелляция одобрена администрацией."
            }
            submitted || appealStatus == "new" -> {
                appealButton.text = "Апелляция отправлена"
                appealButton.isEnabled = false
                appealButton.isClickable = false
                appealButton.alpha = 0.55f
                noteView.text = "Апелляция уже отправлена. Ожидайте решения администрации."
            }
            else -> {
                appealButton.text = "Подать апелляцию"
                appealButton.isEnabled = true
                appealButton.isClickable = true
                appealButton.alpha = 1f
                noteView.text = "Вы можете подать апелляцию — только один раз."
            }
        }
    }
}
