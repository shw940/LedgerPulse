package com.solstice.ledger

import com.solstice.ledger.core.ai.ExpenseAiAssistImpl
import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.OpenAiCompatibleClient
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.ToolCallRequest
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

    private fun client(
        retryDelays: List<Long> = emptyList(),
        reply: (Int) -> Pair<Int, String>
    ): OpenAiCompatibleClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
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
            if (index == 0) 400 to """{"error":{"message":"valid range of max_tokens is [1, 8192]"}}"""
            else 200 to chatReply("完成")
        }

        assertEquals("完成", client.chatText("规则", "第一笔"))
        assertEquals("完成", client.chatText("规则", "第二笔"))
        assertEquals("完成", client.chatText("规则", "第三笔", config.copy(modelId = "provider/gpt-5")))

        assertEquals(4, requests.size)
        assertEquals(listOf(65536, 8192, 8192), (0..2).map { requestJson(it).getInt("max_tokens") })
        assertEquals(0.1, requestJson().getDouble("temperature"), 0.0)
        assertFalse(requestJson().has("max_completion_tokens"))
        assertEquals("第一笔", requestJson(1).getJSONArray("messages").getJSONObject(1).getString("content"))
        val reasoning = requestJson(3)
        assertEquals("provider/gpt-5", reasoning.getString("model"))
        assertEquals(65536, reasoning.getInt("max_completion_tokens"))
        assertFalse(reasoning.has("max_tokens"))
        assertFalse(reasoning.has("temperature"))
    }

    @Test
    fun `chatWithTools sends parallel tools and returns all calls with their ids and arguments`() = runTest {
        val messages = JSONArray("""[{"role":"user","content":"查两笔账"}]""")
        val tools = JSONArray("""
            [{"type":"function","function":{"name":"lookup","parameters":{"type":"object"}}},
             {"type":"function","function":{"name":"total","parameters":{"type":"object"}}}]
        """)
        val client = client {
            200 to """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"call-a","type":"function","function":{"name":"lookup","arguments":"{\"id\":12}"}},
                  {"id":"call-b","type":"function","function":{"name":"total","arguments":"{}"}}
                ]}}]}
            """
        }

        val response = client.chatWithTools(messages, tools)
        val body = requestJson()
        assertEquals(messages.toString(), body.getJSONArray("messages").toString())
        assertEquals(tools.toString(), body.getJSONArray("tools").toString())
        assertEquals("auto", body.getString("tool_choice"))
        assertTrue(body.getBoolean("parallel_tool_calls"))
        assertEquals("", response.content)
        assertEquals(
            listOf(ToolCallRequest("call-a", "lookup", """{"id":12}"""), ToolCallRequest("call-b", "total", "{}")),
            response.toolCalls
        )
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
                {"is_expense":true,"amount_minor":1700,"merchant":"咖啡店","category_primary":"餐饮",
                 "category_secondary":"饮品","occurred_at_text":"2026-12-09 08:45","item_summary":[
                   {"name":"美式","quantity":2,"unit_price_minor":1050},
                   {"name":"打包费","quantity":1,"unit_price_minor":100},
                   {"name":"店铺券","quantity":1,"unit_price_minor":-500}]}
            """.trimIndent())
        }
        val assist = ExpenseAiAssistImpl(client) { settings }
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
        assertEquals(1700L, result.amountMinor)
        assertEquals(LedgerTimeFormatters.parseOccurredAtText("2026-12-09 08:45"), result.occurredAt)
        assertEquals(config.modelId, result.recognizerTag)
    }

    @Test
    fun `text batch includes memories and retains both valid and skipped records`() = runTest {
        val client = client {
            200 to chatReply("""
                {"records":[
                  {"status":"VALID","amount_minor":1700,"merchant":"街角咖啡","occurred_at_text":"2026-12-10",
                   "item_summary":[{"name":"优惠券","quantity":1,"unit_price_minor":-500}]},
                  {"status":"SKIPPED","skip_reason":"零钱提现","amount_minor":50000}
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
        assertTrue(messages.getJSONObject(0).getString("content").contains("街角咖啡→餐饮/饮品"))
        val text = messages.getJSONObject(1).getString("content")
        assertTrue(text.contains("商户,金额"))
        assertTrue(text.contains("账单.csv"))
        assertTrue(text.contains(rows))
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
        val rawBatch = """[说明] 以下是提取结果：{"records":[{"status":"VALID","amount_minor":1200,"currency":null,"merchant":null,"payment_method":null,"funding_account":"招行卡 *1234","purchase_platform":null,"order_no":null,"note":null}]}"""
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
            200 to """{"choices":[{"finish_reason":"length","message":{"role":"assistant","content":"","reasoning_content":null}}]}"""
        }
        val err = runCatching { emptyClient.chatText("规则", "账单") }.exceptionOrNull()
        assertTrue(err is RecognitionException)
        assertEquals("模型返回空内容 (finish_reason=length)", err!!.message)
    }
}
