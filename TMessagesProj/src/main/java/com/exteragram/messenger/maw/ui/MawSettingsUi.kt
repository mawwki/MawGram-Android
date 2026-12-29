package com.exteragram.messenger.maw.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawGlass
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

/**
 * Shared building blocks for the MawGram settings screens.
 *
 * Every row is its own rounded glass card with a visible gap to the next one (instead of rows glued
 * together by a 2dp slit), and action rows carry a Lucide line icon in an accent-tinted badge plus a
 * trailing chevron. Keeping the row layout here makes the hub categories, the config backup screen
 * and the live wallpaper card look like one set.
 */
internal object MawSettingsUi {

    /** Gap between two neighbouring rows of the same group. */
    const val ROW_GAP_DP = 8f

    /** An action row: leading line icon ([iconRes], `R.drawable.maw_ic_*`), label and a tap handler. */
    data class Action(val iconRes: Int, val label: String, val route: String? = null, val onClick: () -> Unit)

    /** Accent-tinted background of the 36dp icon badge. */
    fun iconBadgeColor(): Int {
        val dark = MawGlass.isDarkTheme()
        return MawGlass.withAlpha(MawGlass.accentColor(), if (dark) 58 else 34)
    }

    /** Accent icon colour, nudged towards the text colour so it stays readable on the pale glass. */
    fun iconTintColor(): Int {
        val accent = MawGlass.accentColor()
        return if (MawGlass.isDarkTheme()) {
            MawGlass.blendColors(accent, Color.WHITE, 0.16)
        } else {
            MawGlass.blendColors(accent, Color.BLACK, 0.16)
        }
    }

    /** Trailing chevron colour: quiet grey that still reads on both themes. */
    fun chevronTintColor(): Int {
        return MawGlass.withAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 170)
    }

    /** Builds a full-width action row: [icon badge] [label] [chevron]. */
    @JvmOverloads
    fun actionRow(context: Context, item: Action, trailing: View? = null,
                  showChevron: Boolean = true, onLabel: ((TextView) -> Unit)? = null): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
        }

        val badge = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dpf2(12f)
                setColor(iconBadgeColor())
            }
        }
        val icon = ImageView(context).apply {
            setImageResource(item.iconRes)
            colorFilter = PorterDuffColorFilter(iconTintColor(), PorterDuff.Mode.SRC_IN)
        }
        badge.addView(icon, LayoutHelper.createLinear(20, 20))

        val label = TextView(context).apply {
            text = item.label
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            setLineSpacing(dp(1f).toFloat(), 1.1f)
            setPadding(dp(12f), 0, dp(8f), 0)
        }

        val chevron = ImageView(context).apply {
            setImageResource(R.drawable.maw_ic_chevron_right)
            colorFilter = PorterDuffColorFilter(chevronTintColor(), PorterDuff.Mode.SRC_IN)
        }

        row.addView(badge, LayoutHelper.createLinear(36, 36))
        row.addView(label, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        onLabel?.invoke(label)
        trailing?.let { row.addView(it, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT)) }
        if (showChevron) row.addView(chevron, LayoutHelper.createLinear(18, 18))

        row.setOnClickListener {
            MawBassSounds.play(MawBassSounds.Sound.CLICK)
            item.onClick()
        }
        item.route?.let { com.exteragram.messenger.maw.MawSetupLinks.bind(row, it) }
        return row
    }

    /** Appends [items] as separate cards, each preceded by [ROW_GAP_DP]. */
    fun addActions(parent: LinearLayout, items: List<Action>) {
        val ctx = parent.context
        items.forEach { item ->
            val lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT)
            lp.topMargin = dp(ROW_GAP_DP)
            parent.addView(actionRow(ctx, item), lp)
        }
    }

    /** Appends an already built card row with the standard gap above it. */
    fun addCard(parent: LinearLayout, view: android.view.View, gapDp: Float = ROW_GAP_DP) {
        val lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT)
        lp.topMargin = dp(gapDp)
        parent.addView(view, lp)
    }

    /** Section caption above a group of cards. */
    fun sectionTitle(context: Context, title: String): TextView {
        return TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            val glass = MawGlass.enabled()
            setTextColor(Theme.getColor(if (glass) Theme.key_windowBackgroundWhiteBlackText else Theme.key_windowBackgroundWhiteBlueHeader))
            if (glass) {
                background = GradientDrawable().apply {
                    cornerRadius = dpf2(14f)
                    setColor(MawGlass.withAlpha(Theme.getColor(Theme.key_windowBackgroundWhite), 220))
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) }
            }
            setPadding(dp(12f), dp(if (glass) 10f else 16f), dp(12f), dp(if (glass) 10f else 2f))
        }
    }
}
