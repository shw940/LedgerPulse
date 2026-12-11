package com.solstice.ledger.core.ai

import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.AiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OpenAiCompatibleClient(
    private val settingsProvider: () -> AiSettings,
    private val client: OkHttpClient = defaultOkHttpClient(),
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS
) : OpenAiChatTransport, DeepSeekToolChatClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val resolvedMaxTokensByEndpoint = ConcurrentHashMap<String, Int>()

    override suspend fun chatText(
        systemPrompt: String,
        userText: String,
        configOverride: AiEndpointConfig?
    ): String = chatForText(configOverride ?: settingsProvider().modelConfig, systemPrompt, userText)

    override suspend fun chatVision(
        systemPrompt: String,
        userPrompt: String,
        images: List<ImagePayload>,
        configOverride: AiEndpointConfig?
    ): String {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", userPrompt))
        for (image in images) {
            val imageUrl = JSONObject().put("url", "data:${image.mimeType};base64,${image.base64}")
            content.put(JSONObject().put("type", "image_url").put("image_url", imageUrl))
        }
        return chatForText(configOverride ?: settingsProvider().modelConfig, systemPrompt, content)
    }

    private suspend fun chatForText(config: AiEndpointConfig, systemPrompt: String, userContent: Any): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userContent))
        val choice = postChat(config, messages)
        val message = choice.optJSONObject("message") ?: throw RecognitionException("响应缺少 message")
        val text = when (val content = message.opt("content")) {
            is String -> content
            is JSONArray -> buildString {
                for (i in 0 until content.length()) {
                    content.optJSONObject(i)?.let { append(it.optNonNullString("text")) }
                }
            }
            else -> ""
        }.trim()
        if (text.isNotEmpty()) return text

        val finishReason = choice.optNonNullString("finish_reason")
        val detail = when {
            finishReason == "length" && message.optNonNullString("reasoning_content").isNotBlank() ->
                "模型思考耗尽输出长度，未输出正文"
            finishReason.isNotBlank() -> "模型返回空内容 (finish_reason=$finishReason)"
            else -> "模型返回空内容"
        }
        throw RecognitionException(detail)
    }

    override suspend fun chatWithTools(messages: JSONArray, tools: JSONArray): AgentChatResponse {
        val choice = postChat(settingsProvider().modelConfig, messages, tools)
        val message = choice.optJSONObject("message") ?: throw RecognitionException("响应缺少 message")
        val content = message.optNonNullString("content")
        val toolCalls = buildList {
            val calls = message.optJSONArray("tool_calls") ?: return@buildList
            for (i in 0 until calls.length()) {
                val call = calls.optJSONObject(i) ?: continue
                val function = call.optJSONObject("function") ?: continue
                val name = function.optNonNullString("name").trim()
                if (name.isBlank()) continue
                add(ToolCallRequest(
                    id = call.optNonNullString("id", "call_$i"),
                    name = name,
                    argumentsJson = function.optNonNullString("arguments", "{}")
                ))
            }
        }
        return AgentChatResponse(content, toolCalls)
    }

    override suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>> = connectionResult {
        if (!config.canFetchModels) throw RecognitionException("请先填写 Base URL 和 API Key")
        val request = authorizedRequest(AiEndpointResolver.resolveModelsUrl(config.baseUrl), config).get().build()
        val rawBody = try {
            executeCall(request)
        } catch (e: HttpStatusException) {
            throw RecognitionException(e.message.orEmpty(), e)
        }
        AiEndpointResolver.parseModelList(rawBody).ifEmpty {
            throw RecognitionException("接口返回成功，但未解析出可用模型")
        }
    }

    override suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String> = connectionResult {
        val reply = chatVision(
            systemPrompt = "你是图像颜色识别助手，请直接识别图片颜色，不要多余解释。",
            userPrompt = "这张纯色图片是什么颜色？只回复一个颜色词（如：红、蓝、绿）。",
            images = listOf(ImagePayload(RED_16X16_PNG_BASE64, "image/png")),
            configOverride = config
        )
        if (!isRedColorReply(reply)) {
            throw RecognitionException("未通过多模态校验（模型回复：${reply.take(24)}），请选择支持图像识别的多模态模型")
        }
        "多模态连接通过（${config.modelId}）"
    }

    private inline fun <T> connectionResult(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun postChat(
        config: AiEndpointConfig,
        messages: JSONArray,
        tools: JSONArray? = null
    ): JSONObject {
        if (config.baseUrl.isBlank()) throw RecognitionException("未配置 Base URL")
        if (config.apiKey.isBlank()) throw RecognitionException("未配置 API Key")
        if (config.modelId.isBlank()) throw RecognitionException("未配置模型名称")
        val url = AiEndpointResolver.resolveChatUrl(config.baseUrl)
        val cacheKey = config.signature()
        val model = config.modelId.trim()
        val modelName = model.substringAfterLast('/').lowercase(Locale.ROOT)
        val reasoning = REASONING_MODEL_PREFIXES.any { modelName.startsWith(it) }
        val tokenField = if (reasoning) "max_completion_tokens" else "max_tokens"
        var maxTokens = resolvedMaxTokensByEndpoint[cacheKey] ?: DEFAULT_INITIAL_MAX_TOKENS
        while (true) {
            val body = JSONObject().apply {
                put("model", model)
                put("messages", messages)
                if (!reasoning) put("temperature", 0.1)
                if (maxTokens != OMIT_MAX_TOKENS) put(tokenField, maxTokens)
                if (tools != null) {
                    put("tools", tools)
                    put("tool_choice", "auto")
                    put("parallel_tool_calls", true)
                }
            }
            val request = authorizedRequest(url, config).post(body.toString().toRequestBody(jsonMediaType)).build()
            try {
                val rawBody = executeCall(request)
                val choices = JSONObject(rawBody).optJSONArray("choices")
                    ?: throw RecognitionException("响应缺少 choices")
                val choice = choices.optJSONObject(0) ?: throw RecognitionException("响应 choices 为空")
                resolvedMaxTokensByEndpoint[cacheKey] = maxTokens
                return choice
            } catch (e: HttpStatusException) {
                maxTokens = resolveNextMaxTokens(e.statusCode, e.rawBody, maxTokens)
                    ?: throw RecognitionException(e.message.orEmpty(), e)
            }
        }
    }

    private fun authorizedRequest(url: String, config: AiEndpointConfig): Request.Builder =
        Request.Builder().url(url).header("Authorization", "Bearer ${config.apiKey.trim()}")

    private class HttpStatusException(val statusCode: Int, val rawBody: String) :
        Exception("HTTP $statusCode: ${rawBody.take(180).replace('\n', ' ')}")

    private class ResponseReadException(cause: IOException) : IOException(cause.message, cause)

    private suspend fun executeCall(request: Request): String {
        val delays = retryDelaysMs.iterator()
        while (true) {
            try {
                return executeSingleCall(request)
            } catch (e: IOException) {
                if (!delays.hasNext()) {
                    if (e is ResponseReadException) throw RecognitionException("读取响应失败：${e.message}", e.cause)
                    throw RecognitionException("网络异常：${e.message ?: "请检查网络或 Base URL"}", e)
                }
                client.connectionPool.evictAll()
                delay(delays.next())
            }
        }
    }

    private suspend fun executeSingleCall(request: Request): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive) return
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val rawBody = try {
                        it.body?.string().orEmpty()
                    } catch (e: IOException) {
                        if (!cont.isActive) return
                        cont.resumeWithException(ResponseReadException(e))
                        return
                    }
                    if (!cont.isActive) return
                    if (it.isSuccessful) cont.resume(rawBody)
                    else cont.resumeWithException(HttpStatusException(it.code, rawBody))
                }
            }
        })
    }

    companion object {
        internal const val DEFAULT_INITIAL_MAX_TOKENS = 65536
        private const val OMIT_MAX_TOKENS = -1
        private val FALLBACK_MAX_TOKENS = listOf(32768, 16384, 8192, 4096)
        private val DEFAULT_RETRY_DELAYS_MS = listOf(1500L, 3000L)
        private val REASONING_MODEL_PREFIXES = listOf("o1", "o3", "o4", "gpt-5")
        private const val RED_16X16_PNG_BASE64 =
            "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAFklEQVR42mP4z8BAEmIY1TCqYfhqAACQ+f8B8u7oVwAAAABJRU5ErkJggg=="
        private val TOKEN_LIMIT_ERROR_KEYWORDS = listOf(
            "max_tokens", "max_completion_tokens", "max_output_tokens", "output token", "output_tokens",
            "completion token", "completion_tokens"
        )
        private val TOKEN_LIMIT_PATTERNS = listOf(
            Regex("""(?:\[\s*1\s*,\s*|between\s+1\s+and\s+|from\s+1\s+to\s+)(\d{4,6})""", RegexOption.IGNORE_CASE),
            Regex(
                """(?:<=|less\s+than\s+or\s+equal\s+to|at\s+most|not\s+exceed|exceeds?(?:\s+the)?(?:\s+maximum)?(?:\s+limit)?(?:\s+of)?|maximum(?:\s+allowed)?(?:\s+value)?(?:\s+is|\s+of|:)?|max(?:\s+allowed)?(?:\s+is|:)?|limit(?:\s+of|\s+is|:)?|>)\s*(\d{4,6})""",
                RegexOption.IGNORE_CASE
            )
        )

        private fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
            .retryOnConnectionFailure(true)
            .build()

        internal fun resolveNextMaxTokens(statusCode: Int, rawBody: String, currentMaxTokens: Int): Int? {
            if ((statusCode != 400 && statusCode != 422) || currentMaxTokens <= 0) return null
            val lower = rawBody.lowercase(Locale.ROOT)
            if (TOKEN_LIMIT_ERROR_KEYWORDS.none { it in lower }) return null

            for (pattern in TOKEN_LIMIT_PATTERNS) {
                for (match in pattern.findAll(rawBody)) {
                    val cap = match.groupValues[1].toIntOrNull() ?: continue
                    if (cap in 1024 until currentMaxTokens) return cap
                }
            }
            return FALLBACK_MAX_TOKENS.firstOrNull { it < currentMaxTokens } ?: OMIT_MAX_TOKENS
        }

        internal fun isRedColorReply(reply: String): Boolean {
            val normalized = reply.trim().lowercase(Locale.ROOT)
            return listOf("红", "red", "crimson", "scarlet", "赤").any { it in normalized }
        }
    }
}
