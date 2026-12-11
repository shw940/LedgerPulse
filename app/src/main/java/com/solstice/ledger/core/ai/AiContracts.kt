package com.solstice.ledger.core.ai

import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.ExtractedTransaction
import org.json.JSONException
import org.json.JSONObject

class RecognitionException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class ImagePayload(
    val base64: String,
    val mimeType: String
)

enum class ResponseFormatMode { PLAIN_TEXT, JSON_OBJECT }

data class ChatRequestOptions(
    val responseFormat: ResponseFormatMode = ResponseFormatMode.PLAIN_TEXT,
    val maxTokens: Int = 1024,
    val callTimeoutSeconds: Long? = null
) {
    init {
        require(maxTokens > 0)
        require(callTimeoutSeconds == null || callTimeoutSeconds > 0)
    }
}

interface OpenAiChatTransport {
    suspend fun chatText(
        systemPrompt: String,
        userText: String,
        configOverride: AiEndpointConfig? = null,
        options: ChatRequestOptions = ChatRequestOptions()
    ): String

    suspend fun chatVision(
        systemPrompt: String,
        userPrompt: String,
        images: List<ImagePayload>,
        configOverride: AiEndpointConfig? = null,
        options: ChatRequestOptions = ChatRequestOptions()
    ): String

    suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>>

    suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String>
}

interface ExpenseAiAssist {
    suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction
}

internal fun JSONObject.optNonNullString(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else optString(key, fallback)

internal fun JSONObject.optNullableString(key: String): String? =
    optNonNullString(key).trim().takeIf { it.isNotEmpty() }

// Android 的 JSONObject 会将含小数的 JSON 数字先转换成 Double。保留金额的原始十进制字面量。
private val monetaryNumberOrString = Regex(
    """("(?:amount|order_total|line_amount)"\s*:\s*)(-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?)(?=\s*[,}])|"(?:[^"\\]++|\\.)*+""" + '"'
)

internal fun parseAiJsonObject(raw: String): JSONObject =
    findAiJsonObject(raw) { true }

internal fun findAiJsonObject(raw: String, predicate: (JSONObject) -> Boolean): JSONObject {
    var parseError: JSONException? = null
    var matchedAnyValidObject = false
    var pos = raw.indexOf('{')
    while (pos >= 0) {
        val end = findBalancedBraceEnd(raw, pos)
        if (end > pos) {
            try {
                val objectText = monetaryNumberOrString.replace(raw.substring(pos, end + 1)) {
                    if (it.groups[1] == null) it.value else it.groupValues[1] + JSONObject.quote(it.groupValues[2])
                }
                val parsed = JSONObject(objectText)
                matchedAnyValidObject = true
                if (predicate(parsed)) return parsed
                pos = raw.indexOf('{', end + 1)
                continue
            } catch (e: JSONException) {
                parseError = e
            }
        }
        pos = raw.indexOf('{', pos + 1)
    }
    if (matchedAnyValidObject) throw RecognitionException("无效协议版本 v")
    throw RecognitionException("模型未返回有效 JSON 对象", parseError)
}

private fun findBalancedBraceEnd(raw: String, start: Int): Int {
    var depth = 0
    var quoted = false
    var escaped = false
    for (i in start until raw.length) {
        val char = raw[i]
        when {
            escaped -> escaped = false
            quoted && char == '\\' -> escaped = true
            char == '"' -> quoted = !quoted
            quoted -> continue
            char == '{' -> depth++
            char == '}' -> if (--depth == 0) return i
        }
    }
    return -1
}
