package com.exteragram.messenger.maw

import org.json.JSONObject
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * MawGram Control API v1 client — the second server, kept independent from MawGift.
 *
 * Auth model: the server issues a per-phone client key via /v1/auth/register (the only
 * call allowed without a key). The key is stored in private prefs and sent as
 * X-Client-Key on /v1/auth/login and every other call. 401 from login means "no/unknown
 * key" (client registers); 403 means the account is banned on the MawGram platform.
 *
 * Same security model as [MawGiftApi]: every response is untrusted data, no redirects,
 * no direct connection fallback, strict field whitelist and bounded strings. Nothing from
 * the network is ever executed: the client only renders text or performs its own fixed
 * local refresh routines.
 */
object MawControlApi {

    private const val MAX_JSON_BYTES = 128 * 1024
    private const val MAX_ERROR_BYTES = 16 * 1024
    private const val MAX_ASSET_BYTES = 2 * 1024 * 1024
    private const val MAX_ACTIONS = 16
    private const val MAX_ACTION_NAME = 64
    private const val MAX_NOTICE = 500
    private const val MAX_BANNER = 300
    private const val MAX_REASON = 1000
    private const val MAX_FIELD = 256
    private const val MAX_CATALOG_ITEMS = 16

    private val CONTROL_CHARS = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
    private val BAN_KINDS = setOf("phone", "account")
    private val GIFT_TIERS = setOf("silver", "gold", "diamond")
    private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")
    private val ASSET_PATH = Regex("^/v1/assets/gifts/[A-Za-z0-9_.-]{1,64}$")
    private val DEFAULT_ACCENTS = mapOf(
        "silver" to ("#d9e9fa" to "#a8bed7"),
        "gold" to ("#ffe29a" to "#efbd68"),
        "diamond" to ("#a9fcff" to "#58dce7")
    )

    data class Ban(
        val id: Int,
        val kind: String,
        val reason: String,
        val expiresAt: String,
        val source: String = "control",
        val appealable: Boolean = true
    )

    data class Action(
        val id: Int,
        val name: String,
        val message: String,
        val bannerText: String,
        val supported: Boolean
    )

    data class AuthResponse(
        val code: Int,
        val clientKey: String?,
        val deviceToken: String?,
        val banned: Boolean,
        val ban: Ban?,
        val appealSubmitted: Boolean,
        val error: String?,
        val appealStatus: String? = null
    ) {
        val ok: Boolean get() = code in 200..299
    }

    data class StatusResponse(
        val code: Int,
        val banned: Boolean,
        val ban: Ban?,
        val actions: List<Action>,
        val appealSubmitted: Boolean,
        val error: String?,
        val appealStatus: String? = null
    ) {
        val ok: Boolean get() = code in 200..299
    }

    data class AckResponse(val code: Int, val error: String?)

    data class AppealResponse(
        val code: Int,
        val ok: Boolean,
        val alreadySubmitted: Boolean,
        val error: String?,
        val notAllowed: Boolean = false
    )

    data class BadgeInfo(
        val tier: String?,
        val message: String,
        val banned: Boolean,
        val issuedAt: String = "",
        val number: Int = 0,
        val artKey: String = "",
        val status: String = "active"
    )

    data class BadgesResponse(
        val code: Int,
        val badge: BadgeInfo?,
        val error: String?
    ) {
        val ok: Boolean get() = code in 200..299
    }

    /** Server-driven gift catalog entry (name, accent colours, art/animation URLs). */
    data class GiftTierInfo(
        val key: String,
        val order: Int,
        val name: String,
        val accent: String,
        val accentSoft: String,
        val assetKey: String,
        val imageUrl: String,
        val animationUrl: String?
    )

    data class GiftCatalogResponse(
        val code: Int,
        val items: List<GiftTierInfo>,
        val error: String?
    ) {
        val ok: Boolean get() = code in 200..299
    }

    private data class HttpResult(val code: Int, val body: String?, val error: String?)

    // --- Configuration / fail-closed checks ---

    fun baseUrl(): String = BuildConfig.MAWCONTROL_BASE_URL.trim().trimEnd('/')

    fun baseHost(): String? = try {
        val u = URL(baseUrl())
        if (!u.protocol.equals("https", ignoreCase = true)) null else u.host?.lowercase(Locale.US)
    } catch (_: Throwable) {
        null
    }

    fun isPlaceholderHost(host: String?): Boolean {
        if (host.isNullOrEmpty()) return true
        val h = host.lowercase(Locale.US)
        return h == "example.com" || h.endsWith(".example.com") || h == "example.org" || h == "example.net"
    }

    private fun proxyHost(): String {
        val own = BuildConfig.MAWCONTROL_PROXY_HOST.trim()
        return own.ifEmpty { MawGiftPrefs.proxyHost() }
    }

    private fun proxyPort(): Int {
        val own = BuildConfig.MAWCONTROL_PROXY_PORT
        return if (own in 1..65535) own else MawGiftPrefs.proxyPort()
    }

    private fun proxyType(): Int {
        val own = BuildConfig.MAWCONTROL_PROXY_TYPE.trim().uppercase(Locale.US)
        if (own == "SOCKS5" || own == "SOCKS") return MawGiftPrefs.PROXY_TYPE_SOCKS5
        if (own == "HTTP" || own == "HTTPS") return MawGiftPrefs.PROXY_TYPE_HTTP
        return MawGiftPrefs.proxyType()
    }

    private fun proxyUser(): String {
        val own = BuildConfig.MAWCONTROL_PROXY_USER
        return own.ifEmpty { MawGiftPrefs.proxyUser() }
    }

    private fun proxyPass(): String {
        val own = BuildConfig.MAWCONTROL_PROXY_PASS
        return own.ifEmpty { MawGiftPrefs.proxyPass() }
    }

    /** True only with an explicit build-time consent, a proxy and a non-placeholder HTTPS host. */
    @JvmStatic
    fun isNetworkEnabled(): Boolean {
        if (!BuildConfig.MAWCONTROL_CONSENT) return false
        val host = proxyHost()
        if (host.isEmpty() || host.contains(' ') || host.contains('/')) return false
        if (proxyPort() !in 1..65535) return false
        val apiHost = baseHost() ?: return false
        return !isPlaceholderHost(apiHost)
    }

    private fun apiUrl(path: String): URL? {
        if (!isNetworkEnabled() || !path.startsWith("/")) return null
        return try {
            val u = URL(baseUrl() + path)
            if (!u.protocol.equals("https", ignoreCase = true)) return null
            if (u.host?.lowercase(Locale.US) != baseHost()) return null
            if (u.userInfo != null) return null
            u
        } catch (_: Throwable) {
            null
        }
    }

    // One shared OkHttpClient keeps the connection pool (keep-alive) and TLS session cache,
    // so periodic status polls do not pay for a full TLS handshake every time.
    private val clientLock = Any()
    private var cachedClient: OkHttpClient? = null
    private var cachedClientSignature: String = ""

    private fun buildClient(): OkHttpClient? {
        if (!isNetworkEnabled()) return null
        return try {
            val type = if (proxyType() == MawGiftPrefs.PROXY_TYPE_SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
            val host = proxyHost()
            val port = proxyPort()
            val user = proxyUser()
            val pass = proxyPass()
            val signature = "$type|$host|$port|$user|${pass.hashCode()}|${baseHost()}"
            synchronized(clientLock) {
                val existing = cachedClient
                if (existing != null && cachedClientSignature == signature) {
                    return existing
                }
                val proxy = Proxy(type, InetSocketAddress(host, port))
                val builder = OkHttpClient.Builder()
                    .proxy(proxy)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .retryOnConnectionFailure(true)
                    .connectionPool(ConnectionPool(2, 90, TimeUnit.SECONDS))
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .writeTimeout(20, TimeUnit.SECONDS)
                    .callTimeout(35, TimeUnit.SECONDS)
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
                val client = builder.build()
                cachedClient = client
                cachedClientSignature = signature
                client
            }
        } catch (t: Throwable) {
            FileLog.e("MawControlApi: cannot build proxy client", t)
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
        clientKey: String? = null,
        deviceToken: String? = null,
        maxBytes: Int = MAX_JSON_BYTES
    ): HttpResult {
        val client = buildClient() ?: return HttpResult(-2, null, "disabled")
        var response: okhttp3.Response? = null
        try {
            val builder = Request.Builder().url(url)
            if (!clientKey.isNullOrEmpty()) builder.header("X-Client-Key", clientKey)
            if (!deviceToken.isNullOrEmpty()) builder.header("X-Device-Token", deviceToken)
            if (method == "GET") {
                builder.get()
            } else {
                val jsonType = "application/json; charset=utf-8".toMediaType()
                builder.method(method, (body ?: "{}").toRequestBody(jsonType))
            }
            response = client.newCall(builder.build()).execute()
            val code = response.code
            if (code in 300..399) return HttpResult(code, null, "redirect_blocked")
            val stream = response.body.byteStream()
            val limit = if (code in 200..299) maxBytes else MAX_ERROR_BYTES
            val bytes = stream.use { readLimited(it, limit) }
                ?: return HttpResult(code, null, "response_too_large")
            return HttpResult(code, bytes.toString(Charsets.UTF_8), null)
        } catch (t: Throwable) {
            // Never log URLs, tokens or bodies.
            FileLog.e("MawControlApi: request failed (${t.javaClass.simpleName})")
            return HttpResult(-1, null, "network")
        } finally {
            try {
                response?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /** Strips control characters, trims and hard-caps length for every string shown to the user. */
    fun sanitizeText(input: String, maxLen: Int): String {
        val cleaned = CONTROL_CHARS.replace(input, "").trim()
        return if (cleaned.length <= maxLen) cleaned else cleaned.substring(0, maxLen)
    }

    private fun parseBan(o: JSONObject?): Ban? {
        o ?: return null
        val id = o.optInt("id", 0)
        val kind = o.optString("kind", "").trim().lowercase(Locale.US)
        if (id <= 0 || kind !in BAN_KINDS) return null
        val reason = sanitizeText(o.optString("reason", "").orEmpty(), MAX_REASON)
        val expiresAt = sanitizeText(o.optString("expires_at", "").orEmpty(), 64)
        val source = sanitizeText(o.optString("source", "control").orEmpty(), 32)
            .lowercase(Locale.US).ifEmpty { "control" }
        val appealable = if (o.has("appealable")) {
            o.optBoolean("appealable", true)
        } else {
            source != "mawgift"
        }
        return Ban(id, kind, reason, expiresAt, source, appealable)
    }

    private fun parseAppealStatus(o: JSONObject?): String? {
        val status = sanitizeText(o?.optString("appeal_status", "").orEmpty(), 16)
            .lowercase(Locale.US)
        return if (status == "new" || status == "resolved" || status == "rejected") status else null
    }

    private fun parseAction(o: JSONObject?): Action? {
        o ?: return null
        val id = o.optInt("id", 0)
        if (id <= 0) return null
        val name = sanitizeText(o.optString("action", "").orEmpty(), MAX_ACTION_NAME)
            .lowercase(Locale.US)
        if (name.isEmpty()) return null
        val payload = o.optJSONObject("payload") ?: JSONObject()
        var message = ""
        var bannerText = ""
        val supported = when (name) {
            "show_notice" -> {
                message = sanitizeText(payload.optString("message", "").orEmpty(), MAX_NOTICE)
                message.isNotEmpty()
            }
            "set_banner" -> {
                bannerText = sanitizeText(payload.optString("text", "").orEmpty(), MAX_BANNER)
                bannerText.isNotEmpty()
            }
            "request_telemetry", "refresh_config" -> true
            // force_logout, clear_cache, disable_feature and anything unknown are never executed.
            else -> false
        }
        return Action(id, if (supported) name else "unsupported", message, bannerText, supported)
    }

    private fun buildTelemetry(
        deviceId: String,
        accountId: Long,
        username: String?,
        accountName: String?,
        phone: String?
    ): String = JSONObject().apply {
        put("device_id", deviceId)
        put("account_id", accountId.toString())
        val u = sanitizeText(username.orEmpty(), 128)
        val n = sanitizeText(accountName.orEmpty(), 256)
        val p = sanitizeText(phone.orEmpty(), 32)
        if (u.isNotEmpty()) put("username", u)
        if (n.isNotEmpty()) put("account_name", n)
        if (p.isNotEmpty()) put("phone", p)
        val country = sanitizeText(Locale.getDefault().country.orEmpty(), 128)
        if (country.isNotEmpty()) put("country", country)
        put("platform", "android")
        put("app_version", sanitizeText(BuildConfig.VERSION_NAME, 64))
        put("consent", true)
    }.toString()

    private fun parseAuth(resp: HttpResult, expectClientKey: Boolean): AuthResponse {
        if (!resp.error.isNullOrEmpty()) {
            return AuthResponse(resp.code, null, null, false, null, false, resp.error)
        }
        val obj = try {
            JSONObject(resp.body.orEmpty())
        } catch (_: Throwable) {
            null
        }
        if (resp.code == 403) {
            val banned = obj?.optBoolean("banned", false) ?: false
            val ban = parseBan(obj?.optJSONObject("ban"))
            val appealSubmitted = obj?.optBoolean("appeal_submitted", false) ?: false
            val appealStatus = parseAppealStatus(obj)
            return AuthResponse(403, null, null, banned, ban, appealSubmitted, "banned", appealStatus)
        }
        if (resp.code !in 200..299) {
            return AuthResponse(resp.code, null, null, false, null, false, "http_${resp.code}")
        }
        if (obj == null || !obj.optBoolean("ok", false)) {
            return AuthResponse(resp.code, null, null, false, null, false, "api_error")
        }
        val newToken = if (obj.isNull("device_token")) {
            null
        } else {
            sanitizeText(obj.optString("device_token", ""), 256).ifEmpty { null }
        }
        val newKey = if (!expectClientKey && !obj.isNull("client_key")) {
            sanitizeText(obj.optString("client_key", ""), 256).ifEmpty { null }
        } else {
            null
        }
        val banned = obj.optBoolean("banned", false)
        val ban = if (banned) parseBan(obj.optJSONObject("ban")) else null
        val appealSubmitted = obj.optBoolean("appeal_submitted", false)
        val appealStatus = parseAppealStatus(obj)
        return AuthResponse(resp.code, newKey, newToken, banned, ban, appealSubmitted, null, appealStatus)
    }

    // --- Endpoints ---

    /** Open call: no key needed. Issues a client key bound to the phone, or 403 if banned. */
    fun register(
        deviceId: String,
        accountId: Long,
        username: String?,
        accountName: String?,
        phone: String?
    ): AuthResponse {
        if (deviceId.length !in 4..128 || accountId !in 1L..9_999_999_999_999L) {
            return AuthResponse(-3, null, null, false, null, false, "bad_id")
        }
        val url = apiUrl("/v1/auth/register")
            ?: return AuthResponse(-2, null, null, false, null, false, "disabled")
        val payload = buildTelemetry(deviceId, accountId, username, accountName, phone)
        return parseAuth(execute("POST", url, payload), expectClientKey = false)
    }

    /** Validates the stored per-phone client key. 401 = no/unknown key, 403 = banned. */
    fun login(
        clientKey: String,
        deviceId: String,
        accountId: Long,
        username: String?,
        accountName: String?,
        phone: String?
    ): AuthResponse {
        if (clientKey.isEmpty()) {
            return AuthResponse(401, null, null, false, null, false, "no_key")
        }
        if (deviceId.length !in 4..128 || accountId !in 1L..9_999_999_999_999L) {
            return AuthResponse(-3, null, null, false, null, false, "bad_id")
        }
        val url = apiUrl("/v1/auth/login")
            ?: return AuthResponse(-2, null, null, false, null, false, "disabled")
        val payload = buildTelemetry(deviceId, accountId, username, accountName, phone)
        return parseAuth(
            execute("POST", url, payload, clientKey = clientKey),
            expectClientKey = true
        )
    }

    fun status(clientKey: String, deviceToken: String): StatusResponse {
        if (clientKey.isEmpty() || deviceToken.isEmpty()) {
            return StatusResponse(-3, false, null, emptyList(), false, "no_token")
        }
        val url = apiUrl("/v1/client/status")
            ?: return StatusResponse(-2, false, null, emptyList(), false, "disabled")
        val resp = execute("GET", url, clientKey = clientKey, deviceToken = deviceToken)
        if (!resp.error.isNullOrEmpty()) {
            return StatusResponse(resp.code, false, null, emptyList(), false, resp.error)
        }
        if (resp.code !in 200..299) {
            return StatusResponse(resp.code, false, null, emptyList(), false, "http_${resp.code}")
        }
        return try {
            val obj = JSONObject(resp.body.orEmpty())
            val banned = obj.optBoolean("banned", false)
            val ban = if (banned) parseBan(obj.optJSONObject("ban")) else null
            val appealSubmitted = obj.optBoolean("appeal_submitted", false)
            val appealStatus = parseAppealStatus(obj)
            val actions = ArrayList<Action>()
            val arr = obj.optJSONArray("actions")
            if (!banned && arr != null) {
                for (i in 0 until arr.length().coerceAtMost(MAX_ACTIONS)) {
                    val action = parseAction(arr.optJSONObject(i))
                    if (action != null) actions.add(action)
                }
            }
            StatusResponse(resp.code, banned, ban, actions, appealSubmitted, null, appealStatus)
        } catch (_: Throwable) {
            StatusResponse(resp.code, false, null, emptyList(), false, "bad_json")
        }
    }

    fun ack(clientKey: String, deviceToken: String, actionId: Int, ok: Boolean, shown: Boolean = false): AckResponse {
        if (actionId <= 0) return AckResponse(-3, "bad_id")
        val url = apiUrl("/v1/client/ack") ?: return AckResponse(-2, "disabled")
        val payload = JSONObject().apply {
            put("action_id", actionId)
            put("status", if (ok) "ok" else "failed")
            put("result", JSONObject().put("shown", shown))
        }.toString()
        val resp = execute("POST", url, payload, clientKey = clientKey, deviceToken = deviceToken)
        if (!resp.error.isNullOrEmpty()) return AckResponse(resp.code, resp.error)
        if (resp.code !in 200..299) return AckResponse(resp.code, "http_${resp.code}")
        return try {
            val obj = JSONObject(resp.body.orEmpty())
            if (!obj.optBoolean("ok", false)) AckResponse(resp.code, "api_error") else AckResponse(resp.code, null)
        } catch (_: Throwable) {
            AckResponse(resp.code, "bad_json")
        }
    }

    /** In-app appeal: allowed only for an active ban and only once (409 -> alreadySubmitted). */
    fun appeal(
        clientKey: String,
        accountId: Long,
        phone: String?,
        message: String,
        contact: String?
    ): AppealResponse {
        if (accountId !in 1L..9_999_999_999_999L) return AppealResponse(-3, false, false, "bad_id")
        val text = sanitizeText(message, 2000)
        if (text.isEmpty()) return AppealResponse(-3, false, false, "empty")
        val url = apiUrl("/v1/client/appeal") ?: return AppealResponse(-2, false, false, "disabled")
        val payload = JSONObject().apply {
            put("account_id", accountId.toString())
            put("message", text)
            val p = sanitizeText(phone.orEmpty(), 32)
            if (p.isNotEmpty()) put("phone", p)
            val c = sanitizeText(contact.orEmpty(), 128)
            if (c.isNotEmpty()) put("contact", c)
        }.toString()
        val resp = execute("POST", url, payload, clientKey = clientKey)
        if (!resp.error.isNullOrEmpty()) return AppealResponse(resp.code, false, false, resp.error)
        val obj = try {
            JSONObject(resp.body.orEmpty())
        } catch (_: Throwable) {
            null
        }
        if (resp.code == 409) return AppealResponse(409, false, true, "appeal_exists")
        if (resp.code == 403 && obj?.optString("code") == "appeal_not_allowed") {
            return AppealResponse(403, false, false, "appeal_not_allowed", notAllowed = true)
        }
        if (resp.code in 200..299) {
            val ok = obj?.optBoolean("ok", false) ?: false
            return AppealResponse(resp.code, ok, false, if (ok) null else "api_error")
        }
        return AppealResponse(resp.code, false, false, "http_${resp.code}")
    }

    /** Public badges (gift tier + banned flag) of any Telegram user id. */
    fun fetchBadges(clientKey: String, deviceToken: String, userId: Long): BadgesResponse {
        if (clientKey.isEmpty() || deviceToken.isEmpty()) return BadgesResponse(-3, null, "no_token")
        if (userId !in 1L..9_999_999_999_999L) return BadgesResponse(-3, null, "bad_id")
        val url = apiUrl("/v1/client/badges/$userId") ?: return BadgesResponse(-2, null, "disabled")
        val resp = execute("GET", url, clientKey = clientKey, deviceToken = deviceToken)
        if (!resp.error.isNullOrEmpty()) return BadgesResponse(resp.code, null, resp.error)
        if (resp.code !in 200..299) return BadgesResponse(resp.code, null, "http_${resp.code}")
        return try {
            val obj = JSONObject(resp.body.orEmpty())
            if (!obj.optBoolean("ok", false)) return BadgesResponse(resp.code, null, "api_error")
            if (obj.optString("account_id", "") != userId.toString()) {
                return BadgesResponse(resp.code, null, "account_mismatch")
            }
            val banned = obj.optBoolean("banned", false)
            var tier: String? = null
            var message = ""
            var issuedAt = ""
            var number = 0
            var artKey = ""
            var status = "active"
            val gift = obj.optJSONObject("gift")
            if (gift != null) {
                val t = sanitizeText(gift.optString("tier", ""), 16).lowercase(Locale.US)
                if (t in GIFT_TIERS) {
                    tier = t
                    message = sanitizeText(gift.optString("message", ""), 200)
                    issuedAt = sanitizeText(gift.optString("issued_at", ""), 32)
                    number = gift.optInt("number", 0).coerceIn(0, 9_999_999)
                    val ak = sanitizeText(gift.optString("art_key", ""), 32).lowercase(Locale.US)
                    artKey = if (ak in GIFT_TIERS) ak else t
                    val st = sanitizeText(gift.optString("status", ""), 16).lowercase(Locale.US)
                    status = if (st == "active" || st == "revoked") st else "active"
                }
            }
            BadgesResponse(resp.code, BadgeInfo(tier, message, banned, issuedAt, number, artKey, status), null)
        } catch (_: Throwable) {
            BadgesResponse(resp.code, null, "bad_json")
        }
    }

    /** Validates a catalog asset reference: relative /v1/assets/gifts/... or same-host HTTPS URL. */
    private fun assetPath(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 512) return null
        if (value.startsWith("/")) {
            return if (ASSET_PATH.matches(value)) value else null
        }
        if (!value.startsWith("https://", ignoreCase = true)) return null
        return try {
            val u = URL(value)
            if (!u.protocol.equals("https", ignoreCase = true)) return null
            if (u.host?.lowercase(Locale.US) != baseHost()) return null
            if (u.userInfo != null) return null
            if (!u.query.isNullOrEmpty() || !u.ref.isNullOrEmpty()) return null
            val path = u.path
            if (path != null && ASSET_PATH.matches(path)) path else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Parses catalog entries from untrusted JSON (server or cached prefs) with a strict whitelist. */
    fun parseCatalogItems(arr: org.json.JSONArray?): List<GiftTierInfo> {
        arr ?: return emptyList()
        val out = ArrayList<GiftTierInfo>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length().coerceAtMost(MAX_CATALOG_ITEMS)) {
            val o = arr.optJSONObject(i) ?: continue
            val key = sanitizeText(o.optString("key", ""), 16).lowercase(Locale.US)
            if (key !in GIFT_TIERS || !seen.add(key)) continue
            val defaults = DEFAULT_ACCENTS[key] ?: ("#d9e9fa" to "#a8bed7")
            val name = sanitizeText(o.optString("name", ""), 64).ifEmpty {
                when (key) {
                    "gold" -> "Золотой подарок"
                    "diamond" -> "Алмазный подарок"
                    else -> "Серебряный подарок"
                }
            }
            val accentRaw = sanitizeText(o.optString("accent", ""), 16)
            val accent = if (HEX_COLOR.matches(accentRaw)) accentRaw.lowercase(Locale.US) else defaults.first
            val softRaw = sanitizeText(o.optString("accent_soft", ""), 16)
            val accentSoft = if (HEX_COLOR.matches(softRaw)) softRaw.lowercase(Locale.US) else defaults.second
            val assetKey = sanitizeText(o.optString("asset_key", ""), 64).lowercase(Locale.US)
            val imageUrl = assetPath(o.optString("image_url", "").orEmpty()).orEmpty()
            val animRaw = if (o.isNull("animation_url")) "" else o.optString("animation_url", "").orEmpty()
            val animationUrl = assetPath(animRaw)
            val order = o.optInt("order", i + 1).coerceIn(1, 99)
            out.add(
                GiftTierInfo(
                    key = key,
                    order = order,
                    name = name,
                    accent = accent,
                    accentSoft = accentSoft,
                    assetKey = assetKey,
                    imageUrl = imageUrl,
                    animationUrl = animationUrl
                )
            )
        }
        out.sortBy { it.order }
        return out
    }

    /** Serialises a validated catalog for private prefs (canonical fields only). */
    fun serializeCatalog(items: List<GiftTierInfo>): String {
        val arr = org.json.JSONArray()
        for (it in items) {
            if (it.key !in GIFT_TIERS) continue
            val o = JSONObject()
            o.put("key", it.key)
            o.put("order", it.order)
            o.put("name", it.name)
            o.put("accent", it.accent)
            o.put("accent_soft", it.accentSoft)
            o.put("asset_key", it.assetKey)
            o.put("image_url", it.imageUrl)
            if (it.animationUrl != null) o.put("animation_url", it.animationUrl) else o.put("animation_url", JSONObject.NULL)
            arr.put(o)
        }
        return arr.toString()
    }

    /** Server-driven gift catalog (names, accent colours, image/animation URLs). */
    fun fetchGiftCatalog(clientKey: String, deviceToken: String): GiftCatalogResponse {
        if (clientKey.isEmpty() || deviceToken.isEmpty()) return GiftCatalogResponse(-3, emptyList(), "no_token")
        val url = apiUrl("/v1/client/gifts/catalog") ?: return GiftCatalogResponse(-2, emptyList(), "disabled")
        val resp = execute("GET", url, clientKey = clientKey, deviceToken = deviceToken)
        if (!resp.error.isNullOrEmpty()) return GiftCatalogResponse(resp.code, emptyList(), resp.error)
        if (resp.code !in 200..299) return GiftCatalogResponse(resp.code, emptyList(), "http_${resp.code}")
        return try {
            val obj = JSONObject(resp.body.orEmpty())
            if (!obj.optBoolean("ok", false)) return GiftCatalogResponse(resp.code, emptyList(), "api_error")
            val items = parseCatalogItems(obj.optJSONArray("items"))
            GiftCatalogResponse(resp.code, items, if (items.isEmpty()) "empty" else null)
        } catch (_: Throwable) {
            GiftCatalogResponse(resp.code, emptyList(), "bad_json")
        }
    }

    private fun isImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        // PNG
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) return true
        // GIF
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()) return true
        // JPEG
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return true
        // WebP (RIFF....WEBP)
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()
            && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) return true
        return false
    }

    /**
     * Downloads a whitelisted catalog asset (PNG/GIF/WebP/JPEG) through the same proxy-only client.
     * No credentials are sent for static assets; redirects are never followed; size is bounded.
     */
    fun fetchAsset(urlOrPath: String, maxBytes: Int = MAX_ASSET_BYTES): ByteArray? {
        val path = assetPath(urlOrPath) ?: return null
        val url = apiUrl(path) ?: return null
        val client = buildClient() ?: return null
        var response: okhttp3.Response? = null
        try {
            val request = Request.Builder().url(url).get().build()
            response = client.newCall(request).execute()
            val code = response.code
            if (code != 200) return null
            val limit = maxBytes.coerceIn(1, MAX_ASSET_BYTES)
            val bytes = response.body.byteStream().use { readLimited(it, limit) } ?: return null
            return if (isImageBytes(bytes)) bytes else null
        } catch (t: Throwable) {
            FileLog.e("MawControlApi: asset fetch failed (${t.javaClass.simpleName})")
            return null
        } finally {
            try {
                response?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
