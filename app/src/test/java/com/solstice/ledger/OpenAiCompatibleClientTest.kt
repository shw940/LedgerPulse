package com.solstice.ledger

import com.solstice.ledger.core.ai.ExpenseAiAssistImpl
import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.OpenAiCompatibleClient
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.ChatRequestOptions
import com.solstice.ledger.core.ai.ResponseFormatMode
import com.solstice.ledger.core.ai.parseAiJsonObject
import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.UserMemory
import com.solstice.ledger.feature.importing.BatchAiExtractor
import com.solstice.ledger.feature.importing.BatchCandidateStatus
import com.solstice.ledger.feature.importing.BatchExtractionResult
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Base64

class OpenAiCompatibleClientTest {
    private val config = AiEndpointConfig(baseUrl = "https://ledger.invalid", apiKey = "test-key", modelId = "vision")
    private val settings = AiSettings(modelConfig = config)
    private val requests = mutableListOf<Request>()
    private val timeouts = mutableListOf<Pair<Int, Long>>()

    private fun client(
        retryDelays: List<Long> = emptyList(),
        reply: (Int) -> Pair<Int, String>
    ): OpenAiCompatibleClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            timeouts.add(chain.readTimeoutMillis() to chain.call().timeout().timeoutNanos())
            val (status, body) = reply(requests.lastIndex)
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("Test response")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        return OpenAiCompatibleClient({ settings }, http, retryDelays)
    }

    private fun requestJson(index: Int = 0): JSONObject {
        val buffer = Buffer()
        requireNotNull(requests[index].body).writeTo(buffer)
        return JSONObject(buffer.readUtf8())
    }

    private fun chatReply(content: String): String {
        val message = JSONObject().put("role", "assistant").put("content", content)
        return JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString()
    }

    @Test
    fun `chatText negotiates the cap and reuses it only for the same configuration`() = runTest {
        val client = client { index ->
            if (index == 1) 422 to """{"error":{"message":"valid range of max_tokens is [1, 2048]"}}"""
            else 200 to chatReply("完成")
        }
        for (limit in listOf(64, 4096, 1024, 4096)) client.chatText("规则", "交易", options = ChatRequestOptions(maxTokens = limit))
        assertEquals(listOf(64, 4096, 2048, 1024, 2048), requests.indices.map { requestJson(it).getInt("max_tokens") })
        for (model in listOf("provider/gpt-5", "o3-mini", "deepseek-reasoner", "deepseek-r1", "qwq")) {
            client.chatText("规则", "交易", config.copy(modelId = model), ChatRequestOptions(maxTokens = 6000))
            val body = requestJson(requests.lastIndex)
            val field = if (model in listOf("provider/gpt-5", "o3-mini")) "max_completion_tokens" else "max_tokens"
            assertEquals(16384, body.getInt(field))
            assertFalse(body.has("temperature"))
            client.chatText("s", "u", config.copy(modelId = model), ChatRequestOptions(maxTokens = 64))
            assertEquals(1024, requestJson(requests.lastIndex).getInt(field))
        }
    }

    @Test
    fun `unsupported JSON mode is cached per endpoint and modality`() = runTest {
        val client = client { if (it == 0) 400 to "response_format json_object unsupported" else 200 to chatReply("{}") }
        val options = ChatRequestOptions(ResponseFormatMode.JSON_OBJECT)
        client.chatText("s", "u", options = options)
        client.chatText("s", "u", options = options)
        client.chatVision("s", "u", listOf(ImagePayload("", "image/jpeg")), options = options)
        client.chatText("s", "u", config.copy(modelId = "other"), options)
        assertEquals(listOf(true, false, false, true, true), requests.indices.map { requestJson(it).has("response_format") })
        assertEquals("json_object", requestJson().getJSONObject("response_format").getString("type"))
    }

    @Test
    fun `multimodal connection requires the model to recognize the red test image`() = runTest {
        val client = client { index -> 200 to chatReply(if (index == 0) "红色" else "蓝色") }
        val draft = config.copy(modelId = "draft-model")

        assertTrue(client.testMultimodalConnection(draft).getOrThrow().contains(draft.modelId))
        val failure = client.testMultimodalConnection(draft).exceptionOrNull()
        assertTrue(failure is RecognitionException)
        assertTrue(failure!!.message.orEmpty().contains("未通过多模态校验（模型回复：蓝色）"))

        assertEquals(2, requests.size)
        for (i in requests.indices) {
            val body = requestJson(i)
            assertEquals(draft.modelId, body.getString("model"))
            assertEquals(64, body.getInt("max_tokens"))
            val parts = body.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
            val imagePart = parts.getJSONObject(1)
            assertEquals("image_url", imagePart.getString("type"))
            val url = imagePart.getJSONObject("image_url").getString("url")
            val prefix = "data:image/png;base64,"
            assertTrue(url.startsWith(prefix))
            val png = Base64.getDecoder().decode(url.removePrefix(prefix))
            val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            assertTrue(png.size >= 24)
            assertTrue(png.copyOfRange(0, 8).contentEquals(pngSignature))
            val ihdr = ByteBuffer.wrap(png, 16, 8)
            assertEquals(16, ihdr.int)
            assertEquals(16, ihdr.int)
        }
    }

    @Test
    fun `fetchModels gets the models endpoint with the draft bearer token`() = runTest {
        val client = client { 200 to """{"data":[{"id":"z-model"},{"id":"models/a-model"}]}""" }
        val draft = AiEndpointConfig(baseUrl = "https://models.invalid", apiKey = "draft-key", modelId = "")

        assertEquals(listOf("a-model", "z-model"), client.fetchModels(draft).getOrThrow())
        val request = requests.single()
        assertEquals("GET", request.method)
        assertEquals("https://models.invalid/v1/models", request.url.toString())
        assertEquals("Bearer draft-key", request.header("Authorization"))
    }

    @Test
    fun `screenshots travel in one request and preserve quantities and signed unit prices`() = runTest {
        val client = client {
            200 to chatReply("""
                {"v":1,"decision":"RECORD","transaction":{"amount":"17.00","merchant":"咖啡店","category_primary":"餐饮",
                 "category_secondary":"饮品","occurred_at":"12-09 08:45","card_last4":"1234","items":[
                   {"name":"美式","quantity":2,"kind":"ITEM","line_amount":"21"},
                   {"name":"打包费","quantity":1,"kind":"FEE","line_amount":"1"},
                   {"name":"店铺券","quantity":1,"kind":"DISCOUNT","line_amount":"5"}]}}
            """.trimIndent())
        }
        val assist = ExpenseAiAssistImpl(client, { settings }, {
            listOf(UserMemory(type = MemoryType.OWN_CARD_LAST4, matchKey = "1234", valuePrimary = "招行储蓄卡 *1234"))
        }, { LedgerTimeFormatters.parseOccurredAtText("2027-01-01")!! })
        val images = listOf(ImagePayload("YWJj", "image/jpeg"), ImagePayload("ZGVm", "image/png"))
        val result = assist.extractFromScreenshots(images)

        assertEquals(1, requests.size)
        val parts = requestJson().getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        assertEquals(3, parts.length())
        assertEquals("text", parts.getJSONObject(0).getString("type"))
        val urls = (1 until parts.length()).map { parts.getJSONObject(it).getJSONObject("image_url").getString("url") }
        assertEquals(listOf("data:image/jpeg;base64,YWJj", "data:image/png;base64,ZGVm"), urls)
        assertEquals(
            listOf(ExpenseItem("美式", 2, 1050L), ExpenseItem("打包费", 1, 100L), ExpenseItem("店铺券", 1, -500L)),
            result.items
        )
        assertEquals("咖啡店", result.merchant)
        assertEquals("招行储蓄卡 *1234", result.fundingAccount)
        assertEquals(1536, requestJson().getInt("max_tokens"))
        assertEquals(1700L, result.amountMinor)
        assertEquals(LedgerTimeFormatters.parseOccurredAtText("2026-12-09 08:45"), result.occurredAt)
        assertEquals(config.modelId, result.recognizerTag)
    }

    @Test
    fun `text batch includes memories and retains both valid and skipped records`() = runTest {
        val client = client {
            200 to chatReply("""
                {"v":1,"records":[
                  {"row_ref":1,"action":"IMPORT","transaction":{"amount":"17","merchant":"街角咖啡","occurred_at":"2026-12-10",
                   "items":[{"name":"优惠券","kind":"DISCOUNT","quantity":1,"line_amount":"5"}]}},
                  {"row_ref":2,"action":"SKIP","skip_reason":"零钱提现","transaction":{"amount":500}}
                ]}
            """.trimIndent())
        }
        val extractor = BatchAiExtractor(client, { settings }) {
            listOf(UserMemory(
                type = MemoryType.MERCHANT_CATEGORY,
                matchKey = "街角咖啡",
                valuePrimary = "餐饮",
                valueSecondary = "饮品"
            ))
        }
        val rows = "街角咖啡,17.00\n提现,500.00"
        val result = extractor.extractBatchFromTextChunk(rows, "商户,金额", "账单.csv")

        val messages = requestJson().getJSONArray("messages")
        assertFalse(messages.getJSONObject(0).getString("content").contains("街角咖啡"))
        assertEquals(8192, requestJson().getInt("max_tokens"))
        val text = messages.getJSONObject(1).getString("content")
        assertTrue(text.contains("商户,金额"))
        assertTrue(text.contains("账单.csv"))
        assertTrue(text.contains("[#1] 街角咖啡,17.00\n[#2] 提现,500.00"))
        assertEquals("饮品", result.records.first().categorySecondary)
        assertEquals(config.modelId, result.recognizerTag)
        assertEquals(
            listOf(BatchCandidateStatus.VALID, BatchCandidateStatus.SKIPPED),
            result.records.map { it.status }
        )
        val (coffee, transfer) = result.records
        assertEquals(1700L, coffee.amountMinor)
        assertEquals(listOf(ExpenseItem("优惠券", 1, -500L)), coffee.items)
        assertEquals(LedgerTimeFormatters.parseOccurredAtText("2026-12-10"), coffee.occurredAt)
        assertEquals("零钱提现", transfer.skipReason)
        assertEquals(50000L, transfer.amountMinor)
    }

    @Test
    fun `batch skips blank text, rejects missing images and propagates memory errors`() = runTest {
        val failure = IllegalStateException("无法读取用户记忆")
        val extractor = BatchAiExtractor(client { error("unexpected HTTP call") }, { settings }) { throw failure }

        val blank = extractor.extractBatchFromTextChunk("  ", "", "")
        assertEquals(BatchExtractionResult(emptyList(), config.modelId), blank)
        val missing = runCatching { extractor.extractBatchFromImages(emptyList(), "") }.exceptionOrNull()
        assertTrue(missing is RecognitionException)
        assertEquals("未提供待识别图片", missing!!.message)
        assertSame(failure, runCatching { extractor.extractBatchFromTextChunk("内容", "", "") }.exceptionOrNull())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `connection failures retry the same request`() = runTest {
        val client = client(retryDelays = listOf(1L)) { index ->
            if (index == 0) throw IOException("connection lost")
            200 to chatReply("完成")
        }

        assertEquals("完成", client.chatText("规则", "账单"))
        assertEquals(2, requests.size)
        assertEquals(requestJson(0).toString(), requestJson(1).toString())
    }

    @Test
    fun `json null fields never persist literal null and prefixed brackets do not break batch json`() = runTest {
        val rawBatch = """[说明] 以下是提取结果：{"v":1,"records":[{"row_ref":1,"action":"IMPORT","transaction":{"amount":12,"currency":null,"merchant":null,"payment_method":"招行卡 *1234","purchase_platform":null,"order_no":null,"note":null}}]}"""
        val parsed = BatchAiExtractor.parseBatchExtractionJson(rawBatch, defaultTime = 1_700_000_000_000L, tag = "test")
        assertEquals(1, parsed.records.size)
        val rec = parsed.records.single()
        assertEquals("CNY", rec.currency)
        assertEquals("", rec.merchant)
        assertEquals("招行卡 *1234", rec.paymentMethod)
        assertEquals("", rec.purchasePlatform)
        assertEquals("", rec.orderNo)
        assertEquals("", rec.note)

        val emptyClient = client {
            200 to """{"choices":[{"finish_reason":"length","message":{"role":"assistant","content":"partial","reasoning_content":null}}]}"""
        }
        val err = runCatching { emptyClient.chatText("规则", "账单") }.exceptionOrNull()
        assertTrue(err is RecognitionException)
        assertEquals("模型输出被长度截断 (finish_reason=length)", err!!.message)
    }
    @Test
    fun `vision distinguishes rejection ambiguity and invalid amount`() = runTest {
        var reply = """{"v":1,"decision":"REJECT","reason":"无交易"}"""
        val assist = ExpenseAiAssistImpl(client { 200 to chatReply(reply) }, { settings })
        val images = listOf(ImagePayload("", "image/jpeg"))
        assertEquals("无交易", assist.extractFromScreenshots(images).ignoreReason)
        reply = """{"v":1,"decision":"AMBIGUOUS"}"""
        assertTrue(assist.extractFromScreenshots(images).isAmbiguous)
        reply = """{"v":1,"decision":"RECORD","transaction":{"amount_minor":1200}}"""
        assertTrue(runCatching { assist.extractFromScreenshots(images) }.exceptionOrNull() is RecognitionException)
    }

    @Test
    fun `balanced scanner ignores braces in escaped strings and trailing prose`() {
        val obj = JSONObject().put("description", "括号 }{ 与引号 \" }").put("nested", JSONObject().put("count", 2))
        assertEquals(obj.toString(), parseAiJsonObject("说明 {不是对象} $obj 后记 {其他}").toString())
    }

    @Test
    fun `content filter rejects a nonempty response`() = runTest {
        val client = client { 200 to """{"choices":[{"finish_reason":"content_filter","message":{"content":"partial"}}]}""" }
        val error = runCatching { client.chatText("s", "u") }.exceptionOrNull()
        assertTrue(error is RecognitionException && "content_filter" in error.message.orEmpty())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `short timeout applies to read and call with one injected backoff`() = runTest {
        val client = client(listOf(17L, 29L)) { throw IOException("offline") }
        val failure = runCatching { client.chatText("s", "u", options = ChatRequestOptions(callTimeoutSeconds = 35L)) }.exceptionOrNull()
        assertTrue(failure is RecognitionException)
        assertEquals(listOf(35000 to 35_000_000_000L, 35000 to 35_000_000_000L), timeouts)
        assertEquals(17L, testScheduler.currentTime)
    }

    @Test
    fun `JSON numeric amount retains its exact decimal literal on Android`() {
        val obj = parseAiJsonObject("""{"amount":92233720368547758.07,"items":[{"line_amount":1.89e1}]}""")
        assertEquals("92233720368547758.07", obj.get("amount"))
        assertEquals("1.89e1", obj.getJSONArray("items").getJSONObject(0).get("line_amount"))
        assertEquals(Long.MAX_VALUE, com.solstice.ledger.core.model.MoneyFormatters.parseMajorToMinor(obj.getString("amount")))
    }

    @Test
    fun `context window error does not poison static cap while numberless static cap caches step-down`() = runTest {
        var step = 0
        val client = client {
            when (step++) {
                0 -> 400 to """{"error":{"message":"input (3500) + max_tokens (4096) exceeds context window 4096, max_tokens must be <= 596"}}"""
                1 -> 200 to chatReply("ok-context")
                2 -> 200 to chatReply("ok-next")
                3 -> 400 to """{"error":{"message":"max_tokens exceeded maximum allowed"}}"""
                4 -> 200 to chatReply("ok-stepped")
                else -> 200 to chatReply("ok-cached")
            }
        }
        assertEquals("ok-context", client.chatText("s", "big", options = ChatRequestOptions(maxTokens = 4096)))
        assertEquals("ok-next", client.chatText("s", "small", options = ChatRequestOptions(maxTokens = 4096)))
        val other = config.copy(modelId = "low-cap")
        assertEquals("ok-stepped", client.chatText("s", "u", other, ChatRequestOptions(maxTokens = 4096)))
        assertEquals("ok-cached", client.chatText("s", "u", other, ChatRequestOptions(maxTokens = 4096)))
        assertEquals(listOf(4096, 596, 4096, 4096, 2048, 2048), requests.indices.map { requestJson(it).getInt("max_tokens") })
    }

    @Test
    fun `protocol scanner recovers from unclosed leading brace and skips non-v1 example object`() {
        val raw = """参考格式 {未闭合 {"example":"ignore"} 结果：{"v":1,"decision":"REJECT","reason":"非账单"}"""
        val obj = com.solstice.ledger.core.ai.parseProtocolObject(raw)
        assertEquals(1, obj.getInt("v"))
        assertEquals("REJECT", obj.getString("decision"))
    }

}
