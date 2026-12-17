package com.exteragram.messenger.maw

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.exteragram.messenger.appicons.AppIconController
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities

/**
 * Switches the launcher icon to the MawGram logo with a red prohibition sign while an
 * account is banned on the MawGram platform, and restores the previously selected app
 * icon after the ban is lifted or the user logs out.
 *
 * Implemented as an [android.content.pm.ActivityInfo] alias (`com.mawwki.mawgram.BannedIcon`)
 * declared in the manifest with `android:enabled="false"`. While it is enabled every
 * regular app-icon alias from [AppIconController] is disabled, so the launcher shows
 * exactly one icon.
 */
object MawBannedIcon {
    private const val PREFS = "maw_banned_icon"
    private const val KEY_PREVIOUS = "previous_icon_id"
    private const val BANNED_COMPONENT = "com.mawwki.mawgram.BannedIcon"

    @JvmStatic
    fun isActive(context: Context? = ApplicationLoader.applicationContext): Boolean {
        if (context == null) return false
        return try {
            val state = context.packageManager.getComponentEnabledSetting(
                ComponentName(context.packageName, BANNED_COMPONENT)
            )
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } catch (_: Throwable) {
            false
        }
    }

    /** Idempotent; runs the package-manager work on the global background queue. */
    @JvmStatic
    fun setBanned(banned: Boolean) {
        try {
            val context = ApplicationLoader.applicationContext ?: return
            Utilities.globalQueue.postRunnable {
                try {
                    apply(context, banned)
                } catch (t: Throwable) {
                    FileLog.e("MawBannedIcon apply", t)
                }
            }
        } catch (t: Throwable) {
            FileLog.e("MawBannedIcon setBanned", t)
        }
    }

    private fun apply(context: Context, banned: Boolean) {
        val pm = context.packageManager
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bannedName = ComponentName(context.packageName, BANNED_COMPONENT)
        val all = AppIconController.getAllIcons()

        if (banned) {
            if (isActive(context)) return
            // Remember the icon the user had selected so we can restore it later.
            var previousId: String? = null
            for (icon in all) {
                if (AppIconController.isEnabled(icon)) {
                    previousId = icon.id
                    break
                }
            }
            if (previousId == null) previousId = AppIconController.getSelectedIcon().id
            prefs.edit().putString(KEY_PREVIOUS, previousId).apply()
            // Enable the banned alias first, then hide every regular icon alias.
            pm.setComponentEnabledSetting(
                bannedName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            for (icon in all) {
                pm.setComponentEnabledSetting(
                    icon.getComponentName(context),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        } else {
            if (!isActive(context)) return
            pm.setComponentEnabledSetting(
                bannedName,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
            val prevId = prefs.getString(KEY_PREVIOUS, null)
            val target = (if (prevId != null) AppIconController.findById(prevId) else null)
                ?: AppIconController.getDefaultIcon()
            prefs.edit().remove(KEY_PREVIOUS).apply()
            // Re-enables the chosen icon and disables all other regular aliases.
            AppIconController.setIcon(target)
        }
    }
}
