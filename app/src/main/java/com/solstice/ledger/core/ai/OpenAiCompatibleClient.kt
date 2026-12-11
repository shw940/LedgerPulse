package com.solstice.ledger.core.ai

import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.log.LogSanitizer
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
    private val retryDelaysMs: List<Long>? = null
) : OpenAiChatTransport {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val unsupportedJson = ConcurrentHashMap.newKeySet<Pair<String, Boolean>>()
    private val discoveredMaxTokensCap = ConcurrentHashMap<String, Int>()

    override suspend fun chatText(
        systemPrompt: String,
        userText: String,
        configOverride: AiEndpointConfig?,
        options: ChatRequestOptions
    ): String = chatForText(configOverride ?: settingsProvider().modelConfig, systemPrompt, userText, options)

    override suspend fun chatVision(
        systemPrompt: String,
        userPrompt: String,
        images: List<ImagePayload>,
        configOverride: AiEndpointConfig?,
        options: ChatRequestOptions
    ): String {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", userPrompt))
        for (image in images) {
            val imageUrl = JSONObject().put("url", "data:${image.mimeType};base64,${image.base64}")
            content.put(JSONObject().put("type", "image_url").put("image_url", imageUrl))
        }
        return chatForText(configOverride ?: settingsProvider().modelConfig, systemPrompt, content, options)
    }

    private suspend fun chatForText(config: AiEndpointConfig, systemPrompt: String, userContent: Any, options: ChatRequestOptions): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userContent))
        val vision = userContent is JSONArray
        val metadata = "模型=${LogSanitizer.withoutSecret(config.modelId, config.apiKey)} vision=$vision"
        val started = System.nanoTime()
        fun elapsedMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        try {
            val choice = postChat(config, messages, options, vision)
            val text = readChatContent(choice)
            AppLogger.i("AI", "postChat 成功 $metadata 耗时=${elapsedMs()}ms")
            return text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("AI", "postChat 失败 $metadata 耗时=${elapsedMs()}ms 原因=${failureSummary(e)}")
            throw e
        }
    }

    private fun readChatContent(choice: JSONObject): String {
        when (choice.optNonNullString("finish_reason")) {
            "length" -> throw RecognitionException("模型输出被长度截断 (finish_reason=length)")
            "content_filter" -> throw RecognitionException("模型输出被内容过滤 (finish_reason=content_filter)")
        }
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

        throw RecognitionException("模型返回空内容")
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
    }.onSuccess { AppLogger.i("AI", "模型列表获取成功 数量=${it.size}") }
        .onFailure { AppLogger.w("AI", "模型列表获取失败：${failureSummary(it)}") }

    override suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String> = connectionResult {
        val reply = chatVision(
            systemPrompt = "你是图像颜色识别助手，请直接识别图片颜色，不要多余解释。",
            userPrompt = "这张纯色图片是什么颜色？只回复一个颜色词（如：红、蓝、绿）。",
            images = listOf(ImagePayload(RED_16X16_PNG_BASE64, "image/png")),
            configOverride = config,
            options = ChatRequestOptions(maxTokens = 64)
        )
        if (!isRedColorReply(reply)) {
            throw RecognitionException("未通过多模态校验（模型回复：${reply.take(24)}），请选择支持图像识别的多模态模型")
        }
        "多模态连接通过（${config.modelId}）"
    }.onSuccess { AppLogger.i("AI", "多模态连接验证成功") }
        .onFailure { AppLogger.w("AI", "多模态连接验证失败：${failureSummary(it)}") }

    // HTTP 错误消息和 JSON 解析异常可能回显请求或响应正文。
    private fun failureSummary(error: Throwable): String = when (val cause = error.cause ?: error) {
        is HttpStatusException -> "HTTP ${cause.statusCode}"
        is org.json.JSONException -> "响应 JSON 格式错误"
        is RecognitionException -> "配置或响应内容未通过校验"
        else -> cause.javaClass.simpleName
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
        options: ChatRequestOptions,
        vision: Boolean
    ): JSONObject {
        if (config.baseUrl.isBlank()) throw RecognitionException("未配置 Base URL")
        if (config.apiKey.isBlank()) throw RecognitionException("未配置 API Key")
        if (config.modelId.isBlank()) throw RecognitionException("未配置模型名称")
        val url = AiEndpointResolver.resolveChatUrl(config.baseUrl)
        val cacheKey = config.signature()
        val model = config.modelId.trim()
        val modelName = model.substringAfterLast('/').lowercase(Locale.ROOT)
        val openAiReasoning = OPENAI_REASONING_PREFIXES.any(modelName::startsWith)
        val reasoning = openAiReasoning || OTHER_REASONING_PREFIXES.any(modelName::startsWith)
        val tokenField = if (openAiReasoning) "max_completion_tokens" else "max_tokens"
        val budget = if (reasoning) (options.maxTokens * 4L).coerceIn(1024L, 16384L).toInt() else options.maxTokens
        val cachedCap = discoveredMaxTokensCap[cacheKey]
        var maxTokens = when {
            cachedCap == null -> budget
            cachedCap == OMIT_TOKEN_FIELD -> OMIT_TOKEN_FIELD
            else -> minOf(budget, cachedCap)
        }
        var staticTokenCapStepped = false
        val timeout = options.callTimeoutSeconds
        val http = timeout?.let {
            client.newBuilder().readTimeout(it, TimeUnit.SECONDS).callTimeout(it, TimeUnit.SECONDS).build()
        } ?: client
        val delays = if (timeout == null) (retryDelaysMs ?: DEFAULT_RETRY_DELAYS_MS).iterator()
            else (retryDelaysMs?.take(1) ?: listOf(1000L)).iterator()
        val modalityKey = cacheKey to vision
        var sendJson = options.responseFormat == ResponseFormatMode.JSON_OBJECT && modalityKey !in unsupportedJson
        while (true) {
            val body = JSONObject().apply {
                put("model", model)
                put("messages", messages)
                if (!reasoning) put("temperature", 0.1)
                if (maxTokens != OMIT_TOKEN_FIELD) put(tokenField, maxTokens)
                if (sendJson) put("response_format", JSONObject().put("type", "json_object"))
            }
            val request = authorizedRequest(url, config).post(body.toString().toRequestBody(jsonMediaType)).build()
            try {
                val rawBody = executeCall(request, http, delays)
                val choices = JSONObject(rawBody).optJSONArray("choices")
                    ?: throw RecognitionException("响应缺少 choices")
                val choice = choices.optJSONObject(0) ?: throw RecognitionException("响应 choices 为空")
                if (staticTokenCapStepped) {
                    discoveredMaxTokensCap.merge(cacheKey, maxTokens) { existing, next ->
                        if (existing == OMIT_TOKEN_FIELD || next == OMIT_TOKEN_FIELD) OMIT_TOKEN_FIELD
                        else minOf(existing, next)
                    }
                }
                return choice
            } catch (e: HttpStatusException) {
                if (sendJson && e.statusCode in setOf(400, 422) && FORMAT_FIELD.containsMatchIn(e.rawBody) &&
                    UNSUPPORTED_PARAMETER.containsMatchIn(e.rawBody)) {
                    unsupportedJson.add(modalityKey)
                    sendJson = false
                    AppLogger.w("AI", "HTTP ${e.statusCode} 不支持 json_object，降级重试 vision=$vision")
                    continue
                }
                val isContextWindow = CONTEXT_WINDOW_ERROR.containsMatchIn(e.rawBody)
                val nextTokens = resolveNextMaxTokens(e.statusCode, e.rawBody, maxTokens)
                    ?: throw RecognitionException(e.message.orEmpty(), e)
                AppLogger.w("AI", "HTTP ${e.statusCode} 调整 $tokenField：$maxTokens → ${if (nextTokens == OMIT_TOKEN_FIELD) "省略" else nextTokens.toString()}")
                maxTokens = nextTokens
                if (!isContextWindow) {
                    staticTokenCapStepped = true
                }
            } catch (e: org.json.JSONException) {
                throw RecognitionException("接口返回了无效 JSON", e)
            }
        }
    }

    private fun authorizedRequest(url: String, config: AiEndpointConfig): Request.Builder =
        try {
            Request.Builder().url(url).header("Authorization", "Bearer ${config.apiKey.trim()}")
        } catch (e: IllegalArgumentException) {
            throw RecognitionException("Base URL 或请求凭据格式无效", e)
        }

    private class HttpStatusException(val statusCode: Int, val rawBody: String) :
        Exception("HTTP $statusCode: ${rawBody.take(180).replace('\n', ' ')}")

    private class ResponseReadException(cause: IOException) : IOException(cause.message, cause)

    private suspend fun executeCall(
        request: Request,
        http: OkHttpClient = client,
        delays: Iterator<Long> = (retryDelaysMs ?: DEFAULT_RETRY_DELAYS_MS).iterator()
    ): String {
        while (true) {
            try {
                return executeSingleCall(request, http)
            } catch (e: IOException) {
                if (!delays.hasNext()) {
                    if (e is ResponseReadException) throw RecognitionException("读取响应失败：${e.message}", e.cause)
                    throw RecognitionException("网络异常：${e.message ?: "请检查网络或 Base URL"}", e)
                }
                http.connectionPool.evictAll()
                val delayMs = delays.next()
                AppLogger.w("AI", "网络请求重试 等待=${delayMs}ms 原因=${e.javaClass.simpleName}")
                delay(delayMs)
            }
        }
    }

    private suspend fun executeSingleCall(request: Request, http: OkHttpClient): String = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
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
        private const val OMIT_TOKEN_FIELD = -1
        private val FALLBACK_TOKEN_LIMITS = listOf(32768, 16384, 8192, 4096, 2048, 1024)
        private val DEFAULT_RETRY_DELAYS_MS = listOf(1500L, 3000L)
        private val OPENAI_REASONING_PREFIXES = listOf("o1", "o3", "o4", "gpt-5")
        private val OTHER_REASONING_PREFIXES = listOf("deepseek-reasoner", "deepseek-r1", "qwq")
        private val UNSUPPORTED_PARAMETER = Regex("unsupported|not supported|does not support|not support|unknown|unrecognized|not permitted|not allowed|不支持|不允许|未知", RegexOption.IGNORE_CASE)
        private val FORMAT_FIELD = Regex("""response_format|json_object""", RegexOption.IGNORE_CASE)
        private val CONTEXT_WINDOW_ERROR = Regex(
            """context\s*(?:length|window|limit)|maximum\s+context|prompt\s*(?:length|tokens)|input\s*(?:\(\d+\)|tokens)""",
            RegexOption.IGNORE_CASE
        )
        private const val RED_16X16_PNG_BASE64 =
            "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAFklEQVR42mP4z8BAEmIY1TCqYfhqAACQ+f8B8u7oVwAAAABJRU5ErkJggg=="
        private val TOKEN_LIMIT_ERROR_KEYWORDS = listOf(
            "max_tokens", "max_completion_tokens", "max_output_tokens", "output token", "output_tokens",
            "completion token", "completion_tokens"
        )
        private val TOKEN_LIMIT_PATTERNS = listOf(
            Regex("""(?:\[\s*1\s*,\s*|between\s+1\s+and\s+|from\s+1\s+to\s+)(\d{1,9})""", RegexOption.IGNORE_CASE),
            Regex(
                """(?:<=|less\s+than\s+or\s+equal\s+to|at\s+most|not\s+exceed|exceeds?(?:\s+the)?(?:\s+maximum)?(?:\s+limit)?(?:\s+of)?|maximum(?:\s+allowed)?(?:\s+value)?(?:\s+is|\s+of|:)?|max(?:\s+allowed)?(?:\s+is|:)?|limit(?:\s+of|\s+is|:)?)\s*(\d{1,9})""",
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

            val cap = advertisedTokenCap(rawBody, currentMaxTokens)
            if (cap != null) return cap
            if (!TOKEN_LIMIT_ERROR.containsMatchIn(rawBody)) return null
            return FALLBACK_TOKEN_LIMITS.firstOrNull { it < currentMaxTokens } ?: OMIT_TOKEN_FIELD
        }

        private val TOKEN_LIMIT_ERROR = Regex("exceed|too (many|large|high)|maximum|out of range|超限|超过", RegexOption.IGNORE_CASE)

        private fun advertisedTokenCap(rawBody: String, currentMaxTokens: Int): Int? {
            for (pattern in TOKEN_LIMIT_PATTERNS) {
                for (match in pattern.findAll(rawBody)) {
                    val cap = match.groupValues[1].toIntOrNull() ?: continue
                    if (cap in 1 until currentMaxTokens) return cap
                }
            }
            return null
        }

        internal fun isRedColorReply(reply: String): Boolean {
            val normalized = reply.trim().lowercase(Locale.ROOT)
            return listOf("红", "red", "crimson", "scarlet", "赤").any { it in normalized }
        }
    }
}
