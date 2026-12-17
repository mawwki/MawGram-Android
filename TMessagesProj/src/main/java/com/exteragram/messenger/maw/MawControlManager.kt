package com.exteragram.messenger.maw

import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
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
 * platform and shows a non-dismissible dialog offering only uninstall or a one-time appeal.
 *
 * Polls only while the app is in the foreground and handles only harmless whitelisted
 * actions. Unknown or destructive server actions are acknowledged as failed and never
 * executed. A compromised server must not be able to throw the user out.
 */
object MawControlManager {

    private const val POLL_INTERVAL_MS = 30_000L
    private const val MAX_REASON = 1000
    private const val MAX_APPEAL_TEXT = 2000

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MawControlManager").apply { isDaemon = true }
    }
    private val polling = AtomicBoolean(false)
    private var attached = false
    private val pollRunnable = Runnable { runPoll() }

    /** Accounts already logged in during the current foreground session. */
    private val sessionLoggedIn = ConcurrentHashMap.newKeySet<Int>()

    /** Currently shown ban dialog state (UI thread only). */
    private var banDialog: AlertDialog? = null
    private var banDialogAccount = -1
    private var banDialogAppealed = false
    private var banDialogReason = ""

    private data class Account(val index: Int, val userId: Long)

    @JvmStatic
    fun attach() {
        if (attached) return
        attached = true
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                    // Every app start performs login with the stored per-phone key.
                    sessionLoggedIn.clear()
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
                showBanDialog(account.index, login.ban, login.appealSubmitted)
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
                    showBanDialog(account.index, reg.ban, reg.appealSubmitted)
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
                    showBanDialog(account.index, login.ban, login.appealSubmitted)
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
            showBanDialog(account.index, status.ban, status.appealSubmitted)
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
                            showBanDialog(account.index, response.ban, response.appealSubmitted)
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

    // --- Non-dismissible ban dialog: only "uninstall" or a one-time appeal ---

    private fun banMessage(reason: String, appealSubmitted: Boolean): String {
        val sb = StringBuilder("Аккаунт заблокирован на платформе MawGram")
        if (reason.isNotEmpty()) {
            sb.append("\n\nПричина: ").append(reason)
        }
        if (appealSubmitted) {
            sb.append("\n\nАпелляция уже отправлена. Ожидайте решения администрации.")
        } else {
            sb.append("\n\nВы можете удалить приложение или подать апелляцию (только один раз).")
        }
        return sb.toString()
    }

    private fun showBanDialog(accountIndex: Int, ban: MawControlApi.Ban?, appealSubmitted: Boolean) {
        AndroidUtilities.runOnUIThread {
            try {
                val activity = LaunchActivity.instance
                if (activity == null || activity.isFinishing || activity.isDestroyed) return@runOnUIThread

                val existing = banDialog
                val reason = MawControlApi.sanitizeText(ban?.reason.orEmpty(), MAX_REASON)
                if (existing != null && existing.isShowing && banDialogAccount == accountIndex) {
                    banDialogAppealed = banDialogAppealed || appealSubmitted
                    if (reason.isNotEmpty()) banDialogReason = reason
                    existing.setMessage(banMessage(banDialogReason, banDialogAppealed))
                    val neg = existing.getButton(DialogInterface.BUTTON_NEGATIVE) as? TextView
                    if (neg != null && banDialogAppealed) {
                        neg.text = "Апелляция отправлена"
                        neg.isEnabled = false
                    }
                    return@runOnUIThread
                }

                if (existing != null && existing.isShowing) {
                    try {
                        existing.dismiss()
                    } catch (_: Throwable) {
                    }
                }

                banDialogAccount = accountIndex
                banDialogAppealed = appealSubmitted
                banDialogReason = reason
                val dialog = AlertDialog.Builder(activity)
                    .setTitle("MawGram")
                    .setMessage(banMessage(banDialogReason, appealSubmitted))
                    .setPositiveButton("Удалить", null)
                    .setNegativeButton(
                        if (appealSubmitted) "Апелляция отправлена" else "Подать апелляцию",
                        null
                    )
                    .show()
                dialog.setCancelable(false)
                dialog.setCanCancel(false)
                dialog.setCanceledOnTouchOutside(false)
                dialog.setOnKeyListener { _, keyCode, _ -> keyCode == KeyEvent.KEYCODE_BACK }
                (dialog.getButton(DialogInterface.BUTTON_POSITIVE) as? TextView)?.setOnClickListener {
                    try {
                        val intent = Intent(
                            Intent.ACTION_DELETE,
                            Uri.parse("package:" + activity.packageName)
                        )
                        activity.startActivity(intent)
                    } catch (t: Throwable) {
                        FileLog.e("MawControlManager uninstall", t)
                    }
                }
                val negButton = dialog.getButton(DialogInterface.BUTTON_NEGATIVE) as? TextView
                negButton?.isEnabled = !appealSubmitted
                negButton?.setOnClickListener {
                    if (!banDialogAppealed) {
                        showAppealInput(accountIndex)
                    }
                }
                banDialog = dialog
            } catch (t: Throwable) {
                FileLog.e("MawControlManager ban dialog", t)
            }
        }
    }

    private fun dismissBanDialog(accountIndex: Int) {
        AndroidUtilities.runOnUIThread {
            if (banDialogAccount != accountIndex) return@runOnUIThread
            try {
                banDialog?.dismiss()
            } catch (_: Throwable) {
            }
            banDialog = null
            banDialogAccount = -1
            banDialogAppealed = false
            banDialogReason = ""
        }
    }

    private fun showAppealInput(accountIndex: Int) {
        try {
            val activity = LaunchActivity.instance ?: return
            if (activity.isFinishing || activity.isDestroyed) return
            val input = EditText(activity)
            input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            input.maxLines = 6
            input.hint = "Опишите ситуацию"
            AlertDialog.Builder(activity)
                .setTitle("Апелляция")
                .setMessage("Опишите, почему бан нужно снять. Апелляцию можно отправить только один раз.")
                .setView(input)
                .setPositiveButton("Отправить") { dialog, _ ->
                    val text = MawControlApi.sanitizeText(input.text?.toString().orEmpty(), MAX_APPEAL_TEXT)
                    if (text.isEmpty()) {
                        Toast.makeText(activity, "Введите текст апелляции", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    submitAppeal(accountIndex, text)
                }
                .setNegativeButton("Отмена", null)
                .show()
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
                        banDialogAppealed = true
                        try {
                            banDialog?.setMessage(
                                banMessage(banDialogReason, true)
                            )
                            val neg = banDialog?.getButton(DialogInterface.BUTTON_NEGATIVE) as? TextView
                            neg?.text = "Апелляция отправлена"
                            neg?.isEnabled = false
                        } catch (t: Throwable) {
                            FileLog.e("MawControlManager appeal update", t)
                        }
                        if (activity != null) {
                            Toast.makeText(activity, "Апелляция отправлена", Toast.LENGTH_SHORT).show()
                        }
                    }
                    response.alreadySubmitted -> {
                        banDialogAppealed = true
                        try {
                            banDialog?.setMessage(banMessage(banDialogReason, true))
                            val neg = banDialog?.getButton(DialogInterface.BUTTON_NEGATIVE) as? TextView
                            neg?.text = "Апелляция отправлена"
                            neg?.isEnabled = false
                        } catch (t: Throwable) {
                            FileLog.e("MawControlManager appeal update", t)
                        }
                        if (activity != null) {
                            Toast.makeText(activity, "Апелляция уже отправлена", Toast.LENGTH_SHORT).show()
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
}
