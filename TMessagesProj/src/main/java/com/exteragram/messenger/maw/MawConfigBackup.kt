package com.exteragram.messenger.maw

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.ui.Components.ForegroundDetector
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saving and restoring MawGram configs ("сохранение конфигов").
 *
 * The live config is already written to `mawgram_config.json` by [MawConfig] (debounced after every change).
 * This object adds the missing pieces:
 *  - an explicit flush when the app goes to the background (so a pending 1 s debounce is never lost);
 *  - full snapshots of the config + presets in `filesDir/maw_configs/` (kept as a small rolling history);
 *  - export/import of the snapshot text (plain JSON envelope or the PC-compatible qz_base64_v1 string);
 *  - sharing a snapshot file through the app's FileProvider.
 *
 * Snapshot envelope:
 *   { "format": "mawgram-backup", "version": 1, "created": <millis>, "app": "<version>",
 *     "settings": { ...all config keys... }, "presets": { ...exd_presets.json... } }
 */
object MawConfigBackup {

    const val FORMAT = "mawgram-backup"
    const val VERSION = 1

    private const val DIR_NAME = "maw_configs"
    private const val FILE_PREFIX = "mawgram_backup_"
    private const val FILE_SUFFIX = ".json"
    const val MAX_BACKUPS = 10
    const val MAX_IMPORT_BYTES = 2 * 1024 * 1024

    @Volatile private var attached = false

    // ---------------------------------------------------------------- files

    private fun backupDir(): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        val dir = File(ctx.filesDir, DIR_NAME)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
        return dir
    }

    @JvmStatic
    fun listBackups(): List<File> {
        val dir = backupDir() ?: return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_SUFFIX) }
        return (files ?: emptyArray<File>()).sortedByDescending { it.lastModified() }
    }

    @JvmStatic
    fun latestBackup(): File? = listBackups().firstOrNull()

    @JvmStatic
    fun deleteBackup(file: File): Boolean {
        return try {
            file.delete()
        } catch (_: Throwable) {
            false
        }
    }

    // ---------------------------------------------------------------- snapshot content

    /**
     * Builds the snapshot envelope for the current config + presets.
     * Device-local keys (ws_proxy*, fast_start*, maw_installed_tag, exd_sync_* ...) are excluded for the same reason
     * [MawSettingsSync] excludes them from PC sync: they describe this device/runtime, not user preferences.
     * Secrets are deliberately excluded: a snapshot can be shared to any app.
     */
    @JvmStatic
    fun exportEnvelope(): JSONObject {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("created", System.currentTimeMillis())
        root.put("app", BuildConfig.VERSION_NAME)
        root.put("settings", MawSettingsSync.currentFilteredSettings(false))
        root.put("presets", MawSettingsSync.filteredPresets(MawSettingsSync.readPresets(), false))
        return root
    }

    @JvmStatic
    fun exportText(pretty: Boolean = true): String {
        val env = exportEnvelope()
        return if (pretty) env.toString(2) else env.toString()
    }

    /**
     * Writes a new snapshot into `filesDir/maw_configs/` and prunes the oldest ones beyond [MAX_BACKUPS].
     * Flushes the config first so the snapshot contains the very latest values.
     */
    @JvmStatic
    @Synchronized
    fun createBackup(): File? {
        val dir = backupDir() ?: return null
        try {
            if (!MawConfig.saveBlocking()) return null
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            var file = File(dir, "$FILE_PREFIX$stamp$FILE_SUFFIX")
            var suffix = 0
            while (file.exists()) {
                suffix++
                file = File(dir, "${FILE_PREFIX}${stamp}_$suffix$FILE_SUFFIX")
            }
            if (!writeSnapshot(file)) return null
            pruneOld(dir)
            return file
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: createBackup failed", e)
            return null
        }
    }

    private fun writeSnapshot(file: File): Boolean {
        val bytes = exportText(pretty = true).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_IMPORT_BYTES) return false
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
        return true
    }

    private fun pruneOld(dir: File) {
        try {
            val all = dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(FILE_SUFFIX) }
                ?.sortedByDescending { it.lastModified() } ?: return
            for (i in MAX_BACKUPS until all.size) {
                all[i].delete()
            }
        } catch (_: Throwable) {
        }
    }

    /** Restores a snapshot file. Returns true when the snapshot was applied. */
    @JvmStatic
    fun restore(file: File): Boolean = prepareRestore(file)?.applyToDevice() ?: false

    internal fun prepareRestore(file: File): PreparedImport? {
        if (!file.isFile || file.length() > MAX_IMPORT_BYTES) return null
        return try {
            prepareImport(file.readText(Charsets.UTF_8), replace = true)
        } catch (e: Exception) {
            FileLog.e("MawConfigBackup: restore failed", e)
            null
        }
    }

    @JvmStatic
    fun restoreLatest(): Boolean = latestBackup()?.let { restore(it) } ?: false

    /**
     * Imports a snapshot text. Accepts:
     *  - the snapshot envelope `{ "format": "mawgram-backup", "settings": {...}, "presets": {...} }`,
     *  - the PC sync envelope `{ "v": 1, "settings": {...} }`,
     *  - a plain config JSON `{ "key": value, ... }`,
     *  - or a qz_base64_v1 string (the format used by PC MawGram sync).
     *
     * Unknown keys are ignored by [MawConfig.importJsonObject], types are coerced to the defaults' types.
     */
    @JvmStatic
    @JvmOverloads
    fun importText(text: String, replace: Boolean = false): Boolean =
        prepareImport(text, replace)?.applyToDevice() ?: false

    internal class PreparedImport(
        private val settings: Map<String, Any>, private val replace: Boolean, private val sync: Boolean
    ) {
        fun applyToDevice(): Boolean {
            MawConfig.applySettings(settings, replace)
            if (sync) MawConfig.setInt("exd_sync_date", (System.currentTimeMillis() / 1000L).toInt())
            MawConfig.saveAsync()
            MawGlass.notifyStyleChanged()
            return true
        }
    }

    /** Decode and validate the entire transfer before resetting any preference. Runs on the IO queue. */
    internal fun prepareImport(text: String, replace: Boolean = false, sync: Boolean = false): PreparedImport? {
        val limit = if (sync) MawSettingsSync.MAX_SYNC_BYTES else MAX_IMPORT_BYTES
        if (text.length > limit * 2) return null
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val jsonText = if (trimmed.startsWith("{")) {
            if (trimmed.toByteArray(Charsets.UTF_8).size > limit) return null
            trimmed
        } else {
            val decoded = MawSettingsSync.decodeQzBase64V1(trimmed) ?: return null
            if (decoded.size > limit) return null
            String(decoded, Charsets.UTF_8)
        }
        return try {
            val root = JSONObject(jsonText)
            if (root.has("settings") && root.optJSONObject("settings") == null) return null
            val snapshot = root.optString("format") == FORMAT
            if (snapshot && (!root.has("settings") || root.optInt("version", VERSION) != VERSION)) return null
            val settings = root.optJSONObject("settings") ?: root
            // Explicit PC transfers may carry credentials. A local backup cannot overwrite them.
            val values = MawConfig.parseSettings(settings, portable = true).let { parsed ->
                if (snapshot || replace) parsed.filterKeys { !MawSettingsSync.isSecretKey(it) } else parsed
            }
            val defaults = snapshot && settings.length() == 0
            val presets = root.optJSONObject("presets")
            if (root.has("presets") && presets == null) return null
            if (presets != null && presets.keys().asSequence().any { it.isBlank() || presets.optJSONObject(it) == null }) return null
            if (values.isEmpty() && !defaults && (presets == null || presets.length() == 0)) return null
            if (presets != null && (presets.length() > 0 || (replace && snapshot))) {
                val safe = MawSettingsSync.filteredPresets(presets, !snapshot && !replace)
                if (!MawSettingsSync.storeImportedPresets(safe, replace && snapshot)) return null
            }
            PreparedImport(values, replace && (values.isNotEmpty() || defaults), sync)
        } catch (e: Exception) {
            FileLog.e("MawConfigBackup: import failed", e)
            null
        }
    }

    @JvmStatic
    fun importFromUri(context: Context, uri: Uri): Boolean =
        prepareFromUri(context, uri)?.applyToDevice() ?: false

    internal fun prepareFromUri(context: Context, uri: Uri): PreparedImport? {
        return try {
            val text = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_IMPORT_BYTES) return@use null
                    out.write(buf, 0, read)
                }
                out.toByteArray().toString(Charsets.UTF_8)
            } ?: return null
            prepareImport(text)
        } catch (e: Exception) {
            FileLog.e("MawConfigBackup: importFromUri failed", e)
            null
        }
    }

    // ---------------------------------------------------------------- sharing

    internal fun prepareShare(): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        return try {
            val dir = File(ctx.cacheDir, "maw_configs")
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
            val file = File(dir, "MawGram-config-${System.currentTimeMillis()}.json")
            if (writeSnapshot(file)) file else null
        } catch (e: Exception) {
            FileLog.e("MawConfigBackup: shareCurrent failed", e)
            null
        }
    }

    @JvmStatic
    fun shareCurrent(activity: Activity): File? = prepareShare()?.takeIf { shareBackup(activity, it) }

    @JvmStatic
    fun shareBackup(activity: Activity, file: File): Boolean {
        val ctx = activity.applicationContext ?: return false
        return try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.provider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(intent, "Поделиться резервной копией"))
            true
        } catch (e: Throwable) {
            FileLog.e("MawConfigBackup: shareBackup failed", e)
            false
        }
    }

    // ---------------------------------------------------------------- background flush

    /**
     * Called once from [ApplicationLoader]. Flushes the config to disk whenever the app goes to the background,
     * so the 1 s debounce in [MawConfig] cannot lose a change if the process is killed right after.
     */
    @JvmStatic
    fun attach() {
        if (attached) return
        try {
            val detector = ForegroundDetector.getInstance() ?: return
            detector.addListener(object : ForegroundDetector.Listener {
                override fun onBecameForeground() {
                }

                override fun onBecameBackground() {
                    try {
                        MawConfig.saveAsync()
                    } catch (t: Throwable) {
                        FileLog.e("MawConfigBackup: flush on background failed", t)
                    }
                }
            })
            attached = true
        } catch (t: Throwable) {
            FileLog.e("MawConfigBackup: cannot attach foreground listener", t)
        }
    }
}
