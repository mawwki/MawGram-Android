package com.exteragram.messenger.maw

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.ForegroundDetector
import org.telegram.ui.LaunchActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lifecycle glue for the second API server (MawGram Control).
 *
 * Auth: the server issues a per-phone client key via /v1/auth/register. On every app start
 * each logged-in Telegram account performs /v1/auth/login with its stored key; a 401
 * (no/unknown key) triggers register, a 403 means the account is banned on the MawGram
 * platform and shows a non-dismissible bottom-sheet ban screen (appeal once or logout).
 *
 * Polling: every 5 minutes while the app is open (and immediately on app start) and every
 * 5 minutes in the background, so a ban reaches the client without waiting for a relaunch
 * while keeping traffic minimal. Only harmless whitelisted actions are executed; unknown
 * or destructive ones are acked as failed.
 */
object MawControlManager {

    private const val POLL_INTERVAL_MS = 5 * 60 * 1000L
    private const val PERIODIC_CHECK_MS = 5 * 60 * 1000L

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MawControlManager").apply { isDaemon = true }
    }
    private val polling = AtomicBoolean(false)
    private var attached = false
    private val pollRunnable = Runnable { runPoll() }

    @Volatile
    private var inForeground = false

    private val periodicRunnable: Runnable = Runnable {
        handler.postDelayed(periodicRunnable, PERIODIC_CHECK_MS)
        // In the foreground the regular poll loop already runs every POLL_INTERVAL_MS.
        if (!inForeground) runPoll()
    }

    /** Accounts already logged in during the current foreground session. */
    private val sessionLoggedIn = ConcurrentHashMap.newKeySet<Int>()

    /** Currently shown ban sheet state (UI thread only). */
    private var banDialog: MawBanDialog? = null
    private var banDialogAccount = -1

    /** Last ban state detected by any poll (foreground or background). */
    private var pendingBanAccount = -1
    private var pendingBan: MawControlApi.Ban? = null
    private var pendingBanAppealed = false
    private var pendingBanAppealStatus: String? = null

    /** Accounts currently banned (any panel); the banned launcher icon is shown while non-empty. */
    private val bannedAccounts = ConcurrentHashMap.newKeySet<Int>()

    /** Retries for showing the ban sheet when the activity window is not ready yet. */
    private var banDialogRetries = 0
    private val banRetryRunnable = Runnable {
        val acc = pendingBanAccount
        if (acc != -1 && inForeground) {
            showBanDialog(acc, pendingBan, pendingBanAppealed, pendingBanAppealStatus)
        }
    }

    private data class Account(val index: Int, val userId: Long)

    @JvmStatic
    fun attach() {
        if (attached) return
        attached = true
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                    inForeground = true
                    // Every app start performs login with the stored per-phone key.
                    sessionLoggedIn.clear()
                    if (pendingBanAccount != -1) {
                        showBanDialog(
                            pendingBanAccount,
                            pendingBan,
                            pendingBanAppealed,
                            pendingBanAppealStatus
                        )
                    }
                    schedule(1_500L)
                }

                override fun onBecameBackground() {
                    inForeground = false
                    stop()
                }
            })
        } catch (t: Throwable) {
            FileLog.e("MawControlManager attach", t)
        }
        // Background refresh every 10 minutes: a new ban is picked up without relaunch.
        handler.postDelayed(periodicRunnable, PERIODIC_CHECK_MS)
    }

    fun submit(task: () -> Unit) {
        executor.execute {
            try {
                task()
            } catch (t: Throwable) {
                FileLog.e("MawControlManager task", t)
            }
        }
    }

    private fun schedule(delayMs: Long) {
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, delayMs.coerceAtLeast(0L))
    }

    private fun stop() {
        handler.removeCallbacks(pollRunnable)
    }

    private fun activeAccounts(): List<Account> {
        val result = ArrayList<Account>()
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            try {
                val cfg = UserConfig.getInstance(i)
                if (cfg != null && cfg.isClientActivated) {
                    val uid = cfg.clientUserId
                    if (uid in 1L..9_999_999_999_999L) result.add(Account(i, uid))
                }
            } catch (_: Throwable) {
            }
        }
        return result
    }

    private fun runPoll() {
        if (!MawControlApi.isNetworkEnabled()) {
            if (inForeground) schedule(POLL_INTERVAL_MS)
            return
        }
        if (!polling.compareAndSet(false, true)) {
            if (inForeground) schedule(POLL_INTERVAL_MS)
            return
        }
        submit {
            try {
                for (account in activeAccounts()) {
                    try {
                        pollAccount(account)
                    } catch (t: Throwable) {
                        FileLog.e("MawControlManager poll account", t)
                    }
                }
            } finally {
                polling.set(false)
                AndroidUtilities.runOnUIThread {
                    if (inForeground) schedule(POLL_INTERVAL_MS)
                }
            }
        }
    }

    private fun userNameOf(account: Account): String {
        val user = UserConfig.getInstance(account.index).currentUser ?: return ""
        return listOf(user.first_name, user.last_name)
            .filter { !it.isNullOrEmpty() }
            .joinToString(" ")
    }

    private fun pollAccount(account: Account) {
        val cfg = UserConfig.getInstance(account.index)
        val user = cfg.currentUser
        val userName = userNameOf(account)
        val username = user?.username
        val phone = cfg.clientPhone
        val deviceId = MawControlPrefs.deviceId()
        if (deviceId.isEmpty()) return

        var key = MawControlPrefs.clientKey(account.index)
        var token = MawControlPrefs.deviceToken(account.index)

        if (!sessionLoggedIn.contains(account.index) || key.isEmpty() || token.isEmpty()) {
            // 1) Login with the stored per-phone key (empty key -> 401 from server).
            val login = MawControlApi.login(
                key, deviceId, account.userId, username, userName, phone
            )
            if (login.code == 403) {
                showBanDialog(account.index, login.ban, login.appealSubmitted, login.appealStatus)
                return
            }
            if (login.code == 401) {
                // 2) No/unknown key -> register (the only call allowed without a key).
                MawControlPrefs.clearClientKey(account.index)
                MawControlPrefs.clearDeviceToken(account.index)
                val reg = MawControlApi.register(
                    deviceId, account.userId, username, userName, phone
                )
                if (reg.code == 403) {
                    showBanDialog(account.index, reg.ban, reg.appealSubmitted, reg.appealStatus)
                    return
                }
                val newKey = reg.clientKey
                val newToken = reg.deviceToken
                if (!reg.ok || newKey.isNullOrEmpty() || newToken.isNullOrEmpty()) return
                MawControlPrefs.setClientKey(account.index, newKey)
                MawControlPrefs.setDeviceToken(account.index, newToken)
                key = newKey
                token = newToken
                sessionLoggedIn.add(account.index)
            } else if (login.ok) {
                val newToken = login.deviceToken
                if (!newToken.isNullOrEmpty()) {
                    MawControlPrefs.setDeviceToken(account.index, newToken)
                    token = newToken
                }
                sessionLoggedIn.add(account.index)
                if (login.banned) {
                    showBanDialog(account.index, login.ban, login.appealSubmitted, login.appealStatus)
                    return
                }
            } else {
                return
            }
        }

        val status = MawControlApi.status(key, token)
        if (status.code == 401) {
            // Key or device token was revoked/rotated: re-run login/register next cycle.
            sessionLoggedIn.remove(account.index)
            MawControlPrefs.clearDeviceToken(account.index)
            return
        }
        if (status.banned) {
            showBanDialog(account.index, status.ban, status.appealSubmitted, status.appealStatus)
            return
        }
        if (!status.ok) return

        dismissBanDialog(account.index)
        for (action in status.actions) {
            handleAction(account, key, token, action)
        }
    }

    private fun handleAction(account: Account, key: String, token: String, action: MawControlApi.Action) {
        if (!action.supported) {
            submit { MawControlApi.ack(key, token, action.id, false) }
            return
        }
        when (action.name) {
            "show_notice" -> showText(key, token, action.id, action.message, "MawGram")
            "set_banner" -> showText(key, token, action.id, action.bannerText, "MawGram")
            "refresh_config" -> submit { MawControlApi.ack(key, token, action.id, true) }
            "request_telemetry" -> submit {
                val ok = try {
                    val cfg = UserConfig.getInstance(account.index)
                    val user = cfg.currentUser
                    val userName = userNameOf(account)
                    val response = MawControlApi.login(
                        key,
                        MawControlPrefs.deviceId(),
                        account.userId,
                        user?.username,
                        userName,
                        cfg.clientPhone
                    )
                    if (response.ok) {
                        val newToken = response.deviceToken
                        if (!newToken.isNullOrEmpty()) {
                            MawControlPrefs.setDeviceToken(account.index, newToken)
                        }
                        if (response.banned) {
                            showBanDialog(
                                account.index,
                                response.ban,
                                response.appealSubmitted,
                                response.appealStatus
                            )
                        }
                    }
                    response.ok
                } catch (t: Throwable) {
                    FileLog.e("MawControlManager telemetry action", t)
                    false
                }
                MawControlApi.ack(key, token, action.id, ok)
            }
            else -> submit { MawControlApi.ack(key, token, action.id, false) }
        }
    }

    private fun showText(key: String, token: String, actionId: Int, text: String, title: String) {
        AndroidUtilities.runOnUIThread {
            var shown = false
            try {
                val activity = LaunchActivity.instance
                if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                    AlertDialog.Builder(activity)
                        .setTitle(title)
                        .setMessage(text)
                        .setPositiveButton("OK", null)
                        .show()
                    shown = true
                }
            } catch (t: Throwable) {
                FileLog.e("MawControlManager notice", t)
            }
            submit { MawControlApi.ack(key, token, actionId, shown, shown) }
        }
    }

    // --- Non-dismissible bottom-sheet ban screen: appeal (once per ban) or logout ---

    private fun updateBannedIcon(accountIndex: Int, banned: Boolean) {
        if (banned) {
            bannedAccounts.add(accountIndex)
        } else {
            bannedAccounts.remove(accountIndex)
        }
        MawBannedIcon.setBanned(bannedAccounts.isNotEmpty())
    }

    private fun showBanDialog(
        accountIndex: Int,
        ban: MawControlApi.Ban?,
        appealSubmitted: Boolean,
        appealStatus: String? = null
    ) {
        // Any ban (second API or first API/MawGift) switches the launcher icon.
        updateBannedIcon(accountIndex, true)
        AndroidUtilities.runOnUIThread {
            val sameBan = pendingBan?.id == ban?.id && pendingBanAccount == accountIndex
            pendingBanAccount = accountIndex
            pendingBan = ban
            pendingBanAppealed = if (sameBan) (pendingBanAppealed || appealSubmitted) else appealSubmitted
            pendingBanAppealStatus = if (sameBan && appealStatus == null) {
                pendingBanAppealStatus
            } else {
                appealStatus
            }

            if (!inForeground) return@runOnUIThread
            val activity = LaunchActivity.instance
            if (activity == null || activity.isFinishing || activity.isDestroyed) {
                scheduleBanRetry()
                return@runOnUIThread
            }

            val existing = banDialog
            if (existing != null && existing.isShowing() && banDialogAccount == accountIndex) {
                existing.update(ban, pendingBanAppealed, pendingBanAppealStatus)
                banDialogRetries = 0
                return@runOnUIThread
            }
            try {
                existing?.dismiss()
            } catch (_: Throwable) {
            }
            try {
                val dialog = MawBanDialog(
                    activity,
                    onAppeal = { showAppealInput(accountIndex) },
                    onLogout = { logoutAccount(accountIndex) }
                )
                dialog.update(ban, pendingBanAppealed, pendingBanAppealStatus)
                if (dialog.show()) {
                    banDialog = dialog
                    banDialogAccount = accountIndex
                    banDialogRetries = 0
                } else {
                    scheduleBanRetry()
                }
            } catch (t: Throwable) {
                FileLog.e("MawControlManager ban dialog", t)
                scheduleBanRetry()
            }
        }
    }

    private fun scheduleBanRetry() {
        if (banDialogRetries >= 30) return
        banDialogRetries++
        handler.removeCallbacks(banRetryRunnable)
        handler.postDelayed(banRetryRunnable, 700L)
    }

    private fun dismissBanDialog(accountIndex: Int) {
        updateBannedIcon(accountIndex, false)
        AndroidUtilities.runOnUIThread {
            if (pendingBanAccount == accountIndex) {
                pendingBanAccount = -1
                pendingBan = null
                pendingBanAppealed = false
                pendingBanAppealStatus = null
                handler.removeCallbacks(banRetryRunnable)
                banDialogRetries = 0
            }
            if (banDialogAccount == accountIndex) {
                try {
                    banDialog?.dismiss()
                } catch (_: Throwable) {
                }
                banDialog = null
                banDialogAccount = -1
            }
        }
    }

    private fun showAppealInput(accountIndex: Int) {
        try {
            val activity = LaunchActivity.instance ?: return
            if (activity.isFinishing || activity.isDestroyed) return
            MawAppealDialog(activity) { text -> submitAppeal(accountIndex, text) }.show()
        } catch (t: Throwable) {
            FileLog.e("MawControlManager appeal dialog", t)
        }
    }

    private fun submitAppeal(accountIndex: Int, message: String) {
        submit {
            val cfg = UserConfig.getInstance(accountIndex)
            val accountId = cfg.clientUserId
            val user = cfg.currentUser
            val key = MawControlPrefs.clientKey(accountIndex)
            val phone = cfg.clientPhone
            val response = MawControlApi.appeal(
                key, accountId, phone, message, user?.username
            )
            AndroidUtilities.runOnUIThread {
                val activity = LaunchActivity.instance
                when {
                    response.ok -> {
                        pendingBanAppealed = true
                        pendingBanAppealStatus = "new"
                        banDialog?.setAppealState(true, "new")
                        if (activity != null) {
                            Toast.makeText(activity, "Апелляция отправлена", Toast.LENGTH_SHORT).show()
                        }
                    }
                    response.alreadySubmitted -> {
                        pendingBanAppealed = true
                        banDialog?.setAppealState(true)
                        if (activity != null) {
                            Toast.makeText(activity, "Апелляция уже отправлена", Toast.LENGTH_SHORT).show()
                        }
                    }
                    response.notAllowed -> {
                        banDialog?.setNotAppealable()
                        if (activity != null) {
                            Toast.makeText(activity, "На этот бан нельзя подать апелляцию", Toast.LENGTH_SHORT).show()
                        }
                    }
                    else -> {
                        if (activity != null) {
                            Toast.makeText(activity, "Не удалось отправить апелляцию. Попробуйте позже.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private fun logoutAccount(accountIndex: Int) {
        MawControlPrefs.clearClientKey(accountIndex)
        MawControlPrefs.clearDeviceToken(accountIndex)
        sessionLoggedIn.remove(accountIndex)
        dismissBanDialog(accountIndex)
        AndroidUtilities.runOnUIThread {
            try {
                MessagesController.getInstance(accountIndex).performLogout(2)
            } catch (t: Throwable) {
                FileLog.e("MawControlManager logout", t)
            }
        }
    }
}
