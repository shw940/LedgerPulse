package com.solstice.ledger.core.ai

import org.json.JSONArray
import org.json.JSONObject

object AiEndpointResolver {
    private const val CHAT_PATH = "/chat/completions"
    private val versionSegmentRegex = Regex(""".*/v\d+(?:[a-z0-9_-]*)$""", RegexOption.IGNORE_CASE)
    private val localHostRegex = Regex("""^(localhost|127\.\d+\.\d+\.\d+|10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|172\.(1[6-9]|2\d|3[0-1])\.\d+\.\d+)(:\d+)?(/.*)?$""")

    fun resolveChatUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim()
        require(trimmed.isNotBlank()) { "Base URL 不能为空" }
        if (trimmed.endsWith('#')) return ensureScheme(trimmed.dropLast(1).trim())

        val base = ensureScheme(trimmed).trimEnd('/')
        return when {
            base.endsWith(CHAT_PATH, ignoreCase = true) -> base
            trimmed.endsWith('/') || versionSegmentRegex.matches(base) -> base + CHAT_PATH
            else -> "$base/v1$CHAT_PATH"
        }
    }

    fun resolveModelsUrl(rawBaseUrl: String): String {
        val trimmed = rawBaseUrl.trim()
        require(trimmed.isNotBlank()) { "Base URL 不能为空" }
        val base = ensureScheme(trimmed.removeSuffix("#").trim()).trimEnd('/')
        return when {
            base.endsWith("/models", ignoreCase = true) -> base
            base.endsWith(CHAT_PATH, ignoreCase = true) -> base.dropLast(CHAT_PATH.length) + "/models"
            trimmed.endsWith('#') -> deriveParentBase(base) + "/models"
            trimmed.endsWith('/') || versionSegmentRegex.matches(base) -> "$base/models"
            else -> "$base/v1/models"
        }
    }

    fun parseModelList(rawJson: String): List<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()

        val models = mutableSetOf<String>()
        if (trimmed.startsWith('[')) {
            collectModels(JSONArray(trimmed), models)
        } else {
            val root = JSONObject(trimmed)
            root.optJSONArray("data")?.let { collectModels(it, models) }
            root.optJSONArray("models")?.let { collectModels(it, models) }
        }
        return models.sorted()
    }

    private fun collectModels(array: JSONArray, models: MutableSet<String>) {
        for (i in 0 until array.length()) {
            val id = when (val item = array.opt(i)) {
                is String -> item
                is JSONObject -> item.optString("id", "").ifBlank { item.optString("name", "") }
                else -> continue
            }.trim().removePrefix("models/")
            if (id.isNotBlank()) models.add(id)
        }
    }

    private fun ensureScheme(url: String): String {
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            return url
        }
        return if (localHostRegex.matches(url)) "http://$url" else "https://$url"
    }

    private fun deriveParentBase(url: String): String {
        val slash = url.lastIndexOf('/')
        return if (slash > url.indexOf("://") + 3) url.substring(0, slash) else url
    }
}
