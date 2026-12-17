package com.exteragram.messenger.maw

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import org.telegram.messenger.R
import kotlin.math.min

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

    private fun dp(value: Float): Int = AndroidUtilities.dp(value)

    private class LogoView(context: Context) : View(context) {
        private val logo: Bitmap? = try {
            BitmapFactory.decodeResource(context.resources, R.drawable.mawgram_logo_256)
        } catch (_: Throwable) {
            null
        }
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF3B30")
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val clipPath = Path()
        private val dst = RectF()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val size = AndroidUtilities.dp(104f)
            setMeasuredDimension(size, size)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val stroke = AndroidUtilities.dp(5f).toFloat()
            val logoRadius = min(width, height) / 2f - stroke

            // Logo clipped to a circle.
            canvas.save()
            clipPath.reset()
            clipPath.addCircle(cx, cy, logoRadius, Path.Direction.CW)
            canvas.clipPath(clipPath)
            dst.set(cx - logoRadius, cy - logoRadius, cx + logoRadius, cy + logoRadius)
            if (logo != null) {
                canvas.drawBitmap(logo, null, dst, bmpPaint)
            } else {
                canvas.drawColor(MawGlass.accentColor())
            }
            canvas.restore()

            // Red prohibition ring around the logo.
            val ringRadius = logoRadius + stroke * 0.5f
            ringPaint.strokeWidth = stroke
            canvas.drawCircle(cx, cy, ringRadius, ringPaint)

            // Diagonal red slash (top-left -> bottom-right).
            ringPaint.strokeWidth = AndroidUtilities.dp(6f).toFloat()
            val d = ringRadius * 0.70710678f
            canvas.drawLine(cx - d, cy - d, cx + d, cy + d, ringPaint)
        }
    }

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
            LogoView(activity),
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
            if (!appealSubmitted) onAppeal()
        }
        logoutButton.setOnClickListener { onLogout() }
        setAppealState(false)
    }

    fun show() {
        if (!dialog.isShowing) {
            try {
                dialog.show()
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

    fun isShowing(): Boolean = try {
        dialog.isShowing
    } catch (_: Throwable) {
        false
    }

    fun update(ban: MawControlApi.Ban?, submitted: Boolean) {
        val reason = MawControlApi.sanitizeText(ban?.reason.orEmpty(), 1000)
        if (reason.isNotEmpty()) {
            reasonView.text = "Причина: $reason"
            reasonView.visibility = View.VISIBLE
        } else {
            reasonView.visibility = View.GONE
        }
        setAppealState(submitted)
    }

    fun setAppealState(submitted: Boolean) {
        appealSubmitted = submitted
        if (submitted) {
            appealButton.text = "Апелляция отправлена"
            appealButton.isEnabled = false
            appealButton.isClickable = false
            appealButton.alpha = 0.55f
            noteView.text = "Апелляция уже отправлена. Ожидайте решения администрации."
        } else {
            appealButton.text = "Подать апелляцию"
            appealButton.isEnabled = true
            appealButton.isClickable = true
            appealButton.alpha = 1f
            noteView.text = "Вы можете подать апелляцию — только один раз."
        }
    }
}
