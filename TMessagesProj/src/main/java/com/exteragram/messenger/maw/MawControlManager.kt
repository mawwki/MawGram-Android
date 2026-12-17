package com.exteragram.messenger.maw

import android.os.Handler
import android.os.Looper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.ForegroundDetector
import org.telegram.ui.LaunchActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lifecycle glue for the second API server (MawGram Control).
 *
 * Polls only while the app is in the foreground, registers the device once per account and
 * handles only harmless whitelisted actions. Unknown or destructive server actions are
 * acknowledged as failed and never executed. Bans are shown once per ban id and do not
 * force-close the app: a compromised server must not be able to throw the user out.
 */
object MawControlManager {

    private const val POLL_INTERVAL_MS = 30_000L
    private const val MAX_REASON = 1000

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MawControlManager").apply { isDaemon = true }
    }
    private val polling = AtomicBoolean(false)
    private var attached = false
    private val pollRunnable = Runnable { runPoll() }

    private data class Account(val index: Int, val userId: Long)

    @JvmStatic
    fun attach() {
        if (attached) return
        attached = true
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                    schedule(1_500L)
                }

                override fun onBecameBackground() {
                    stop()
                }
            })
        } catch (t: Throwable) {
            FileLog.e("MawControlManager attach", t)
        }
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
            schedule(POLL_INTERVAL_MS)
            return
        }
        if (!polling.compareAndSet(false, true)) {
            schedule(POLL_INTERVAL_MS)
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
                AndroidUtilities.runOnUIThread { schedule(POLL_INTERVAL_MS) }
            }
        }
    }

    private fun pollAccount(account: Account) {
        var token = MawControlPrefs.deviceToken(account.index)
        var status = if (token.isEmpty()) {
            register(account, null) ?: return
        } else {
            MawControlApi.status(token)
        }
        if (status.code == 401 && token.isNotEmpty()) {
            // Docs: a lost/reissued device token is recovered by a fresh telemetry without it.
            MawControlPrefs.clearDeviceToken(account.index)
            status = register(account, null) ?: return
        }
        if (status.banned) {
            handleBan(account.index, status.ban)
            return
        }
        if (!status.ok) return
        for (action in status.actions) {
            handleAction(account, action)
        }
    }

    /** Registers the device and returns the first status check. Returns null when registration failed. */
    private fun register(account: Account, staleToken: String?): MawControlApi.StatusResponse? {
        val cfg = UserConfig.getInstance(account.index)
        val user = cfg.currentUser
        val userName = if (user == null) "" else listOf(user.first_name, user.last_name)
            .filter { !it.isNullOrEmpty() }
            .joinToString(" ")
        val response = MawControlApi.telemetry(
            account.userId,
            user?.username,
            userName,
            cfg.clientPhone,
            staleToken
        )
        if (response.code == 401 && !staleToken.isNullOrEmpty()) {
            MawControlPrefs.clearDeviceToken(account.index)
            return register(account, null)
        }
        if (!response.ok) return null
        val token = response.deviceToken ?: MawControlPrefs.deviceToken(account.index)
        if (token.isEmpty()) return null
        MawControlPrefs.setDeviceToken(account.index, token)
        if (response.banned) {
            handleBan(account.index, response.ban)
            return null
        }
        return MawControlApi.status(token)
    }

    private fun handleBan(accountIndex: Int, ban: MawControlApi.Ban?) {
        val ban = ban ?: return
        if (ban.id <= MawControlPrefs.lastBanId(accountIndex)) return
        val reason = MawControlApi.sanitizeText(ban.reason, MAX_REASON)
            .ifEmpty { "Работа MawGram заблокирована" }
        AndroidUtilities.runOnUIThread {
            val activity = LaunchActivity.instance ?: return@runOnUIThread
            if (activity.isFinishing || activity.isDestroyed) return@runOnUIThread
            try {
                val dialog = AlertDialog.Builder(activity)
                    .setTitle("MawGram")
                    .setMessage(reason)
                    .setPositiveButton("OK", null)
                    .show()
                dialog.setCanCancel(false)
                dialog.setCanceledOnTouchOutside(false)
                dialog.setOnDismissListener { MawControlPrefs.setLastBanId(accountIndex, ban.id.toLong()) }
            } catch (t: Throwable) {
                FileLog.e("MawControlManager ban dialog", t)
            }
        }
    }

    private fun handleAction(account: Account, action: MawControlApi.Action) {
        if (!action.supported) {
            submit { MawControlApi.ack(action.id, false) }
            return
        }
        when (action.name) {
            "show_notice" -> showText(action.id, action.message, "MawGram")
            "set_banner" -> showText(action.id, action.bannerText, "MawGram")
            "refresh_config" -> submit { MawControlApi.ack(action.id, true) }
            "request_telemetry" -> submit {
                val ok = try {
                    val cfg = UserConfig.getInstance(account.index)
                    val user = cfg.currentUser
                    val userName = if (user == null) "" else listOf(user.first_name, user.last_name)
                        .filter { !it.isNullOrEmpty() }
                        .joinToString(" ")
                    val response = MawControlApi.telemetry(
                        account.userId,
                        user?.username,
                        userName,
                        cfg.clientPhone,
                        MawControlPrefs.deviceToken(account.index)
                    )
                    if (response.ok) {
                        val token = response.deviceToken ?: MawControlPrefs.deviceToken(account.index)
                        if (token.isNotEmpty()) MawControlPrefs.setDeviceToken(account.index, token)
                        if (response.banned) handleBan(account.index, response.ban)
                    }
                    response.ok
                } catch (t: Throwable) {
                    FileLog.e("MawControlManager telemetry action", t)
                    false
                }
                MawControlApi.ack(action.id, ok)
            }
            else -> submit { MawControlApi.ack(action.id, false) }
        }
    }

    private fun showText(actionId: Int, text: String, title: String) {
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
            submit { MawControlApi.ack(actionId, shown, shown) }
        }
    }
}
