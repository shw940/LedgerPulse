package com.solstice.ledger.core.log

import java.net.URI
import java.net.URISyntaxException

object LogSanitizer {
    private val bearer = Regex("""(?i)\bBearer\s+[^\s,"';&}]+""")
    private val secretKey = Regex("""sk-[A-Za-z0-9_-]{8,}""")
    private val credential = Regex(
        """(?i)["']?(api[_-]?key|authorization|access[_-]?token|refresh[_-]?token|id[_-]?token|secret|password)["']?\s*[:=]\s*(?:"[^"\r\n]*"|'[^'\r\n]*'|(?:(?:Bearer|Basic)\s+)?[^\s,"';&}]+)"""
    )
    private val queryToken = Regex("""(?i)([?&])(token)=[^\s&#"']+""")

    fun sanitize(text: String): String {
        val masked = credential.replace(text) { "${it.groupValues[1]}=***" }
        val queryMasked = queryToken.replace(masked) { "${it.groupValues[1]}${it.groupValues[2]}=***" }
        return secretKey.replace(bearer.replace(queryMasked, "Bearer ***"), "sk-***")
    }

    internal fun withoutSecret(text: String, secret: String): String =
        if (secret.isBlank()) text else text.replace(secret.trim(), "***")

    fun safeHost(baseUrl: String): String {
        val address = baseUrl.trim()
        if (address.isEmpty()) return "未配置"
        return try {
            val hasScheme = "://" in address
            val host = URI(if (hasScheme) address else "https://$address").host ?: return "(无效地址)"
            if (hasScheme || '.' in host || ':' in host || host.equals("localhost", ignoreCase = true)) host else "(无效地址)"
        } catch (_: URISyntaxException) {
            "(无效地址)"
        }
    }
}
