package com.exteragram.messenger.maw

import android.os.Handler
import android.os.Looper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.ForegroundDetector
import org.telegram.ui.LaunchActivity
import java.util.concurrent.atomic.AtomicBoolean

/**
 * App-lifecycle glue for MawGift: moderation polling while the app is in the foreground,
 * and explicit user-triggered issue/ban/unban actions. All network work goes through
 * [MawGiftApi] (proxy-only, fail-closed) on a background executor.
 */
object MawGiftManager {

    private const val POLL_INTERVAL_MS = 30_000L

    private val handler = Handler(Looper.getMainLooper())
    private val polling = AtomicBoolean(false)
    private var attached = false

    private val pollRunnable = Runnable { runPoll() }

    @JvmStatic
    fun attach() {
        if (attached) return
        attached = true
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                    schedule(800L)
                }

                override fun onBecameBackground() {
                    stop()
                }
            })
        } catch (t: Throwable) {
            FileLog.e("MawGiftManager attach", t)
        }
    }

    private fun schedule(delayMs: Long) {
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, delayMs.coerceAtLeast(0L))
    }

    private fun stop() {
        handler.removeCallbacks(pollRunnable)
    }

    private fun runPoll() {
        if (!MawGiftApi.isNetworkEnabled()) {
            schedule(POLL_INTERVAL_MS)
            return
        }
        if (!polling.compareAndSet(false, true)) {
            schedule(POLL_INTERVAL_MS)
            return
        }
        val uids = ArrayList<Long>()
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            try {
                val cfg = UserConfig.getInstance(i)
                if (cfg != null && cfg.isClientActivated) {
                    val uid = cfg.clientUserId
                    if (uid in 1L..9_999_999_999_999L && !uids.contains(uid)) uids.add(uid)
                }
            } catch (_: Throwable) {
            }
        }
        MawGiftStore.submit {
            try {
                for (uid in uids) {
                    val resp = MawGiftApi.fetchModeration(uid, MawGiftStore.moderationEtag(uid))
                    if (resp.code == 304) continue
                    if (resp.ok) {
                        MawGiftStore.setModerationEtag(uid, resp.etag)
                        val mod = resp.moderation ?: continue
                        if (mod.banned && mod.revision != MawGiftPrefs.lastModerationRevision(uid)) {
                            AndroidUtilities.runOnUIThread {
                                if (showBannedNotice(mod.notice)) {
                                    MawGiftPrefs.setLastModerationRevision(uid, mod.revision)
                                }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                FileLog.e("MawGiftManager poll failed", t)
            } finally {
                polling.set(false)
                AndroidUtilities.runOnUIThread { schedule(POLL_INTERVAL_MS) }
            }
        }
    }

    private fun showBannedNotice(notice: String?): Boolean {
        val activity = LaunchActivity.instance ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false
        val text = MawGiftApi.sanitizeText(notice.orEmpty(), MawGiftApi.MAX_NOTICE_LENGTH)
            .ifEmpty { "вы были забанены в нашем клиенте" }
        return try {
            AlertDialog.Builder(activity)
                .setTitle("MawGram")
                .setMessage(text)
                .setPositiveButton("OK", null)
                .show()
            true
        } catch (t: Throwable) {
            FileLog.e("MawGiftManager show notice failed", t)
            false
        }
    }

    @JvmStatic
    fun issueGift(
        issuerId: Long,
        recipientId: Long,
        tier: String,
        message: String,
        callback: (Boolean, String?) -> Unit
    ) {
        MawGiftStore.submit {
            val resp = MawGiftApi.issueGift(issuerId, recipientId, tier, message)
            if (resp.existingGift != null) {
                MawGiftStore.putGift(UserConfig.selectedAccount, resp.existingGift!!)
                AndroidUtilities.runOnUIThread { callback(true, "Подарок уже выдан пользователю") }
            } else if ((resp.code == 200 || resp.code == 201) && resp.gift != null) {
                MawGiftStore.putGift(UserConfig.selectedAccount, resp.gift!!)
                AndroidUtilities.runOnUIThread { callback(true, null) }
            } else {
                val err = resp.errorCode ?: resp.errorMessage ?: "http_${resp.code}"
                AndroidUtilities.runOnUIThread { callback(false, err) }
            }
        }
    }

    @JvmStatic
    fun moderate(
        issuerId: Long,
        userId: Long,
        ban: Boolean,
        reason: String,
        callback: (Boolean, String?) -> Unit
    ) {
        MawGiftStore.submit {
            val resp = MawGiftApi.moderate(issuerId, userId, ban, reason)
            if (resp.ok && resp.moderation != null) {
                AndroidUtilities.runOnUIThread { callback(true, null) }
            } else {
                val err = resp.error ?: "http_${resp.code}"
                AndroidUtilities.runOnUIThread { callback(false, err) }
            }
        }
    }

    @JvmStatic
    fun checkCapabilities(userId: Long, callback: (MawGiftApi.Capabilities?, String?) -> Unit) {
        MawGiftStore.submit {
            val resp = MawGiftApi.fetchCapabilities(userId)
            AndroidUtilities.runOnUIThread { callback(resp.capabilities, resp.error) }
        }
    }
}
