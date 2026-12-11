package com.solstice.ledger.core.ai

import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExtractedTransaction
import com.solstice.ledger.core.model.MergedExpensePayload
import com.solstice.ledger.core.model.TransactionEvidence
import org.json.JSONArray
import org.json.JSONObject

class RecognitionException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class ImagePayload(
    val base64: String,
    val mimeType: String
)

data class ToolCallRequest(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AgentChatResponse(
    val content: String,
    val toolCalls: List<ToolCallRequest>
)

/**
 * OpenAI 兼容 Tool-Calling 传输层抽象（生产环境由 OpenAiCompatibleClient 实现，单测可纯 JVM 替身注入）。
 */
interface DeepSeekToolChatClient {
    suspend fun chatWithTools(
        messages: JSONArray,
        tools: JSONArray
    ): AgentChatResponse
}

/**
 * 底层 OpenAI 兼容纯传输能力（文本、视觉、模型管理与多模态连接测试）。
 */
interface OpenAiChatTransport {
    suspend fun chatText(
        systemPrompt: String,
        userText: String,
        configOverride: AiEndpointConfig? = null
    ): String

    suspend fun chatVision(
        systemPrompt: String,
        userPrompt: String,
        images: List<ImagePayload>,
        configOverride: AiEndpointConfig? = null
    ): String

    suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>>

    suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String>
}

/**
 * 面向记账录入多图识图与账单手动/待确认合并的窄 AI 助手接口。
 */
interface ExpenseAiAssist {
    /** 从用户上传的一张或多张照片/截图联合提取唯一一条结构化收支信息（原图不落盘） */
    suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction

    /** 待确认箱合并或详情页手动合并两笔账单时返回合并结果 */
    suspend fun mergeIntoExpense(
        target: Expense,
        targetEvidences: List<TransactionEvidence>,
        incomingEvidences: List<TransactionEvidence>
    ): MergedExpensePayload
}

internal fun JSONObject.optNonNullString(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else optString(key, fallback)

internal fun parseAiJsonObject(raw: String): JSONObject {
    val stripped = raw.trim()
        .removePrefix("```json")
        .removePrefix("```JSON")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
    val start = stripped.indexOf('{')
    val end = stripped.lastIndexOf('}')
    if (start < 0 || end <= start) {
        throw RecognitionException("模型未返回有效 JSON")
    }
    return JSONObject(stripped.substring(start, end + 1))
}
