package com.exteragram.messenger.maw

/** Display-only item; never inserted into Telegram's StarGift list or its RPCs. */
data class MawProfileGift(
    val recipientId: Long,
    val tier: String,
    val number: Int,
    val message: String,
    val supporter: MawSupporterGift?,
    val controlDate: String = ""
) {
    companion object {
        @JvmStatic
        fun hasGift(account: Int, userId: Long): Boolean =
            userId > 0 &&
                (MawGiftStore.giftFor(userId, account) != null || MawControlBadges.hasGift(userId))

        @JvmStatic
        fun forUser(account: Int, userId: Long): List<MawProfileGift> {
            if (userId <= 0) return emptyList()
            val result = ArrayList<MawProfileGift>(2)
            val gift = MawGiftStore.giftFor(userId, account)
            if (gift != null) {
                result.add(MawProfileGift(userId, gift.tier, gift.number, gift.message, gift))
            }
            val badge = MawControlBadges.gift(userId)
            val tier = badge?.tier
            if (badge != null && tier != null && !(gift?.number == badge.number && gift.tier == tier)) {
                result.add(MawProfileGift(userId, tier, badge.number, badge.message, null, badge.issuedAt))
            }
            return result
        }
    }
}
