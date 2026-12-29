package com.exteragram.messenger.maw

import android.graphics.Color
import android.util.SparseIntArray
import org.telegram.ui.ActionBar.Theme

/**
 * Ultra-fast zero-allocation dynamic tonal color overlay for MawGram's 4 style modes:
 *   0 = Glass + MD3E
 *   1 = MD3E (tonal surfaces only, ZERO 1px borders/dividers)
 *   2 = baseMD3 (beta 0.5 style)
 *   3 = Telegram (returns NO_OVERRIDE — stock colors untouched)
 *
 * Precomputes immutable SparseIntArray lookup tables on style/accent change only.
 * Hot path resolveColorOrSentinel(...) performs ZERO allocations, ZERO locks, ZERO string parsing.
 */
object MawThemeOverlay {

    private const val NO_OVERRIDE = 0x00000001

    @Volatile
    private var cachedMode: Int = -1

    @Volatile
    private var cachedVersion: Int = -1

    @Volatile
    private var lightTable: SparseIntArray = SparseIntArray(0)

    @Volatile
    private var darkTable: SparseIntArray = SparseIntArray(0)

    @JvmStatic
    fun invalidateCache() {
        cachedVersion = -1
    }

    private fun ensureTables() {
        val ver = MawGlass.styleVersion()
        if (cachedVersion == ver) return
        // Only rebuilds take the lock; the hot resolve path stays lock-free.
        synchronized(this) {
            if (cachedVersion == ver) return
            val mode = MawGlass.currentStyleMode()
            cachedMode = mode
            if (mode == MawGlass.STYLE_TELEGRAM) {
                lightTable = SparseIntArray(0)
                darkTable = SparseIntArray(0)
                cachedVersion = ver
                return
            }
            val accent = MawGlass.accentColor()
            lightTable = buildTable(mode, accent, false)
            darkTable = buildTable(mode, accent, true)
            cachedVersion = ver
        }
    }

    private fun buildTable(mode: Int, accent: Int, dark: Boolean): SparseIntArray {
        val map = SparseIntArray(80)
        val pal = MawPalette.compute(accent, dark)

        // Zero 1px dividers/borders in MD3E mode (Glass+MD3E keeps subtle translucent dividers)
        if (mode == MawGlass.STYLE_MD3E) {
            map.put(Theme.key_divider, Color.TRANSPARENT)
            map.put(Theme.key_chat_inBubbleShadow, Color.TRANSPARENT)
            map.put(Theme.key_chat_outBubbleShadow, Color.TRANSPARENT)
            map.put(Theme.key_chat_messagePanelShadow, Color.TRANSPARENT)
            map.put(Theme.key_windowBackgroundGrayShadow, Color.TRANSPARENT)
        } else if (MawGlass.enabled()) {
            map.put(Theme.key_divider, if (dark) Color.argb(26, 255, 255, 255) else Color.argb(28, 0, 0, 0))
            map.put(Theme.key_windowBackgroundGrayShadow, Color.TRANSPARENT)
            map.put(Theme.key_chat_messagePanelShadow, Color.TRANSPARENT)
        }

        val primaryColor = if (mode == MawGlass.STYLE_BASE_MD3) accent else pal.primary
        if (MawGlass.enabled() || mode == MawGlass.STYLE_MD3E) {
            val text = if (dark) 0xfff3f0f6.toInt() else 0xff211f25.toInt()
            map.put(Theme.key_glass_tabSelectedText, primaryColor)
            map.put(Theme.key_glass_tabUnselected, MawGlass.withAlpha(text, 205))
            map.put(Theme.key_actionBarTabActiveText, primaryColor)
            map.put(Theme.key_actionBarTabLine, primaryColor)
            map.put(Theme.key_actionBarDefaultSearch, text)
            map.put(Theme.key_actionBarDefaultSearchPlaceholder, MawGlass.withAlpha(text, 165))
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

        when (mode) {
            MawGlass.STYLE_MD3E -> {
                map.put(Theme.key_windowBackgroundGray, pal.surface)
                map.put(Theme.key_dialogBackgroundGray, pal.surface)
                map.put(Theme.key_windowBackgroundWhite, pal.surfaceContainerLow)
                map.put(Theme.key_dialogBackground, pal.surfaceContainerLow)
                map.put(Theme.key_actionBarDefault, pal.surfaceContainerLow)
                map.put(Theme.key_actionBarDefaultArchived, pal.surfaceContainerLow)
                map.put(Theme.key_dialogTopBackground, pal.surfaceContainerLow)
                map.put(Theme.key_actionBarDefaultSubmenuBackground, pal.surfaceContainer)
                map.put(Theme.key_chat_messagePanelBackground, pal.surfaceContainer)
                map.put(Theme.key_chat_inBubble, pal.surfaceContainerHigh)
                map.put(Theme.key_chat_inBubbleSelected, pal.surfaceContainerHighest)
                map.put(Theme.key_chat_outBubble, pal.primaryContainer)
                map.put(Theme.key_chat_outBubbleGradient1, pal.primaryContainer)
                map.put(Theme.key_chat_outBubbleGradient2, pal.primaryContainer)
                map.put(Theme.key_chat_outBubbleGradient3, pal.primaryContainer)
                map.put(Theme.key_chat_outBubbleSelected, MawGlass.blendColors(pal.primaryContainer, pal.primary, 0.32))
                val fg = if (dark) Color.rgb(235, 232, 238) else Color.rgb(28, 25, 32)
                map.put(Theme.key_actionBarDefaultTitle, fg)
                map.put(Theme.key_actionBarDefaultIcon, fg)
                map.put(Theme.key_windowBackgroundWhiteBlackText, fg)

                // Search results: rows in a light accent tint (a bit lighter than the accent plate), headers a step deeper
                map.put(Theme.key_maw_searchRow, pal.surfaceContainer)
                map.put(Theme.key_graySection, MawGlass.blendColors(pal.surfaceContainerHigh, accent, 0.10))
            }

            MawGlass.STYLE_BASE_MD3 -> {
                val baseSurf = MawGlass.blendColors(
                    if (dark) Color.rgb(20, 19, 25) else Color.rgb(246, 244, 250),
                    accent,
                    if (dark) 0.11 else 0.07
                )
                val graySurf = MawGlass.blendColors(baseSurf, if (dark) Color.BLACK else Color.WHITE, 0.18)
                val panelSurf = MawGlass.blendColors(baseSurf, accent, 0.10)
                val inB = MawGlass.blendColors(if (dark) Color.rgb(28, 27, 34) else Color.rgb(248, 247, 252), accent, 0.08)
                val outB = MawGlass.blendColors(
                    if (dark) Color.rgb(38, 34, 46) else Color.rgb(234, 228, 242),
                    accent,
                    if (dark) 0.38 else 0.30
                )
                map.put(Theme.key_windowBackgroundGray, graySurf)
                map.put(Theme.key_dialogBackgroundGray, graySurf)
                map.put(Theme.key_windowBackgroundWhite, baseSurf)
                map.put(Theme.key_dialogBackground, baseSurf)
                map.put(Theme.key_actionBarDefault, baseSurf)
                map.put(Theme.key_dialogTopBackground, baseSurf)
                map.put(Theme.key_chat_messagePanelBackground, panelSurf)
                map.put(Theme.key_actionBarDefaultSubmenuBackground, panelSurf)
                map.put(Theme.key_chat_inBubble, inB)
                map.put(Theme.key_chat_outBubble, outB)
                map.put(Theme.key_chat_outBubbleGradient1, outB)
                map.put(Theme.key_chat_outBubbleGradient2, outB)
                map.put(Theme.key_chat_outBubbleGradient3, outB)

                map.put(Theme.key_maw_searchRow, if (dark) MawGlass.blendColors(baseSurf, accent, 0.05) else MawGlass.blendColors(accent, Color.WHITE, 0.72))
                map.put(Theme.key_graySection, MawGlass.blendColors(graySurf, accent, 0.08))
            }

            MawGlass.STYLE_GLASS_MD3E -> {
                val panelAlpha = MawGlass.panelOpacity() / 100f
                val bubbleAlpha = (MawGlass.bubbleOpacity() / 100f).coerceIn(0.20f, 0.95f)
                val unified = MawGlass.unifiedBackground()

                val glassBar = MawGlass.withAlphaF(
                    if (dark) Color.rgb(22, 22, 28) else Color.rgb(252, 251, 255),
                    // A bar drawn by this color alone has no blur of the content scrolling under it: it must stay dense,
                    // otherwise the rows read sharply through it (the glass drawables of the screens tint over it)
                    if (unified) (panelAlpha * 0.55f + 0.50f).coerceIn(0.90f, 0.98f) else 0.96f
                )
                val glassComposer = MawGlass.withAlphaF(
                    if (dark) Color.rgb(24, 24, 32) else Color.rgb(254, 253, 255),
                    (panelAlpha + 0.16f).coerceIn(0.42f, 0.74f)
                )

                // Keep base window surfaces OPAQUE so sliding/switching chats NEVER ghosts or bleeds through!
                // True frosted Liquid Glass cards are drawn by BitmapSectionsItemDecoration & MawGlassCards over the opaque blurred backdrop!
                val solidBg = if (dark) MawGlass.blendColors(Color.rgb(18, 18, 23), accent, 0.06) else MawGlass.blendColors(Color.rgb(242, 242, 247), accent, 0.04)
                val solidCard = if (dark) MawGlass.blendColors(Color.rgb(28, 28, 35), accent, 0.07) else Color.WHITE
                map.put(Theme.key_windowBackgroundGray, solidBg)
                map.put(Theme.key_dialogBackgroundGray, solidBg)
                map.put(Theme.key_windowBackgroundWhite, solidCard)
                map.put(Theme.key_dialogBackground, solidCard)
                map.put(Theme.key_actionBarDefault, glassBar)
                map.put(Theme.key_actionBarDefaultArchived, glassBar)
                map.put(Theme.key_dialogTopBackground, glassBar)
                map.put(Theme.key_actionBarDefaultSubmenuBackground, MawGlass.withAlphaF(if (dark) Color.rgb(30, 30, 38) else Color.rgb(254, 253, 255), 0.97f))
                map.put(Theme.key_chat_messagePanelBackground, glassComposer)

                val inBubble = MawGlass.withAlphaF(
                    if (dark) Color.rgb(24, 22, 30) else Color.WHITE,
                    maxOf(0.36f, bubbleAlpha - 0.06f)
                )
                val outBubble = MawGlass.withAlphaF(
                    MawGlass.blendColors(Color.WHITE, accent, if (dark) 0.28 else 0.35),
                    (bubbleAlpha * if (dark) 0.56f else 0.72f).coerceIn(0.26f, 0.76f)
                )
                val outSelected = MawGlass.withAlphaF(
                    MawGlass.blendColors(pal.primaryContainer, accent, 0.42),
                    minOf(0.86f, bubbleAlpha + 0.18f)
                )

                map.put(Theme.key_chat_inBubble, inBubble)
                map.put(Theme.key_chat_inBubbleSelected, MawGlass.withAlphaF(if (dark) Color.rgb(48, 44, 58) else Color.rgb(236, 232, 242), 0.78f))
                map.put(Theme.key_chat_outBubble, outBubble)
                map.put(Theme.key_chat_outBubbleGradient1, outBubble)
                map.put(Theme.key_chat_outBubbleGradient2, outBubble)
                map.put(Theme.key_chat_outBubbleGradient3, outBubble)
                map.put(Theme.key_chat_outBubbleSelected, outSelected)

                val fg = if (dark) Color.rgb(244, 242, 248) else Color.rgb(24, 22, 28)
                val outFg = if (dark) Color.WHITE else Color.rgb(28, 25, 32)
                map.put(Theme.key_actionBarDefaultTitle, fg)
                map.put(Theme.key_actionBarDefaultIcon, fg)
                map.put(Theme.key_windowBackgroundWhiteBlackText, fg)
                map.put(Theme.key_chat_messageTextOut, outFg)
                map.put(Theme.key_chat_outTimeText, MawGlass.withAlpha(outFg, 200))
                map.put(Theme.key_chat_outSentCheck, MawGlass.withAlpha(outFg, 220))
                map.put(Theme.key_chat_outSentCheckRead, MawGlass.withAlpha(outFg, 235))
                map.put(Theme.key_chat_inTimeText, MawGlass.withAlpha(fg, 175))

                if (MawGlass.borderEnabled()) {
                    val bdr = MawGlass.glassBorderColor(dark, false)
                    map.put(Theme.key_chat_inBubbleShadow, bdr)
                    map.put(Theme.key_chat_outBubbleShadow, bdr)
                }

                // Search results: rows in a light accent tint (a bit lighter than the accent plate), headers a step deeper
                map.put(Theme.key_maw_searchRow, if (dark) MawGlass.blendColors(Color.rgb(28, 28, 35), accent, 0.14) else MawGlass.blendColors(accent, Color.WHITE, 0.72))
                map.put(Theme.key_graySection, MawGlass.blendColors(pal.surfaceContainerHigh, accent, 0.10))
            }
        }
        return map
    }

    @JvmStatic
    fun resolveColorOrSentinel(key: Int, dark: Boolean): Int {
        ensureTables()
        if (cachedMode == MawGlass.STYLE_TELEGRAM) return NO_OVERRIDE
        val table = if (dark) darkTable else lightTable
        return table.get(key, NO_OVERRIDE)
    }

    @JvmStatic
    fun isSentinel(color: Int): Boolean = color == NO_OVERRIDE
}
