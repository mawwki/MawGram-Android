package com.exteragram.messenger.maw

import java.net.URI

/**
 * 1:1 port of Telegram/SourceFiles/extera/exd_safety.h & exd_safety.cpp.
 * Paste Guard (56 secret/API-key/token/private-key patterns + keyword-value + high-entropy detector)
 * and Link Hint (mismatched display URL vs actual target URL / suspicious homoglyphs).
 */
object MawSafety {

    private val secretPatterns: List<Regex> by lazy {
        listOf(
            Regex("""(?<![0-9])\d{6,12}:AA[A-Za-z0-9_-]{30,}"""),
            Regex("""(?<![0-9])\d{6,12}:[A-Za-z0-9_-]{33,}"""),
            Regex("""\bsk-(?:ant|proj|or|svcacct|admin|live|test|or-v1)-[A-Za-z0-9_-]{4,}"""),
            Regex("""\bsk-[A-Za-z0-9_-]{16,}"""),
            Regex("""\b(?:sk|pk|rk)_(?:live|test)_[A-Za-z0-9]{10,}"""),
            Regex("""\bwhsec_[A-Za-z0-9]{16,}"""),
            Regex("""\bAIza[0-9A-Za-z_-]{20,}"""),
            Regex("""\bya29\.[A-Za-z0-9_-]{20,}"""),
            Regex("""\bAQ\.[A-Za-z0-9_-]{16,}"""),
            Regex("""\bGOCSPX-[A-Za-z0-9_-]{16,}"""),
            Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}"""),
            Regex("""\bgithub_pat_[A-Za-z0-9_]{20,}"""),
            Regex("""\bgl(?:pat|dt|rt|ptt|cbt|soat|ft|imt|agent)-[A-Za-z0-9_-]{16,}"""),
            Regex("""\bATBB[A-Za-z0-9]{20,}"""),
            Regex("""\bATATT3[A-Za-z0-9_=-]{20,}"""),
            Regex("""\bgsk_[A-Za-z0-9]{16,}"""),
            Regex("""\bhf_[A-Za-z0-9]{20,}"""),
            Regex("""\br8_[A-Za-z0-9]{20,}"""),
            Regex("""\bxai-[A-Za-z0-9]{20,}"""),
            Regex("""\bpplx-[A-Za-z0-9]{20,}"""),
            Regex("""\bfw_[A-Za-z0-9]{16,}"""),
            Regex("""\bnvapi-[A-Za-z0-9_-]{20,}"""),
            Regex("""\bnpm_[A-Za-z0-9]{20,}"""),
            Regex("""\bpypi-[A-Za-z0-9_-]{20,}"""),
            Regex("""\bdckr_pat_[A-Za-z0-9_-]{16,}"""),
            Regex("""\bdop_v1_[a-f0-9]{32,}"""),
            Regex("""\bdo[or]_v1_[a-f0-9]{32,}"""),
            Regex("""\bsbp_[a-f0-9]{20,}"""),
            Regex("""\bsb_secret_[A-Za-z0-9_-]{16,}"""),
            Regex("""\bnfp_[A-Za-z0-9]{20,}"""),
            Regex("""\bhrku-[A-Za-z0-9_-]{20,}"""),
            Regex("""\bvercel_[A-Za-z0-9_-]{20,}"""),
            Regex("""\blin_api_[A-Za-z0-9]{20,}"""),
            Regex("""\b(?:secret|ntn)_[A-Za-z0-9]{30,}"""),
            Regex("""\bfigd_[A-Za-z0-9_-]{20,}"""),
            Regex("""\bshp(?:at|ca|pa|ss)_[a-fA-F0-9]{20,}"""),
            Regex("""\bxox[abposre]-[A-Za-z0-9-]{10,}"""),
            Regex("""\bxapp-\d-[A-Za-z0-9-]{10,}"""),
            Regex("""hooks\.slack\.com/services/[A-Za-z0-9/]{20,}"""),
            Regex("""discord(?:app)?\.com/api/webhooks/\d+/[A-Za-z0-9_-]{20,}"""),
            Regex("""\b[MNO][A-Za-z0-9_-]{23,27}\.[A-Za-z0-9_-]{6}\.[A-Za-z0-9_-]{27,}"""),
            Regex("""\bSG\.[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{16,}"""),
            Regex("""\b(?:SK|AC)[a-f0-9]{32}\b"""),
            Regex("""\bkey-[a-f0-9]{32}\b"""),
            Regex("""\b[a-f0-9]{32}-us\d{1,2}\b"""),
            Regex("""\b(?:AKIA|ASIA|AGPA|AIDA|AROA)[0-9A-Z]{16}\b"""),
            Regex("""\bPMAK-[a-f0-9]{24}-[a-f0-9]{34}\b"""),
            Regex("""\bsntry[su]_[A-Za-z0-9_=-]{20,}"""),
            Regex("""\bgl(?:sa|c)_[A-Za-z0-9_=-]{20,}"""),
            Regex("""\bNRAK-[A-Z0-9]{20,}"""),
            Regex("""\by0_[A-Za-z0-9_-]{20,}"""),
            Regex("""\bAQVN[A-Za-z0-9_-]{20,}"""),
            Regex("""\bt1\.[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{20,}"""),
            Regex("""\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}"""),
            Regex("""-----BEGIN [A-Z ]*PRIVATE KEY( BLOCK)?-----"""),
            Regex("""\b(?:0x)?[a-fA-F0-9]{64}\b"""),
            Regex("""\b(?:postgres(?:ql)?|mysql|mariadb|mongodb(?:\+srv)?|rediss?|amqps?|mssql|sqlserver|ftp|sftp|ssh|smtp)://[^\s:/@]+:[^\s@/]+@""", RegexOption.IGNORE_CASE),
            Regex("""\b[\w.+-]+@[\w-]+(?:\.[\w-]+)+:[^\s:]{4,}""", RegexOption.IGNORE_CASE)
        )
    }

    private val urlRegex = Regex("""(?:https?://|www\.)\S+|\b[\w-]+(?:\.[\w-]+)*\.[a-z]{2,}/\S*""", RegexOption.IGNORE_CASE)
    private val randomWordRegex = Regex("""[A-Za-z0-9_+/=-]{20,}""")
    private val hexOnlyRegex = Regex("""^(?:[0-9a-f]+|[0-9A-F]+)$""")
    private val keywordAssignRegex = Regex(
        """(?:api[_ -]?key|apikey|api[_ -]?secret|secret[_ -]?key|client[_ -]?secret|access[_ -]?key|access[_ -]?token|auth[_ -]?token|bearer|bot[_ -]?token|refresh[_ -]?token|private[_ -]?key|token|secret|password|passwd|passcode|pwd|cvv|cvc|seed|mnemonic|пароль|токен|секрет|сид)\s*[:=]\s*([^\s"'`,;]{4,})""",
        RegexOption.IGNORE_CASE
    )

    @JvmStatic
    fun pasteGuardEnabled(): Boolean = MawConfig.boolValue("exd_paste_guard")

    @JvmStatic
    fun linkHintEnabled(): Boolean = MawConfig.boolValue("exd_link_hint")

    @JvmStatic
    fun looksLikeSecret(text: String?): Boolean {
        if (!pasteGuardEnabled() || text.isNullOrBlank()) return false
        for (re in secretPatterns) {
            if (re.containsMatchIn(text)) return true
        }
        val kwMatch = keywordAssignRegex.find(text)
        if (kwMatch != null) {
            val v = kwMatch.groupValues[1]
            if (v.length >= 4 && charClasses(v) >= 2) return true
        }
        val withoutUrls = urlRegex.replace(text, " ")
        for (m in randomWordRegex.findAll(withoutUrls)) {
            val w = m.value
            var upper = false
            var lower = false
            var digits = 0
            for (ch in w) {
                when {
                    ch.isUpperCase() -> upper = true
                    ch.isLowerCase() -> lower = true
                    ch.isDigit() -> digits++
                }
            }
            if (upper && lower && digits >= 2) return true
            if ((upper || lower) && digits >= 6 && w.length >= 24 && !hexOnlyRegex.matches(w)) return true
        }
        return false
    }

    private fun charClasses(s: String): Int {
        var u = 0; var l = 0; var d = 0; var o = 0
        for (ch in s) {
            when {
                ch.isUpperCase() -> u = 1
                ch.isLowerCase() -> l = 1
                ch.isDigit() -> d = 1
                !ch.isLetterOrDigit() -> o = 1
            }
        }
        return u + l + d + o
    }

    /**
     * Checks if visible link text looks like a domain different from the actual target URL,
     * or if the URL uses punycode/IDN spoofing. Returns warning message or empty string.
     */
    @JvmStatic
    fun linkWarning(displayText: String?, url: String?): String {
        if (!linkHintEnabled() || url.isNullOrBlank()) return ""
        return try {
            val targetHost = URI(url).host?.lowercase()?.removePrefix("www.") ?: return ""
            if (targetHost.contains("xn--")) {
                return "Подозрительный IDN-домен (punycode): $targetHost"
            }
            if (!displayText.isNullOrBlank() && displayText.contains('.') && !displayText.contains(' ')) {
                val shown = if (displayText.contains("://")) displayText else "https://$displayText"
                val shownHost = URI(shown).host?.lowercase()?.removePrefix("www.")
                if (!shownHost.isNullOrEmpty() && shownHost != targetHost && !targetHost.endsWith(".$shownHost")) {
                    return "Подмена ссылки: текст «$shownHost» ведёт на «$targetHost»"
                }
            }
            ""
        } catch (_: Throwable) {
            ""
        }
    }
}
