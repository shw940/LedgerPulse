package com.solstice.ledger.domain.recognition

import com.solstice.ledger.domain.model.AiProtocol
import org.json.JSONArray
import org.json.JSONObject

/**
 * 多协议 Base URL 智能规范化与模型列表解析器：
 *
 * 兼容种类（涵盖 OpenAI 兼容 / Google Gemini 原生 / Anthropic Claude 原生）：
 * 1. 自动补齐协议头（缺省补 https://，localhost / 内网 IP 补 http://）；
 * 2. 结尾带 `#`：强制按原样路径直连（适合非标准自定义中转接口）；
 * 3. 已粘贴完整接口地址（如 `/chat/completions`、`/messages`、`:generateContent`）：直接使用并智能反推 `/models` 地址；
 * 4. 已包含版本路径（如 `/v1`、`/v2`、`/v3`、`/v4`、`/v1beta`、`/compatible-mode/v1`、`/api/paas/v4`）：直接拼接对应动作路径；
 * 5. 结尾显式带 `/` 且不含版本段（如 `https://proxy.example.com/api/`）：尊重用户指定根路径，不强插 `/v1`；
 * 6. 裸域名或普通前缀（如 `https://api.deepseek.com`、`https://api.anthropic.com`、`https://generativelanguage.googleapis.com`）：
 *    自动补齐标准版本路径（`/v1` 或 `/v1beta`）与动作路径。
 */
object AiEndpointResolver {

    private val versionSegmentRegex = Regex(""".*/v\d+(?:[a-z0-9_-]*)$""", RegexOption.IGNORE_CASE)
    private val localHostRegex = Regex("""^(localhost|127\.\d+\.\d+\.\d+|10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|172\.(1[6-9]|2\d|3[0-1])\.\d+\.\d+)(:\d+)?(/.*)?$""")

    fun resolveChatUrl(protocol: AiProtocol, rawBaseUrl: String, modelId: String): String {
        val trimmed = rawBaseUrl.trim()
        require(trimmed.isNotBlank()) { "Base URL 不能为空" }

        // 规则 1：以 # 结尾 -> 强制使用原样路径（去掉 #）
        if (trimmed.endsWith("#")) {
            return ensureScheme(trimmed.removeSuffix("#").trim())
        }

        val withScheme = ensureScheme(trimmed)
        val hasTrailingSlash = withScheme.endsWith("/")
        val clean = withScheme.trimEnd('/')

        return when (protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> when {
                clean.endsWith("/chat/completions", ignoreCase = true) -> clean
                versionSegmentRegex.matches(clean) -> "$clean/chat/completions"
                hasTrailingSlash -> "$clean/chat/completions"
                else -> "$clean/v1/chat/completions"
            }

            AiProtocol.ANTHROPIC -> when {
                clean.endsWith("/messages", ignoreCase = true) -> clean
                versionSegmentRegex.matches(clean) -> "$clean/messages"
                hasTrailingSlash -> "$clean/messages"
                else -> "$clean/v1/messages"
            }

            AiProtocol.GEMINI -> {
                val normalizedModel = modelId.trim().removePrefix("models/")
                when {
                    clean.contains(":generateContent", ignoreCase = true) -> clean
                    versionSegmentRegex.matches(clean) -> "$clean/models/$normalizedModel:generateContent"
                    hasTrailingSlash -> "$clean/models/$normalizedModel:generateContent"
                    else -> "$clean/v1beta/models/$normalizedModel:generateContent"
                }
            }
        }
    }

    fun resolveModelsUrl(protocol: AiProtocol, rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim()
        require(trimmed.isNotBlank()) { "Base URL 不能为空" }

        val forceRaw = trimmed.endsWith("#")
        val withScheme = ensureScheme(trimmed.removeSuffix("#").trim())
        val hasTrailingSlash = withScheme.endsWith("/")
        val clean = withScheme.trimEnd('/')

        return when (protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> when {
                clean.endsWith("/models", ignoreCase = true) -> clean
                clean.endsWith("/chat/completions", ignoreCase = true) ->
                    clean.removeSuffix("/chat/completions") + "/models"
                forceRaw -> deriveParentBase(clean) + "/models"
                versionSegmentRegex.matches(clean) -> "$clean/models"
                hasTrailingSlash -> "$clean/models"
                else -> "$clean/v1/models"
            }

            AiProtocol.ANTHROPIC -> when {
                clean.endsWith("/models", ignoreCase = true) -> clean
                clean.endsWith("/messages", ignoreCase = true) ->
                    clean.removeSuffix("/messages") + "/models"
                forceRaw -> deriveParentBase(clean) + "/models"
                versionSegmentRegex.matches(clean) -> "$clean/models"
                hasTrailingSlash -> "$clean/models"
                else -> "$clean/v1/models"
            }

            AiProtocol.GEMINI -> when {
                clean.endsWith("/models", ignoreCase = true) -> clean
                clean.contains("/models/", ignoreCase = true) ->
                    clean.substringBefore("/models/") + "/models"
                forceRaw -> deriveParentBase(clean) + "/models"
                versionSegmentRegex.matches(clean) -> "$clean/models"
                hasTrailingSlash -> "$clean/models"
                else -> "$clean/v1beta/models"
            }
        }
    }

    /**
     * 解析 OpenAI / Gemini / Anthropic 及常见中转网关返回的模型列表 JSON。
     */
    fun parseModelList(protocol: AiProtocol, rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()

        val result = linkedSetOf<String>()

        if (trimmed.startsWith("[")) {
            extractFromArray(JSONArray(trimmed), protocol, result)
            return result.sorted()
        }

        val root = JSONObject(trimmed)
        val dataArray = root.optJSONArray("data")
        val modelsArray = root.optJSONArray("models")

        if (protocol == AiProtocol.GEMINI && modelsArray != null) {
            extractGeminiModels(modelsArray, result)
        } else {
            if (dataArray != null) extractFromArray(dataArray, protocol, result)
            if (modelsArray != null) extractGeminiModels(modelsArray, result)
        }

        return result.sorted()
    }

    private fun extractGeminiModels(array: JSONArray, out: MutableSet<String>) {
        for (i in 0 until array.length()) {
            val item = array.opt(i)
            when (item) {
                is String -> item.trim().removePrefix("models/").takeIf { it.isNotBlank() }?.let(out::add)
                is JSONObject -> {
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    if (methods != null && methods.length() > 0) {
                        var supportsGenerate = false
                        for (m in 0 until methods.length()) {
                            if (methods.optString(m) == "generateContent") {
                                supportsGenerate = true
                                break
                            }
                        }
                        if (!supportsGenerate) continue
                    }
                    val id = item.optString("name", "")
                        .ifBlank { item.optString("id", "") }
                        .trim()
                        .removePrefix("models/")
                    if (id.isNotBlank()) out.add(id)
                }
            }
        }
    }

    private fun extractFromArray(array: JSONArray, protocol: AiProtocol, out: MutableSet<String>) {
        for (i in 0 until array.length()) {
            val item = array.opt(i)
            when (item) {
                is String -> item.trim().takeIf { it.isNotBlank() }?.let(out::add)
                is JSONObject -> {
                    val id = item.optString("id", "")
                        .ifBlank { item.optString("name", "") }
                        .trim()
                        .let { if (protocol == AiProtocol.GEMINI) it.removePrefix("models/") else it }
                    if (id.isNotBlank()) out.add(id)
                }
            }
        }
    }

    private fun ensureScheme(url: String): String {
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            return url
        }
        return if (localHostRegex.matches(url)) "http://$url" else "https://$url"
    }

    private fun deriveParentBase(url: String): String {
        val idx = url.lastIndexOf('/')
        val schemeEnd = url.indexOf("://").let { if (it >= 0) it + 3 else 0 }
        return if (idx > schemeEnd) url.substring(0, idx) else url
    }
}
