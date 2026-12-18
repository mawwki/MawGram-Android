package com.exteragram.messenger.maw

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

/**
 * Official MawGram channel (https://t.me/mawgram_fork).
 *
 * - Marks the channel with a verified-style checkmark next to its name in the chat header,
 *   profile and chat list.
 * - Plays the one-shot "running cats" animation when the user enters the channel chat.
 *   The animation is rate-limited to once per 3 hours (persisted across launches).
 */
object MawOfficialChannel {

    const val USERNAME = "mawgram_fork"
    const val CATS_COOLDOWN_MS = 3L * 60L * 60L * 1000L
    /** MawGram brand colour used for the official channel checkmark (#AD9A9E). */
    const val BADGE_COLOR: Int = 0xFFAD9A9E.toInt()

    /** Official MawGram accounts that get the same checkmark as the official channel. */
    private val OFFICIAL_USER_IDS: Set<Long> = setOf(1312687739L, 5592511182L, 5026834657L)

    private const val PREFS_NAME = "mawgram_official_channel"
    private const val KEY_CATS_LAST_MS = "cats_last_shown_ms"

    private var badgeAreaDrawable: Drawable? = null
    private var badgeCheckDrawable: Drawable? = null
    private var badgeProfileDrawable: Drawable? = null

    /**
     * The running-cats animation is part of the "Смешнявки" (fun) features and only plays when
     * the Komaru cats and MawGram animations are enabled in settings.
     */
    @JvmStatic
    fun catsRunEnabled(): Boolean {
        return MawConfig.boolValue("cats_enabled") && MawConfig.boolValue("maw_anim_enabled")
    }

    @JvmStatic
    fun isOfficialUser(userId: Long): Boolean = OFFICIAL_USER_IDS.contains(userId)

    @JvmStatic
    fun isOfficial(user: TLRPC.User?): Boolean = user != null && isOfficialUser(user.id)

    /** Role/platform icon drawn before a user's name: 1312687739 — Android, 5026834657 — Windows, 5592511182 — crown. */
    @JvmStatic
    fun roleIconRes(userId: Long): Int = when (userId) {
        1312687739L -> R.drawable.maw_ic_android
        5026834657L -> R.drawable.maw_ic_windows
        5592511182L -> R.drawable.maw_ic_crown
        else -> 0
    }

    @JvmStatic
    fun hasRoleIcon(userId: Long): Boolean = roleIconRes(userId) != 0

    /** A fresh role icon tinted with the MawGram colour, for drawing before a user's name. */
    @JvmStatic
    fun newRoleIconDrawable(userId: Long): Drawable? {
        val res = roleIconRes(userId)
        if (res == 0) return null
        val ctx = ApplicationLoader.applicationContext ?: return null
        val d = ContextCompat.getDrawable(ctx, res)?.mutate() ?: return null
        d.setColorFilter(PorterDuffColorFilter(BADGE_COLOR, PorterDuff.Mode.SRC_IN))
        return d
    }

    /**
     * Badges drawn before a user's name as one horizontal row: the MawGift badge (if any) on the left and the
     * role/platform icon (Android/Windows/crown) on the right. The gift never replaces or overlaps the role icon.
     * Returns the single badge when only one of them is available, or null when there are none.
     */
    @JvmStatic
    fun badgeRowDrawable(account: Int, userId: Long, sizePx: Int): Drawable? {
        var gift: Drawable? = null
        try {
            gift = MawGiftStore.badgeDrawable(account, userId, sizePx)
        } catch (t: Throwable) {
            FileLog.e(t)
        }
        val role = if (hasRoleIcon(userId)) newRoleIconDrawable(userId) else null
        if (gift == null) return role
        if (role == null) return gift
        return MawBadgeRowDrawable(gift, role, AndroidUtilities.dp(2f))
    }

    /** Tinted starburst background of the official checkmark (#AD9A9E). Shared across views, UI thread only. */
    @JvmStatic
    fun officialBadgeArea(): Drawable? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        var d = badgeAreaDrawable
        if (d == null) {
            d = ContextCompat.getDrawable(ctx, R.drawable.verified_area)?.mutate()
            d?.setColorFilter(PorterDuffColorFilter(BADGE_COLOR, PorterDuff.Mode.MULTIPLY))
            badgeAreaDrawable = d
        }
        return d
    }

    /** White checkmark glyph drawn on top of [officialBadgeArea]. */
    @JvmStatic
    fun officialBadgeCheck(): Drawable? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        var d = badgeCheckDrawable
        if (d == null) {
            d = ContextCompat.getDrawable(ctx, R.drawable.verified_check)?.mutate()
            d?.setColorFilter(PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.MULTIPLY))
            badgeCheckDrawable = d
        }
        return d
    }

    /** Large profile-header variant of the official checkmark, tinted with the MawGram colour. */
    @JvmStatic
    fun officialBadgeProfile(): Drawable? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        var d = badgeProfileDrawable
        if (d == null) {
            d = ContextCompat.getDrawable(ctx, R.drawable.verified_profile)?.mutate()
            d?.setColorFilter(PorterDuffColorFilter(BADGE_COLOR, PorterDuff.Mode.MULTIPLY))
            badgeProfileDrawable = d
        }
        return d
    }

    @JvmStatic
    fun isOfficialUsername(username: String?): Boolean {
        return !username.isNullOrBlank() && username.equals(USERNAME, ignoreCase = true)
    }

    @JvmStatic
    fun isOfficial(chat: TLRPC.Chat?): Boolean {
        if (chat == null) return false
        if (isOfficialUsername(chat.username)) return true
        val usernames = chat.usernames
        if (usernames != null) {
            for (u in usernames) {
                if (u != null && isOfficialUsername(u.username)) return true
            }
        }
        return false
    }

    private fun prefs(): SharedPreferences? {
        val ctx: Context = ApplicationLoader.applicationContext ?: return null
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /**
     * Atomically checks the 3-hour cooldown and records the show time.
     * Returns true only for the single caller that is allowed to play the animation now.
     */
    @JvmStatic
    @Synchronized
    @JvmOverloads
    fun claimCatsRun(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!catsRunEnabled()) return false
        val p = prefs() ?: return false
        val last = p.getLong(KEY_CATS_LAST_MS, 0L)
        if (last > 0L && nowMs >= last && nowMs - last < CATS_COOLDOWN_MS) {
            return false
        }
        p.edit().putLong(KEY_CATS_LAST_MS, nowMs).apply()
        return true
    }

    /** Shows the channel/developer bulletin when the user taps the checkmark. */
    @JvmStatic
    @JvmOverloads
    fun showOfficialBulletin(fragment: BaseFragment?, forUser: Boolean = false) {
        if (fragment == null || fragment.parentActivity == null) return
        try {
            val title = if (forUser) "Разработчик MawGram" else "Официальный канал MawGram"
            val subtitle = if (forUser) "Это разработчик клиента MawGram" else "Это официальный Telegram-канал MawGram"
            BulletinFactory.of(fragment)
                .createSimpleBulletin(
                    R.raw.contact_check,
                    title,
                    subtitle
                )
                .show()
        } catch (t: Throwable) {
            FileLog.e("MawOfficialChannel showOfficialBulletin", t)
        }
    }

    /** Shows a bulletin describing the tapped platform/personality icon. */
    @JvmStatic
    fun showRoleBulletin(fragment: BaseFragment?, userId: Long) {
        if (fragment == null || fragment.parentActivity == null) return
        val title: String
        val subtitle: String
        when (userId) {
            1312687739L -> {
                title = "Разработчик Android-версии"
                subtitle = "Это разработчик Android-версии клиента MawGram"
            }
            5026834657L -> {
                title = "Разработчик Windows-версии"
                subtitle = "Это разработчик Windows-версии клиента MawGram"
            }
            5592511182L -> {
                title = "Основатель MawGram"
                subtitle = "Это основатель MawGram"
            }
            else -> return
        }
        try {
            BulletinFactory.of(fragment)
                .createSimpleBulletin(R.raw.contact_check, title, subtitle)
                .show()
        } catch (t: Throwable) {
            FileLog.e("MawOfficialChannel showRoleBulletin", t)
        }
    }

    /** Milliseconds left until the running-cats animation is allowed again (0 if available now). */
    @JvmStatic
    @JvmOverloads
    fun catsCooldownRemainingMs(nowMs: Long = System.currentTimeMillis()): Long {
        val p = prefs() ?: return 0L
        val last = p.getLong(KEY_CATS_LAST_MS, 0L)
        if (last <= 0L || nowMs < last) return 0L
        return (CATS_COOLDOWN_MS - (nowMs - last)).coerceAtLeast(0L)
    }
}
