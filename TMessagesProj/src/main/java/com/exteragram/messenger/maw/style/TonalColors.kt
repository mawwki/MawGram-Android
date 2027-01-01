package com.exteragram.messenger.maw.style

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.util.SparseIntArray
import com.exteragram.messenger.maw.MawGlass
import com.exteragram.messenger.maw.MawGlass.blendColors
import com.exteragram.messenger.maw.MawGlass.withAlpha
import com.exteragram.messenger.maw.MawGlass.withAlphaF
import com.exteragram.messenger.maw.MawPalette
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.Theme
import kotlin.math.max
import kotlin.math.min

/** Pure tonal role mapping, explicitly opted into by each material provider. */
internal object TonalColors {
    fun build(settings: StyleSettings, dark: Boolean, primaryColor: Int, expressive: Boolean): SparseIntArray {
        val map = SparseIntArray(100)
        val accent = settings.accent
        val pal = MawPalette.compute(accent, dark)
        if (expressive) {
            val text = if (dark) 0xfff3f0f6.toInt() else 0xff211f25.toInt()
            map.put(Theme.key_glass_tabSelectedText, primaryColor)
            map.put(Theme.key_glass_tabUnselected, withAlpha(text, 205))
            map.put(Theme.key_actionBarTabActiveText, primaryColor)
            map.put(Theme.key_actionBarTabLine, primaryColor)
            map.put(Theme.key_actionBarDefaultSearch, text)
            map.put(Theme.key_actionBarDefaultSearchPlaceholder, withAlpha(text, 165))
        }
        val pressedColor = MawGlass.blendColors(primaryColor, if (dark) Color.WHITE else Color.BLACK, 0.14)

        // Use the generated tonal pair, not white-on-bright-accent: contrast is
        // >=6.5:1 for every preset accent in both light and dark themes.
        val badgeActiveBg = pal.primaryContainer
        val badgeActiveFg = org.telegram.ui.Cells.DialogCell.counterInk(badgeActiveBg)
        val bannerCheckedBg = pal.primaryContainer
        val bannerUncheckedBg = if (dark) {
            MawGlass.withAlpha(MawGlass.blendColors(Color.rgb(44, 40, 52), accent, 0.14), 215)
        } else {
            // Light unchecked segments also carry the dark onPrimaryContainer text.
            MawGlass.withAlpha(MawGlass.blendColors(Color.WHITE, accent, 0.14), 225)
        }

        val primaryKeys = intArrayOf(
            Theme.key_chats_actionBackground,
            Theme.key_featuredStickers_addButton,
            Theme.key_switchTrackChecked,
            Theme.key_switchTrackBlueChecked,
            Theme.key_switch2TrackChecked,
            Theme.key_checkboxSquareBackground,
            Theme.key_checkbox,
            Theme.key_profile_actionBackground,
            Theme.key_profile_verifiedBackground,
            Theme.key_chat_messagePanelSend,
            Theme.key_chat_messagePanelVoiceBackground,
            Theme.key_windowBackgroundWhiteBlueButton,
            Theme.key_windowBackgroundWhiteBlueIcon,
            Theme.key_windowBackgroundWhiteBlueHeader,
            Theme.key_windowBackgroundWhiteBlueText,
            Theme.key_windowBackgroundWhiteBlueText2,
            Theme.key_windowBackgroundWhiteBlueText3,
            Theme.key_windowBackgroundWhiteBlueText4,
            Theme.key_windowBackgroundWhiteBlueText5,
            Theme.key_windowBackgroundWhiteBlueText6,
            Theme.key_windowBackgroundWhiteBlueText7,
            Theme.key_windowBackgroundWhiteValueText,
            Theme.key_windowBackgroundWhiteLinkText,
            Theme.key_windowBackgroundWhiteInputFieldActivated,
            Theme.key_chat_messagePanelCursor,
            Theme.key_profile_tabSelectedText,
            Theme.key_profile_tabSelectedLine,
            Theme.key_glass_tabSelected,
            Theme.key_telegram_color
        )
        for (k in primaryKeys) map.put(k, primaryColor)

        map.put(Theme.key_chats_actionPressedBackground, pressedColor)
        map.put(Theme.key_featuredStickers_addButton2, pressedColor)
        map.put(Theme.key_featuredStickers_addButtonPressed, pressedColor)
        map.put(Theme.key_profile_actionPressedBackground, pressedColor)

        // High-contrast unread counters & checked/unchecked banner cells (fixes Plugins & muted badge readability!)
        map.put(Theme.key_chats_unreadCounter, badgeActiveBg)
        map.put(Theme.key_chats_unreadCounterMuted, if (dark) Color.argb(92, 255, 255, 255) else Color.argb(82, 0, 0, 0))
        map.put(Theme.key_chats_unreadCounterText, badgeActiveFg)
        map.put(Theme.key_topics_unreadCounter, badgeActiveBg)
        map.put(Theme.key_topics_unreadCounterMuted, if (dark) Color.argb(92, 255, 255, 255) else Color.argb(82, 0, 0, 0))

        map.put(Theme.key_windowBackgroundChecked, bannerCheckedBg)
        map.put(Theme.key_windowBackgroundUnchecked, bannerUncheckedBg)
        map.put(Theme.key_windowBackgroundCheckText, badgeActiveFg)

        val onPrimaryKeys = intArrayOf(
            Theme.key_chats_actionIcon,
            Theme.key_checkboxCheck,
            Theme.key_checkboxSquareCheck,
            Theme.key_switchTrackBlueThumbChecked,
            Theme.key_profile_verifiedCheck,
            Theme.key_profile_actionIcon
        )
        for (k in onPrimaryKeys) map.put(k, pal.onPrimary)

        map.put(Theme.key_windowBackgroundWhiteLinkSelection, MawGlass.withAlpha(pal.primary, 48))

        // Accent-tinted surface for the "start a new chat" hint under the chat list (same accent plate as the dialogs chrome;
        // in the dark theme it is kept deep enough for the grey hint text to stay readable)
        val hintSurface = if (dark) MawGlass.blendColors(accent, Color.rgb(18, 18, 23), 0.74) else MawGlass.blendColors(accent, Color.WHITE, 0.58)
        map.put(Theme.key_maw_hintSurface, hintSurface)

        return map
    }
}
