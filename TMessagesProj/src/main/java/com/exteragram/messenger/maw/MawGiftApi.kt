package com.exteragram.messenger.maw

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * MawGift API v1 client.
 *
 * Security model: the server is trusted, but every response is still treated as untrusted data —
 * strict schema validation, whitelisted values, bounded sizes and no execution of anything that
 * comes from the network. Networking is fail-closed: without a configured proxy no connection is
 * ever opened, and there is no fallback to a direct connection.
 */
object MawGiftApi {

    const val MAX_JSON_BYTES = 256 * 1024
    const val MAX_ERROR_BYTES = 16 * 1024
    const val MAX_IMAGE_BYTES = 6 * 1024 * 1024
    const val MAX_IMAGE_DIM = 2048
    const val MAX_MESSAGE_LENGTH = 200
    const val MAX_NOTICE_LENGTH = 500

    private val TIERS = setOf("silver", "gold", "diamond")
    private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")
    private val CONTROL_CHARS = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

    data class Tier(
        val id: String,
        val order: Int,
        val nameRu: String,
        val nameEn: String,
        val accent: String,
        val accentSoft: String,
        val assetKey: String,
        val assetUrl: String
    )

    data class Gift(
        val number: Int,
        val recipientId: Long,
        val issuerId: Long,
        val tier: String,
        val message: String,
        val issuedAt: Long,
        val status: String,
        val revision: Int
    )

    data class Moderation(
        val userId: Long,
        val banned: Boolean,
        val status: String,
        val reason: String,
        val revision: Int,
        val notice: String,
        val changed: Boolean = false
    )

    data class Capabilities(
        val userId: Long,
        val canIssue: Boolean,
        val canRevoke: Boolean,
        val tiers: List<String>,
        val messageMaxLength: Int
    )

    data class JsonResponse(
        val code: Int,
        val body: String?,
        val etag: String?,
        val error: String?
    ) {
        val ok: Boolean get() = code in 200..299
    }

    data class TiersResponse(val code: Int, val tiers: List<Tier>?, val etag: String?, val error: String?) {
        val ok: Boolean get() = code in 200..299
    }
    data class GiftResponse(val code: Int, val gift: Gift?, val etag: String?, val error: String?) {
        val ok: Boolean get() = code in 200..299
    }
    data class ModerationResponse(val code: Int, val moderation: Moderation?, val etag: String?, val error: String?) {
        val ok: Boolean get() = code in 200..299
    }
    data class CapabilitiesResponse(val code: Int, val capabilities: Capabilities?, val error: String?) {
        val ok: Boolean get() = code in 200..299
    }
    data class IssueResponse(
        val code: Int,
        val gift: Gift?,
        val errorCode: String?,
        val errorMessage: String?,
        val existingGift: Gift? = null
    )
    data class AssetResponse(val code: Int, val bytes: ByteArray?, val etag: String?, val contentType: String?, val error: String?) {
        val ok: Boolean get() = code in 200..299
    }

    // --- Configuration / fail-closed checks ---

    fun baseUrl(): String = BuildConfig.MAWGIFT_BASE_URL.trim().trimEnd('/')

    fun baseHost(): String? = try {
        val u = URL(baseUrl())
        if (!u.protocol.equals("https", ignoreCase = true)) null else u.host?.lowercase(Locale.US)
    } catch (_: Throwable) {
        null
    }

    /** The committed placeholder (example.com) never receives traffic. */
    fun isPlaceholderHost(host: String?): Boolean {
        if (host.isNullOrEmpty()) return true
        val h = host.lowercase(Locale.US)
        return h == "example.com" || h.endsWith(".example.com") || h == "example.org" || h == "example.net"
    }

    /** True only when a valid proxy is configured and the base URL is a real HTTPS endpoint. */
    @JvmStatic
    fun isNetworkEnabled(): Boolean {
        if (BuildConfig.MAWGIFT_DISABLED) return false
        if (!MawGiftPrefs.isProxyConfigured()) return false
        val host = baseHost() ?: return false
        return !isPlaceholderHost(host)
    }

    /** Validates any remote URL coming from the server: HTTPS, same host as the API, no credentials. */
    fun validateRemoteUrl(urlStr: String?): URL? {
        if (urlStr == null) return null
        val s = urlStr.trim()
        if (s.isEmpty() || s.length > 512) return null
        return try {
            val u = URL(s)
            if (!u.protocol.equals("https", ignoreCase = true)) return null
            val host = u.host?.lowercase(Locale.US) ?: return null
            val allowed = baseHost() ?: return null
            if (host != allowed) return null
            if (u.userInfo != null) return null
            if (u.port != -1 && u.port != 443 && u.port != URL(baseUrl()).port) return null
            if (u.path.isNullOrEmpty()) return null
            u
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildClient(): OkHttpClient? {
        if (!isNetworkEnabled()) return null
        val host = MawGiftPrefs.proxyHost()
        val port = MawGiftPrefs.proxyPort()
        if (host.isEmpty() || port !in 1..65535) return null
        return try {
            val type = if (MawGiftPrefs.proxyType() == MawGiftPrefs.PROXY_TYPE_SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
            val proxy = Proxy(type, InetSocketAddress(host, port))
            val builder = OkHttpClient.Builder()
                .proxy(proxy)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
            val user = MawGiftPrefs.proxyUser()
            val pass = MawGiftPrefs.proxyPass()
            if (type == Proxy.Type.HTTP && user.isNotEmpty()) {
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) {
                        null
                    } else {
                        response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(user, pass))
                            .build()
                    }
                }
            }
            builder.build()
        } catch (t: Throwable) {
            FileLog.e("MawGiftApi: cannot build proxy client", t)
            null
        }
    }

    private fun readLimited(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val r = stream.read(buf)
            if (r < 0) break
            total += r
            if (total > maxBytes) return null
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun execute(
        method: String,
        url: URL,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = MAX_JSON_BYTES
    ): JsonResponse {
        val client = buildClient() ?: return JsonResponse(-2, null, null, "disabled")
        var response: okhttp3.Response? = null
        try {
            val builder = Request.Builder().url(url)
            for ((k, v) in headers) builder.header(k, v)
            if (method == "GET") {
                builder.get()
            } else {
                val jsonType = "application/json; charset=utf-8".toMediaType()
                builder.method(method, (body ?: "{}").toRequestBody(jsonType))
            }
            val call = client.newCall(builder.build())
            response = call.execute()
            val code = response.code
            val etag = response.header("ETag")
            if (code in 300..399) {
                // Never follow redirects automatically: they could point outside the validated host.
                return JsonResponse(code, null, etag, "redirect_blocked")
            }
            val respBody = response.body
            val stream = respBody.byteStream()
            val limit = if (code in 200..299) maxBytes else MAX_ERROR_BYTES
            val bytes = stream.use { readLimited(it, limit) }
                ?: return JsonResponse(code, null, etag, "response_too_large")
            val text = try {
                bytes.toString(Charsets.UTF_8)
            } catch (_: Throwable) {
                ""
            }
            return JsonResponse(code, text, etag, null)
        } catch (t: Throwable) {
            // Do not log URLs/bodies/tokens — only the failure class.
            FileLog.e("MawGiftApi: request failed (${t.javaClass.simpleName})")
            return JsonResponse(-1, null, null, "network")
        } finally {
            try {
                response?.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun apiUrl(path: String): URL? {
        if (!isNetworkEnabled()) return null
        return validateRemoteUrl(baseUrl() + path)
    }

    private fun parseErrorCode(body: String?): String {
        if (body.isNullOrBlank()) return "http_error"
        return try {
            val obj = JSONObject(body)
            val err = obj.optJSONObject("error")
            val code = err?.optString("code", "")?.trim().orEmpty()
            if (code.length in 1..64 && code.all { it.isLetterOrDigit() || it == '_' || it == '-' }) code else "http_error"
        } catch (_: Throwable) {
            "http_error"
        }
    }

    private fun parseErrorMessage(body: String?): String {
        if (body.isNullOrBlank()) return ""
        return try {
            val obj = JSONObject(body)
            val msg = obj.optString("message", "").trim()
            if (msg.isEmpty()) obj.optJSONObject("error")?.optString("message", "")?.trim().orEmpty() else msg
        } catch (_: Throwable) {
            ""
        }
    }

    // --- Strict parsers (whitelist fields, bounded values) ---

    fun parseTiersArray(arr: JSONArray?): List<Tier> {
        if (arr == null) return emptyList()
        val result = ArrayList<Tier>()
        val seen = HashSet<String>()
        val n = arr.length().coerceAtMost(16)
        for (i in 0 until n) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim().lowercase(Locale.US)
            if (id !in TIERS || !seen.add(id)) continue
            val order = o.optInt("order", -1)
            if (order < 0 || order > 1000) continue
            val name = o.optJSONObject("name")
            val ru = sanitizeText(name?.optString("ru", "").orEmpty(), 80)
            val en = sanitizeText(name?.optString("en", "").orEmpty(), 80)
            val colors = o.optJSONObject("colors")
            val accent = colors?.optString("accent", "").orEmpty().trim()
            val accentSoft = colors?.optString("accent_soft", "").orEmpty().trim()
            if (!HEX_COLOR.matches(accent) || !HEX_COLOR.matches(accentSoft)) continue
            val assetKey = sanitizeText(o.optString("asset_key", "").orEmpty(), 64)
            val rawAssetUrl = o.optString("asset_url", "").orEmpty()
            val assetUrl = if (validateRemoteUrl(rawAssetUrl) != null) rawAssetUrl.trim() else ""
            result.add(Tier(id, order, ru, en, accent, accentSoft, assetKey, assetUrl))
        }
        result.sortBy { it.order }
        return result
    }

    fun parseTiersJson(json: String?): List<Tier> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val obj = JSONObject(json)
            parseTiersArray(obj.optJSONArray("tiers"))
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun parseGiftObject(o: JSONObject?): Gift? {
        o ?: return null
        val number = o.optInt("number", 0)
        val recipientId = o.optLong("recipient_id", 0L)
        val issuerId = o.optLong("issuer_id", 0L)
        val tier = o.optString("tier", "").trim().lowercase(Locale.US)
        val status = o.optString("status", "").trim().lowercase(Locale.US)
        val revision = o.optInt("revision", 0)
        val issuedAt = o.optLong("issued_at", 0L)
        if (number < 1 || recipientId !in 1L..9_999_999_999_999L || issuerId !in 1L..9_999_999_999_999L) return null
        if (tier !in TIERS || status != "active") return null
        if (revision < 0 || issuedAt < 0L) return null
        val message = sanitizeText(o.optString("message", "").orEmpty(), MAX_MESSAGE_LENGTH)
        return Gift(number, recipientId, issuerId, tier, message, issuedAt, status, revision)
    }

    fun giftToJson(g: Gift): String {
        return JSONObject().apply {
            put("number", g.number)
            put("recipient_id", g.recipientId)
            put("issuer_id", g.issuerId)
            put("tier", g.tier)
            put("message", g.message)
            put("issued_at", g.issuedAt)
            put("status", g.status)
            put("revision", g.revision)
        }.toString()
    }

    fun parseModeration(o: JSONObject?, expectedUserId: Long): Moderation? {
        o ?: return null
        val userId = o.optLong("user_id", 0L)
        if (userId != expectedUserId) return null
        val banned = o.optBoolean("banned", false)
        val status = o.optString("status", if (banned) "banned" else "active").trim().lowercase(Locale.US)
        val revision = o.optInt("revision", -1)
        if (revision < 0) return null
        val reason = sanitizeText(o.optString("reason", "").orEmpty(), MAX_MESSAGE_LENGTH)
        val notice = sanitizeText(o.optString("notice", "").orEmpty(), MAX_NOTICE_LENGTH)
        val normalizedStatus = if (banned) "banned" else "active"
        return Moderation(userId, banned, normalizedStatus, reason, revision, notice)
    }

    fun parseCapabilities(o: JSONObject?, expectedUserId: Long): Capabilities? {
        o ?: return null
        val userId = o.optLong("user_id", 0L)
        if (userId != expectedUserId) return null
        val canIssue = o.optBoolean("can_issue", false)
        val canRevoke = o.optBoolean("can_revoke", false)
        val tiers = ArrayList<String>()
        val arr = o.optJSONArray("tiers")
        if (arr != null) {
            for (i in 0 until arr.length().coerceAtMost(16)) {
                val t = arr.optString(i, "").trim().lowercase(Locale.US)
                if (t in TIERS && !tiers.contains(t)) tiers.add(t)
            }
        }
        val maxLen = o.optInt("message_max_length", MAX_MESSAGE_LENGTH).coerceIn(1, MAX_MESSAGE_LENGTH)
        return Capabilities(userId, canIssue, canRevoke, tiers, maxLen)
    }

    /** Strips control characters, trims and hard-caps length. Used for all server-provided text shown in UI. */
    fun sanitizeText(input: String, maxLen: Int): String {
        val cleaned = CONTROL_CHARS.replace(input, "").trim()
        return if (cleaned.length <= maxLen) cleaned else cleaned.substring(0, maxLen)
    }

    // --- Endpoints ---

    fun fetchTiers(etag: String? = null): TiersResponse {
        val url = apiUrl("/api/v1/tiers") ?: return TiersResponse(-2, null, null, "disabled")
        val headers = HashMap<String, String>()
        if (!etag.isNullOrEmpty()) headers["If-None-Match"] = etag
        val resp = execute("GET", url, headers = headers)
        if (resp.code == 304) return TiersResponse(304, null, etag, null)
        if (!resp.ok) return TiersResponse(resp.code, null, resp.etag, resp.error ?: parseErrorCode(resp.body))
        return try {
            val obj = JSONObject(resp.body ?: "")
            if (!obj.optBoolean("ok", false)) return TiersResponse(resp.code, null, resp.etag, parseErrorCode(resp.body))
            val tiers = parseTiersArray(obj.optJSONArray("tiers"))
            TiersResponse(resp.code, tiers, resp.etag, null)
        } catch (_: Throwable) {
            TiersResponse(resp.code, null, resp.etag, "bad_json")
        }
    }

    fun fetchGift(recipientId: Long, etag: String? = null): GiftResponse {
        if (recipientId !in 1L..9_999_999_999_999L) return GiftResponse(-3, null, null, "bad_id")
        val url = apiUrl("/api/v1/gifts/$recipientId") ?: return GiftResponse(-2, null, null, "disabled")
        val headers = HashMap<String, String>()
        if (!etag.isNullOrEmpty()) headers["If-None-Match"] = etag
        val resp = execute("GET", url, headers = headers)
        if (resp.code == 304) return GiftResponse(304, null, etag, null)
        if (!resp.ok) return GiftResponse(resp.code, null, resp.etag, resp.error ?: parseErrorCode(resp.body))
        return try {
            val obj = JSONObject(resp.body ?: "")
            if (!obj.optBoolean("ok", false)) return GiftResponse(resp.code, null, resp.etag, "api_error")
            if (obj.optLong("recipient_id", 0L) != recipientId) return GiftResponse(resp.code, null, resp.etag, "recipient_mismatch")
            val arr = obj.optJSONArray("gifts")
            var gift: Gift? = null
            if (arr != null) {
                for (i in 0 until arr.length().coerceAtMost(8)) {
                    val g = parseGiftObject(arr.optJSONObject(i))
                    if (g != null && g.recipientId == recipientId) {
                        gift = g
                        break
                    }
                }
            }
            GiftResponse(resp.code, gift, resp.etag, null)
        } catch (_: Throwable) {
            GiftResponse(resp.code, null, resp.etag, "bad_json")
        }
    }

    fun fetchModeration(userId: Long, etag: String? = null): ModerationResponse {
        if (userId !in 1L..9_999_999_999_999L) return ModerationResponse(-3, null, null, "bad_id")
        val url = apiUrl("/api/v1/moderation/$userId") ?: return ModerationResponse(-2, null, null, "disabled")
        val headers = HashMap<String, String>()
        if (!etag.isNullOrEmpty()) headers["If-None-Match"] = etag
        val resp = execute("GET", url, headers = headers)
        if (resp.code == 304) return ModerationResponse(304, null, etag, null)
        if (!resp.ok) return ModerationResponse(resp.code, null, resp.etag, resp.error ?: parseErrorCode(resp.body))
        return try {
            val obj = JSONObject(resp.body ?: "")
            if (!obj.optBoolean("ok", false)) return ModerationResponse(resp.code, null, resp.etag, "api_error")
            val mod = parseModeration(obj, userId) ?: return ModerationResponse(resp.code, null, resp.etag, "bad_payload")
            ModerationResponse(resp.code, mod, resp.etag ?: obj.optString("etag", "").takeIf { it.isNotEmpty() }, null)
        } catch (_: Throwable) {
            ModerationResponse(resp.code, null, resp.etag, "bad_json")
        }
    }

    fun fetchCapabilities(userId: Long): CapabilitiesResponse {
        if (userId !in 1L..9_999_999_999_999L) return CapabilitiesResponse(-3, null, "bad_id")
        val url = apiUrl("/api/v1/capabilities/$userId") ?: return CapabilitiesResponse(-2, null, "disabled")
        val resp = execute("GET", url)
        if (!resp.ok) return CapabilitiesResponse(resp.code, null, resp.error ?: parseErrorCode(resp.body))
        return try {
            val obj = JSONObject(resp.body ?: "")
            if (!obj.optBoolean("ok", false)) return CapabilitiesResponse(resp.code, null, "api_error")
            val caps = parseCapabilities(obj, userId) ?: return CapabilitiesResponse(resp.code, null, "bad_payload")
            CapabilitiesResponse(resp.code, caps, null)
        } catch (_: Throwable) {
            CapabilitiesResponse(resp.code, null, "bad_json")
        }
    }

    fun issueGift(issuerId: Long, recipientId: Long, tier: String, message: String): IssueResponse {
        if (issuerId !in 1L..9_999_999_999_999L || recipientId !in 1L..9_999_999_999_999L) {
            return IssueResponse(-3, null, "bad_id", "bad_id")
        }
        if (tier !in TIERS) return IssueResponse(-3, null, "validation_error", "bad_tier")
        val msg = message.trim()
        if (msg.length > MAX_MESSAGE_LENGTH) return IssueResponse(-3, null, "validation_error", "message_too_long")
        val token = MawGiftPrefs.token()
        if (token.isEmpty()) return IssueResponse(-4, null, "no_token", "no_token")
        val url = apiUrl("/api/v1/gifts/issue") ?: return IssueResponse(-2, null, "disabled", "disabled")
        val payload = JSONObject().apply {
            put("issuer_id", issuerId)
            put("recipient_id", recipientId)
            put("tier", tier)
            if (msg.isNotEmpty()) put("message", msg)
        }.toString()
        // The same request body must reuse the same key on every retry (API contract v1).
        val idempotencyKey = UUID.nameUUIDFromBytes(payload.toByteArray(Charsets.UTF_8)).toString()
        val headers = HashMap<String, String>()
        headers["X-MawGift-Token"] = token
        headers["Idempotency-Key"] = idempotencyKey
        val resp = execute("POST", url, payload, headers)
        if (!resp.ok) {
            val code = parseErrorCode(resp.body)
            val existing = if (code == "gift_already_exists") {
                try {
                    val err = JSONObject(resp.body ?: "").optJSONObject("error")
                    parseGiftObject(err?.optJSONObject("details")?.optJSONObject("gift"))
                } catch (_: Throwable) {
                    null
                }
            } else null
            return IssueResponse(resp.code, null, code, parseErrorMessage(resp.body), existing)
        }
        return try {
            val obj = JSONObject(resp.body ?: "")
            if (!obj.optBoolean("ok", false)) return IssueResponse(resp.code, null, parseErrorCode(resp.body), parseErrorMessage(resp.body))
            val gift = parseGiftObject(obj.optJSONObject("gift"))
            IssueResponse(resp.code, gift, if (gift == null) "bad_payload" else null, null)
        } catch (_: Throwable) {
            IssueResponse(resp.code, null, "bad_json", "bad_json")
        }
    }

    fun moderate(issuerId: Long, userId: Long, ban: Boolean, reason: String): ModerationResponse {
        if (issuerId !in 1L..9_999_999_999_999L || userId !in 1L..9_999_999_999_999L) {
            return ModerationResponse(-3, null, null, "bad_id")
        }
        val token = MawGiftPrefs.token()
        if (token.isEmpty()) return ModerationResponse(-4, null, null, "no_token")
        val action = if (ban) "ban" else "unban"
        val url = apiUrl("/api/v1/moderation/$userId/$action") ?: return ModerationResponse(-2, null, null, "disabled")
        val rawReason = reason.trim()
        if (rawReason.length > MAX_MESSAGE_LENGTH) {
            return ModerationResponse(-3, null, null, "validation_error")
        }
        val cleanReason = sanitizeText(rawReason, MAX_MESSAGE_LENGTH)
        val payload = JSONObject().apply {
            put("issuer_id", issuerId)
            if (ban && cleanReason.isNotEmpty()) put("reason", cleanReason)
        }.toString()
        val headers = HashMap<String, String>()
        headers["X-MawGift-Token"] = token
        val resp = execute("POST", url, payload, headers)
        if (!resp.ok) return ModerationResponse(resp.code, null, null, parseErrorCode(resp.body))
        return try {
            val obj = JSONObject(resp.body ?: "")
            if (!obj.optBoolean("ok", false)) return ModerationResponse(resp.code, null, null, parseErrorCode(resp.body))
            val mod = parseModeration(obj.optJSONObject("moderation"), userId)
                ?: return ModerationResponse(resp.code, null, null, "bad_payload")
            ModerationResponse(resp.code, mod.copy(changed = obj.optBoolean("changed", false)), null, null)
        } catch (_: Throwable) {
            ModerationResponse(resp.code, null, null, "bad_json")
        }
    }

    // --- Assets ---

    fun fetchAssetBytes(assetUrl: String, etag: String? = null): AssetResponse {
        val url = validateRemoteUrl(assetUrl) ?: return AssetResponse(-3, null, null, null, "bad_url")
        val client = buildClient() ?: return AssetResponse(-2, null, null, null, "disabled")
        var response: okhttp3.Response? = null
        try {
            val builder = Request.Builder().url(url).get()
            if (!etag.isNullOrEmpty()) builder.header("If-None-Match", etag)
            response = client.newCall(builder.build()).execute()
            val code = response.code
            if (code == 304) return AssetResponse(304, null, etag, null, null)
            if (code in 300..399) return AssetResponse(code, null, null, null, "redirect_blocked")
            if (code !in 200..299) return AssetResponse(code, null, null, null, "http_$code")
            val contentType = response.header("Content-Type")?.lowercase(Locale.US).orEmpty()
            if (!contentType.startsWith("image/png") && !contentType.startsWith("image/webp") && !contentType.startsWith("image/jpeg")) {
                return AssetResponse(code, null, null, contentType, "bad_content_type")
            }
            val bytes = response.body.byteStream().use { readLimited(it, MAX_IMAGE_BYTES) }
                ?: return AssetResponse(code, null, null, contentType, "image_too_large")
            return AssetResponse(code, bytes, response.header("ETag"), contentType, null)
        } catch (_: Throwable) {
            return AssetResponse(-1, null, null, null, "network")
        } finally {
            try {
                response?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /** Decodes a bounded bitmap from bytes; returns null for anything that is not a sane small image. */
    fun decodeBoundedBitmap(bytes: ByteArray, maxTargetPx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val w = opts.outWidth
            val h = opts.outHeight
            if (w <= 0 || h <= 0 || w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM) {
                null
            } else {
                var sample = 1
                while (w / sample > maxTargetPx * 2 || h / sample > maxTargetPx * 2) sample *= 2
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
