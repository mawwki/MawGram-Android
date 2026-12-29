package com.exteragram.messenger.maw

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import org.json.JSONArray
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.ForegroundDetector
import org.telegram.ui.LaunchActivity
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 1:1 port of MawGram GitHub Releases Updater (extera_update.cpp + exd_update_box.cpp).
 * Queries https://api.github.com/repos/mawwki/MawGram/releases, verifies SHA-256 checksums,
 * downloads APK with live progress, and installs via Android PackageInstaller.
 */
object MawUpdater {

    private const val RELEASES_API = "https://api.github.com/repos/mawwki/MawGram-Android/releases"
    /** Release tag baked into this build (gradle.properties MAW_RELEASE_TAG); "" in legacy builds. */
    private val bakedTag: String
        get() = BuildConfig.MAW_RELEASE_TAG.trim()

    data class ReleaseInfo(
        val tag: String,
        val notes: String,
        val apkUrl: String?,
        val sha256Url: String?,
        val expectedSha256: String?,
        val prerelease: Boolean,
        val newer: Boolean
    )

    /**
     * The version installed on this device: the tag baked into the APK (or the newer of it and the tag saved
     * by a previous in-app update). Comparing against a baked tag means a fresh install from a GitHub APK
     * already knows its own release and is never offered the very same version again.
     */
    @JvmStatic
    fun currentTag(): String {
        val saved = MawConfig.stringValue("maw_installed_tag").trim()
        val baked = bakedTag
        if (saved.isEmpty()) return baked
        if (baked.isEmpty()) return saved
        return if (isNewerTag(baked, saved)) baked else saved
    }

    @JvmStatic
    fun checkNow(onResult: (ReleaseInfo?, String?) -> Unit) {
        Utilities.globalQueue.postRunnable {
            try {
                val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "MawGram-Android/${BuildConfig.VERSION_NAME}")
                }
                if (conn.responseCode != 200) {
                    val code = conn.responseCode
                    conn.disconnect()
                    AndroidUtilities.runOnUIThread { onResult(null, "HTTP $code") }
                    return@postRunnable
                }
                val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                conn.disconnect()

                val allowBeta = MawConfig.boolValue("exd_update_beta")
                val releases = JSONArray(body)
                var picked: ReleaseInfo? = null
                for (i in 0 until releases.length()) {
                    val rel = releases.optJSONObject(i) ?: continue
                    if (rel.optBoolean("draft")) continue
                    val pre = rel.optBoolean("prerelease")
                    if (pre && !allowBeta) continue

                    val tag = rel.optString("tag_name").trim()
                    if (tag.isEmpty()) continue
                    val notes = formatNotes(rel.optString("body"))
                    var apkUrl: String? = null
                    var shaUrl: String? = null
                    val assets = rel.optJSONArray("assets")
                    if (assets != null) {
                        for (j in 0 until assets.length()) {
                            val a = assets.optJSONObject(j) ?: continue
                            val name = a.optString("name").lowercase()
                            val url = a.optString("browser_download_url")
                            if (name.endsWith(".apk")) {
                                if (apkUrl == null || name.contains("arm64") || name.contains("mawgram")) {
                                    apkUrl = url
                                }
                            } else if (name.endsWith(".sha256") || name.contains("sha256")) {
                                shaUrl = url
                            }
                        }
                    }
                    val newer = isNewerThanInstalled(tag, rel.optString("published_at"))
                    picked = ReleaseInfo(tag, notes, apkUrl, shaUrl, null, pre, newer)
                    break
                }
                AndroidUtilities.runOnUIThread { onResult(picked, null) }
            } catch (e: Throwable) {
                FileLog.e("MawUpdater check error", e)
                AndroidUtilities.runOnUIThread { onResult(null, e.message ?: "Network error") }
            }
        }
    }

    // ---------------------------------------------------------------- automatic update

    /** How often a foreground launch is allowed to ask GitHub for the latest release. */
    private const val AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    @Volatile private var autoAttached = false
    @Volatile private var autoCheckRunning = false
    @Volatile private var lastAutoCheckAt = 0L

    private val autoHandler = Handler(Looper.getMainLooper())
    private val autoCheckRunnable = Runnable { runAutoCheck() }

    /** True when the user has not switched automatic GitHub updates off (config key `auto_update`, default on). */
    @JvmStatic
    fun isAutoUpdateEnabled(): Boolean = MawConfig.intValue("auto_update") != 0

    @JvmStatic
    fun setAutoUpdateEnabled(enabled: Boolean) {
        MawConfig.setInt("auto_update", if (enabled) 1 else 0)
    }

    /** The tag the user chose to skip for automatic prompts (config key `exd_update_skip`). */
    @JvmStatic
    fun skippedTag(): String = MawConfig.stringValue("exd_update_skip").trim()

    @JvmStatic
    fun skipTag(tag: String) {
        MawConfig.setString("exd_update_skip", tag.trim())
    }

    @JvmStatic
    fun clearSkippedTag() {
        MawConfig.setString("exd_update_skip", "")
    }

    /**
     * Called once from [ApplicationLoader] after [MawConfig] is loaded. Whenever the app comes to the foreground
     * the updater checks GitHub Releases (at most once per [AUTO_CHECK_INTERVAL_MS]) and, if a newer version is
     * published and not skipped, shows the update prompt.
     */
    @JvmStatic
    fun attach() {
        if (autoAttached) return
        autoAttached = true
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                    scheduleAutoCheck(delayMs = 2500L)
                }

                override fun onBecameBackground() {
                }
            })
        } catch (t: Throwable) {
            FileLog.e("MawUpdater: cannot attach foreground listener", t)
        }
    }

    /** Schedules an automatic check; debounced and skipped entirely when auto-update is off. */
    @JvmStatic
    @JvmOverloads
    fun scheduleAutoCheck(delayMs: Long = 0L) {
        if (!isAutoUpdateEnabled()) return
        autoHandler.removeCallbacks(autoCheckRunnable)
        autoHandler.postDelayed(autoCheckRunnable, delayMs.coerceAtLeast(0L))
    }

    /**
     * Runs a forced check and, when a newer release is found, shows the automatic update prompt. Used both by the
     * foreground trigger and by tests/manual calls. `fromUser` = true shows "up to date"/errors as well.
     */
    @JvmStatic
    @JvmOverloads
    fun runAutoCheck(fromUser: Boolean = false) {
        if (!fromUser && !isAutoUpdateEnabled()) return
        if (autoCheckRunning) return
        val now = System.currentTimeMillis()
        if (!fromUser && now - lastAutoCheckAt < AUTO_CHECK_INTERVAL_MS) return
        autoCheckRunning = true
        lastAutoCheckAt = now
        checkNow { rel, err ->
            autoCheckRunning = false
            val activity = LaunchActivity.instance
            if (activity == null || activity.isFinishing || activity.isDestroyed) {
                // The foreground event can arrive before LaunchActivity exists; allow the next attempt right away
                lastAutoCheckAt = 0L
                if (fromUser && err != null) {
                    FileLog.e("MawUpdater auto check error: $err")
                }
                return@checkNow
            }
            if (rel == null) {
                if (fromUser) {
                    AlertDialog.Builder(activity)
                        .setTitle("Обновления MawGram")
                        .setMessage("Ошибка проверки: ${err ?: "нет ответа"}")
                        .setPositiveButton("OK", null)
                        .show()
                }
                return@checkNow
            }
            if (!rel.newer) {
                if (fromUser) showCurrentVersion(activity, rel, false)
                return@checkNow
            }
            val skip = skippedTag()
            if (!fromUser && skip.isNotEmpty() && skip.equals(rel.tag, ignoreCase = true)) {
                return@checkNow
            }
            showAutoUpdateDialog(activity, rel)
        }
    }

    /** The dialog shown when an automatic check finds a newer release. */
    @JvmStatic
    fun showAutoUpdateDialog(activity: Activity, rel: ReleaseInfo) {
        val existing = ActivityDialogHolder.current
        if (existing != null && existing.isShowing) return
        val builder = AlertDialog.Builder(activity)
            .setTitle("Доступно обновление ${rel.tag}")
            .setMessage(rel.notes.ifEmpty { "Новая версия MawGram ${rel.tag} уже опубликована на GitHub." })
            .setNegativeButton("Позже", null)
        if (rel.apkUrl != null) {
            builder.setPositiveButton("Скачать и установить") { _, _ ->
                startDownloadAndInstall(activity, rel)
            }
            builder.setNeutralButton("Не предлагать эту версию") { _, _ ->
                skipTag(rel.tag)
            }
        } else {
            builder.setNeutralButton("Не предлагать эту версию") { _, _ ->
                skipTag(rel.tag)
            }
        }
        val dialog = builder.create()
        ActivityDialogHolder.current = dialog
        dialog.setOnDismissListener(object : android.content.DialogInterface.OnDismissListener {
            override fun onDismiss(d: android.content.DialogInterface?) {
                ActivityDialogHolder.current = null
            }
        })
        dialog.show()
    }

    private object ActivityDialogHolder {
        @Volatile var current: AlertDialog? = null
    }

    /** Downloads the APK with progress, verifies its SHA-256 and hands it to [installApk]. */
    @JvmStatic
    fun startDownloadAndInstall(activity: Activity, rel: ReleaseInfo) {
        val prog = AlertDialog.Builder(activity)
            .setTitle("Загрузка ${rel.tag}")
            .setMessage("0%")
            .create()
        prog.setCancelable(false)
        prog.show()
        downloadAndVerify(rel, { p ->
            try {
                prog.setMessage("Загрузка: ${(p * 100).toInt()}% (с проверкой SHA-256)")
            } catch (_: Throwable) {
            }
        }) { file, dlErr ->
            try { prog.dismiss() } catch (_: Throwable) {}
            if (file != null) {
                installApk(activity, file)
            } else {
                AlertDialog.Builder(activity)
                    .setTitle("Ошибка обновления")
                    .setMessage(dlErr ?: "Не удалось скачать APK")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    @JvmStatic
    fun downloadAndVerify(
        release: ReleaseInfo,
        onProgress: (Float) -> Unit,
        onDone: (File?, String?) -> Unit
    ) {
        val url = release.apkUrl
        if (url.isNullOrEmpty()) {
            AndroidUtilities.runOnUIThread { onDone(null, "В релизе нет APK-файла") }
            return
        }
        Utilities.globalQueue.postRunnable {
            try {
                var expectedHash = release.expectedSha256?.lowercase()?.trim()
                if (expectedHash.isNullOrEmpty() && !release.sha256Url.isNullOrEmpty()) {
                    try {
                        val c = URL(release.sha256Url).openConnection() as HttpURLConnection
                        c.connectTimeout = 10_000
                        c.readTimeout = 10_000
                        if (c.responseCode == 200) {
                            val txt = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                            val match = Regex("""\b[0-9a-fA-F]{64}\b""").find(txt)
                            expectedHash = match?.value?.lowercase()
                        }
                        c.disconnect()
                    } catch (_: Throwable) {
                    }
                }

                val ctx = ApplicationLoader.applicationContext
                val dir = File(ctx.cacheDir, "maw_updates").apply { mkdirs() }
                val outFile = File(dir, "MawGram-${release.tag}.apk")
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                val digest = MessageDigest.getInstance("SHA-256")
                var readTotal = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            readTotal += n
                            val pct = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            AndroidUtilities.runOnUIThread { onProgress(pct) }
                        }
                    }
                }
                conn.disconnect()

                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (expectedHash.isNullOrEmpty()) {
                    // never install an APK we cannot verify: a release without a checksum must not reach PackageInstaller
                    outFile.delete()
                    AndroidUtilities.runOnUIThread { onDone(null, "В релизе нет SHA-256, установка отменена") }
                    return@postRunnable
                }
                if (actualHash != expectedHash) {
                    outFile.delete()
                    AndroidUtilities.runOnUIThread { onDone(null, "Ошибка проверки SHA-256!") }
                    return@postRunnable
                }
                AndroidUtilities.runOnUIThread { onDone(outFile, null) }
            } catch (e: Throwable) {
                FileLog.e("MawUpdater download error", e)
                AndroidUtilities.runOnUIThread { onDone(null, e.message ?: "Download failed") }
            }
        }
    }

    @JvmStatic
    fun installApk(activity: Activity, apkFile: File) {
        Utilities.globalQueue.postRunnable {
            try {
                val installer = activity.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    session.openWrite(apkFile.name, 0, apkFile.length()).use { out ->
                        FileInputStream(apkFile).use { input ->
                            input.copyTo(out, 64 * 1024)
                        }
                        session.fsync(out)
                    }
                    val intent = Intent(activity, activity.javaClass).setAction("com.mawwki.mawgram.INSTALL_RESULT")
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    val pending = PendingIntent.getActivity(activity, sessionId, intent, flags)
                    session.commit(pending.intentSender)
                }
            } catch (e: Throwable) {
                FileLog.e("MawUpdater installApk error", e)
            }
        }
    }

    /** Only a completed, explicit check with no newer release gets the in-app sticker. */
    private fun showCurrentVersion(activity: Activity, rel: ReleaseInfo, withNotes: Boolean) {
        if (rel.newer || activity.isFinishing || activity.isDestroyed) return
        val picture = ImageView(activity).apply {
            setImageResource(R.drawable.maw_update_dog)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = LocaleController.getString(R.string.MawUpdateDog)
            isSoundEffectsEnabled = false
            setOnClickListener { MawDogSound.play() }
        }
        val status = LocaleController.formatString(R.string.MawUpdateCurrent, rel.tag)
        val notes = if (withNotes) rel.notes.trim() else ""
        AlertDialog.Builder(activity)
            .setTitle(if (notes.isEmpty()) LocaleController.getString(R.string.MawUpdateCheckTitle) else status)
            .setMessage(notes.ifEmpty { status })
            .setView(picture, 156)
            .setPositiveButton(LocaleController.getString(R.string.MawUpdateClose), null)
            .show()
    }

    @JvmStatic
    fun showUpdateDialog(activity: Activity) {
        val checking = AlertDialog.Builder(activity)
            .setTitle("Обновления MawGram")
            .setMessage("Проверяем GitHub Releases (${currentTag()})...")
            .create()
        checking.show()

        checkNow { rel, err ->
            try { checking.dismiss() } catch (_: Throwable) {}
            if (activity.isFinishing || activity.isDestroyed) return@checkNow
            if (err != null || rel == null) {
                AlertDialog.Builder(activity)
                    .setTitle("Обновления MawGram")
                    .setMessage(if (err != null) "Ошибка проверки: $err" else "Релизы не найдены")
                    .setPositiveButton("OK", null)
                    .show()
                return@checkNow
            }
            if (!rel.newer) {
                showCurrentVersion(activity, rel, true)
                return@checkNow
            }
            val title = "Доступно обновление ${rel.tag}"
            val builder = AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(rel.notes.ifEmpty { "Обновление MawGram ${rel.tag}" })
                .setNegativeButton("Закрыть", null)
            // never offer to install the release that is already running
            if (rel.apkUrl != null) {
                builder.setPositiveButton("Скачать и установить") { _, _ ->
                    startDownloadAndInstall(activity, rel)
                }
            }
            builder.show()
        }
    }

    private fun isNewerTag(remote: String, local: String): Boolean {
        val r = remote.trimStart('v', 'V').split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val l = local.trimStart('v', 'V').split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val len = maxOf(r.size, l.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    /**
     * Decides whether a release is newer than what is installed.
     *
     * When the app was updated through this updater, `maw_installed_tag` holds the tag that was installed and a
     * plain tag comparison is exact. A fresh install from a GitHub APK has no saved tag, so the tag would fall back
     * to the v1.0.0 default and the latest release would look "newer" even when it is the very build that is
     * running. In that case the release publish time is compared with the APK install time instead: a release
     * published before this APK was installed is not an update.
     */
    private fun isNewerThanInstalled(tag: String, publishedAt: String): Boolean {
        val local = currentTag()
        if (local.isNotEmpty()) return isNewerTag(tag, local)
        // legacy fallback for builds without a baked tag: compare the release publish time with install time
        val published = parseGithubTime(publishedAt)
        val installedAt = installedAtMs()
        if (published > 0L && installedAt > 0L) return published > installedAt
        return false
    }

    private fun parseGithubTime(iso: String): Long {
        if (iso.isEmpty()) return 0L
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            fmt.parse(iso)?.time ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun installedAtMs(): Long {
        return try {
            val ctx = ApplicationLoader.applicationContext ?: return 0L
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
        } catch (_: Throwable) {
            0L
        }
    }

    private fun formatNotes(markdown: String): String {
        return markdown.lines()
            .map { line ->
                var t = line.trim().replace("**", "").replace("__", "")
                while (t.startsWith("#")) t = t.substring(1)
                t = t.trim()
                if (t.startsWith("- ") || t.startsWith("* ")) "• " + t.substring(2).trim() else t
            }
            .joinToString("\n")
            .trim()
    }
}
