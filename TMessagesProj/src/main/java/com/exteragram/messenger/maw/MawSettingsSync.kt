package com.exteragram.messenger.maw

import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * 1:1 PC-compatible Settings Sync (Telegram/SourceFiles/extera/exd_settings_sync.cpp).
 *
 * Uses the exact same qz_base64_v1 wire format as Qt's qCompress(..., 9).toBase64():
 *   [4-byte big-endian uncompressed length] + [zlib deflate stream] -> Base64
 * The same chunk size (3000) and secret filtering, with Android device preferences kept local
 * so backups exported on PC MawGram restore 1:1 on Android MawGram and vice-versa!
 */
object MawSettingsSync {

    const val BOT_USERNAME = "MawGram_bot"
    const val COUNT_KEY = "exd_settings"
    const val CHUNK_PREFIX = "exd_settings_"
    const val UPDATED_KEY = "exd_settings_updated"
    const val ENCODING_KEY = "exd_settings_encoding"
    const val ENCODING_V1 = "qz_base64_v1"
    const val CHUNK_SIZE = 3000
    internal const val MAX_SYNC_BYTES = 8 * 1024 * 1024

    private val SECRET_PARTS = arrayOf("token", "secret", "password", "api_key", "apikey", "_key")

    // A downloaded preset must not weaken the installer or opt a device into storing message text.
    internal fun requiresLocalChoice(key: String): Boolean =
        key.startsWith("maw_guard_") || key == "ayu_edit_history" || key == "maw_document_preview" ||
            key == "maw_protect_screen" || key == "maw_share_other_account"

    @JvmStatic
    fun isLocalKey(key: String): Boolean {
        return requiresLocalChoice(key) ||
            key.startsWith("exd_sync_") ||
            key.startsWith("ws_proxy") ||
            key.startsWith("fast_start") ||
            key == "maw_installed_tag" ||
            key == "install_conf" ||
            key == "md3_intro_shown" ||
            key.startsWith("migrated_")
    }

    @JvmStatic
    fun isSecretKey(key: String): Boolean {
        val lower = key.lowercase()
        // These boolean flags describe features. None contains credentials.
        if (lower == "maw_secret_typing_hint" || lower == "exd_keyword_radar" || lower == "sbx_leak_tokens") return false
        return SECRET_PARTS.any { lower.contains(it) }
    }

    private fun presetsFile(): File? {
        val ctx = ApplicationLoader.applicationContext ?: return null
        return File(ctx.filesDir, "exd_presets.json")
    }

    @JvmStatic
    @Synchronized
    fun readPresets(): JSONObject {
        val f = presetsFile() ?: return JSONObject()
        return try {
            JSONObject(String(AtomicFile(f).readFully(), Charsets.UTF_8))
        } catch (_: java.io.FileNotFoundException) {
            JSONObject()
        } catch (e: Exception) {
            FileLog.e("MawSettingsSync readPresets error", e)
            JSONObject()
        }
    }

    @JvmStatic
    @Synchronized
    fun writePresets(obj: JSONObject) {
        persistPresets(obj)
    }

    @Synchronized
    internal fun persistPresets(obj: JSONObject): Boolean {
        val file = AtomicFile(presetsFile() ?: return false)
        var stream: java.io.FileOutputStream? = null
        try {
            val bytes = obj.toString().toByteArray(Charsets.UTF_8)
            stream = file.startWrite()
            stream.write(bytes)
            file.finishWrite(stream)
            return true
        } catch (e: Exception) {
            file.failWrite(stream)
            FileLog.e("MawSettingsSync writePresets error", e)
            return false
        }
    }

    @Synchronized
    internal fun storeImportedPresets(presets: JSONObject, replace: Boolean): Boolean {
        if (replace) return persistPresets(presets)
        val merged = readPresets()
        for (name in presets.keys()) merged.put(name, presets.optJSONObject(name))
        return persistPresets(merged)
    }

    /** A desktop import can contain its own presets. Apply the same exclusions to nested keys. */
    internal fun filteredPresets(source: JSONObject, includeSecrets: Boolean): JSONObject {
        val out = JSONObject()
        for (name in source.keys()) {
            val preset = source.optJSONObject(name) ?: continue
            val clean = JSONObject()
            for (key in preset.keys()) {
                if (!isLocalKey(key) && (includeSecrets || !isSecretKey(key))) {
                    clean.put(key, preset.opt(key))
                }
            }
            out.put(name, clean)
        }
        return out
    }

    @JvmStatic
    fun currentFilteredSettings(includeSecrets: Boolean): JSONObject {
        val raw = MawConfig.exportJsonObject()
        val out = JSONObject()
        val keys = raw.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!isLocalKey(k) && (includeSecrets || !isSecretKey(k))) {
                out.put(k, raw.opt(k))
            }
        }
        return out
    }

    /**
     * Exact Qt qCompress(bytes, 9).toBase64() encoder (4-byte BE length + zlib deflate -> Base64).
     */
    @JvmStatic
    fun encodeQzBase64V1(plainUtf8: ByteArray): String {
        val deflater = Deflater(9)
        try {
            deflater.setInput(plainUtf8)
            deflater.finish()
            val out = ByteArrayOutputStream(plainUtf8.size + 16)
            out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(plainUtf8.size).array())
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            deflater.end()
        }
    }

    /**
     * Exact Qt qUncompress(QByteArray::fromBase64(b64)) decoder.
     */
    @JvmStatic
    fun decodeQzBase64V1(encoded: String): ByteArray? {
        return try {
            if (encoded.length > MAX_SYNC_BYTES * 2) return null
            val raw = Base64.decode(encoded.trim(), Base64.DEFAULT)
            if (raw.size < 6) return null
            val expectedSize = ByteBuffer.wrap(raw, 0, 4).order(ByteOrder.BIG_ENDIAN).int
            if (expectedSize !in 0..MAX_SYNC_BYTES) return null
            val inflater = Inflater()
            try {
                inflater.setInput(raw, 4, raw.size - 4)
                val out = ByteArrayOutputStream(minOf(expectedSize, 8192))
                val buf = ByteArray(4096)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0 && !inflater.finished()) return null
                    if (out.size() + n > expectedSize) return null
                    if (n > 0) out.write(buf, 0, n)
                }
                if (out.size() != expectedSize) return null
                out.toByteArray()
            } finally {
                inflater.end()
            }
        } catch (e: Throwable) {
            FileLog.e("MawSettingsSync decodeQzBase64V1 error", e)
            null
        }
    }

    @JvmStatic
    fun exportSyncEnvelopeBase64(includeSecrets: Boolean = MawConfig.boolValue("exd_sync_keys")): String {
        val envelope = JSONObject()
            .put("v", 1)
            .put("settings", currentFilteredSettings(includeSecrets))
            .put("presets", filteredPresets(readPresets(), includeSecrets))
        return encodeQzBase64V1(envelope.toString().toByteArray(Charsets.UTF_8))
    }

    @JvmStatic
    fun importSyncEnvelope(encodedOrJson: String): Boolean {
        return MawConfigBackup.prepareImport(encodedOrJson, sync = true)?.applyToDevice() ?: false
    }

    @JvmStatic
    @Synchronized
    fun savePreset(name: String) {
        if (name.isBlank()) return
        val all = readPresets()
        all.put(name.trim(), currentFilteredSettings(false))
        writePresets(all)
    }

    @JvmStatic
    fun applyPreset(name: String): Boolean {
        val all = readPresets()
        val obj = all.optJSONObject(name) ?: return false
        val values = MawConfig.parseSettings(obj, portable = true)
        if (values.isEmpty()) return false
        MawConfig.applySettings(values, replace = false)
        MawGlass.notifyStyleChanged()
        return true
    }

    @JvmStatic
    @Synchronized
    fun deletePreset(name: String) {
        val all = readPresets()
        all.remove(name)
        writePresets(all)
    }

    @JvmStatic
    fun listPresets(): List<String> {
        val all = readPresets()
        val out = mutableListOf<String>()
        val it = all.keys()
        while (it.hasNext()) out.add(it.next())
        return out.sorted()
    }
}
