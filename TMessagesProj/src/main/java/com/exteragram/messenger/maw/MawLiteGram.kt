package com.exteragram.messenger.maw

/**
 * 1:1 port of Telegram/SourceFiles/extera/maw_litegram.h & maw_litegram.cpp.
 * All 10 UI declutter switches + 1-click presets.
 */
object MawLiteGram {

    @JvmStatic fun hideWallet(): Boolean = MawConfig.boolValue("maw_lite_hide_wallet")
    @JvmStatic fun hideStars(): Boolean = MawConfig.boolValue("maw_lite_hide_stars")
    @JvmStatic fun hidePremiumGifting(): Boolean = MawConfig.boolValue("maw_lite_hide_gifts")
    @JvmStatic fun hidePremium(): Boolean = MawConfig.boolValue("maw_lite_hide_premium")
    @JvmStatic fun hideBusiness(): Boolean = MawConfig.boolValue("maw_lite_hide_business")
    @JvmStatic fun hideCalls(): Boolean = MawConfig.boolValue("maw_lite_hide_calls")
    @JvmStatic fun hideContacts(): Boolean = MawConfig.boolValue("maw_lite_hide_contacts")
    @JvmStatic fun hideCreate(): Boolean = MawConfig.boolValue("maw_lite_hide_create")
    @JvmStatic fun hideEmojiBtn(): Boolean = MawConfig.boolValue("maw_lite_hide_emoji_btn")
    @JvmStatic fun hideAttachBtn(): Boolean = MawConfig.boolValue("maw_lite_hide_attach_btn")

    @JvmStatic
    fun hideAllMoneyAndPromo() {
        MawConfig.setBool("maw_lite_hide_wallet", true)
        MawConfig.setBool("maw_lite_hide_stars", true)
        MawConfig.setBool("maw_lite_hide_gifts", true)
        MawConfig.setBool("maw_lite_hide_premium", true)
        MawConfig.setBool("maw_lite_hide_business", true)
    }

    @JvmStatic
    fun showAllBack() {
        for (k in listOf(
            "maw_lite_hide_wallet",
            "maw_lite_hide_stars",
            "maw_lite_hide_gifts",
            "maw_lite_hide_premium",
            "maw_lite_hide_business",
            "maw_lite_hide_calls",
            "maw_lite_hide_contacts",
            "maw_lite_hide_create",
            "maw_lite_hide_emoji_btn",
            "maw_lite_hide_attach_btn"
        )) {
            MawConfig.setBool(k, false)
        }
    }
}
