package com.solstice.ledger

import com.solstice.ledger.domain.capture.NotificationPreFilter
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.AiProtocol
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.matching.TransactionPipeline
import com.solstice.ledger.domain.recognition.AiEndpointResolver
import com.solstice.ledger.domain.recognition.ImagePayload
import com.solstice.ledger.domain.recognition.MultiProtocolAiRecognizer
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEndpointResolverTest {

    @Test
    fun `openai compatible resolves bare domain, version paths, trailing slash, full endpoint and hash override`() {
        // 裸域名自动补 /v1
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "https://api.deepseek.com", "deepseek-chat")
        )
        assertEquals(
            "https://api.deepseek.com/v1/models",
            AiEndpointResolver.resolveModelsUrl(AiProtocol.OPENAI_COMPATIBLE, "https://api.deepseek.com")
        )

        // 省略协议头与本地 Ollama
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "api.openai.com", "gpt-4o-mini")
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "localhost:11434", "qwen2.5")
        )

        // 已含 /v1 或自定义版本路径（通义 DashScope / 智谱 v4）
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus")
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/models",
            AiEndpointResolver.resolveModelsUrl(AiProtocol.OPENAI_COMPATIBLE, "https://open.bigmodel.cn/api/paas/v4")
        )

        // 末尾显式 / 不强插 /v1
        assertEquals(
            "https://proxy.example.com/custom/chat/completions",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "https://proxy.example.com/custom/", "m1")
        )

        // 已粘贴完整 /chat/completions 地址
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "https://api.openai.com/v1/chat/completions", "gpt-4o")
        )
        assertEquals(
            "https://api.openai.com/v1/models",
            AiEndpointResolver.resolveModelsUrl(AiProtocol.OPENAI_COMPATIBLE, "https://api.openai.com/v1/chat/completions")
        )

        // 末尾 # 强制原样路径
        assertEquals(
            "https://gateway.example.com/my/raw-chat",
            AiEndpointResolver.resolveChatUrl(AiProtocol.OPENAI_COMPATIBLE, "https://gateway.example.com/my/raw-chat#", "m1")
        )
    }

    @Test
    fun `gemini and anthropic resolve chat and models urls cleanly`() {
        // Gemini
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            AiEndpointResolver.resolveChatUrl(AiProtocol.GEMINI, "https://generativelanguage.googleapis.com", "gemini-2.5-flash")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            AiEndpointResolver.resolveChatUrl(AiProtocol.GEMINI, "https://generativelanguage.googleapis.com/v1beta", "models/gemini-2.5-flash")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models",
            AiEndpointResolver.resolveModelsUrl(AiProtocol.GEMINI, "https://generativelanguage.googleapis.com")
        )

        // Anthropic
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            AiEndpointResolver.resolveChatUrl(AiProtocol.ANTHROPIC, "https://api.anthropic.com", "claude-3-5-sonnet-latest")
        )
        assertEquals(
            "https://api.anthropic.com/v1/models",
            AiEndpointResolver.resolveModelsUrl(AiProtocol.ANTHROPIC, "https://api.anthropic.com/v1/messages")
        )
    }

    @Test
    fun `parseModelList handles openai, gemini and anthropic payload formats`() {
        val openaiJson = """{"object":"list","data":[{"id":"gpt-4o"},{"id":"gpt-4o-mini"}]}"""
        assertEquals(
            listOf("gpt-4o", "gpt-4o-mini"),
            AiEndpointResolver.parseModelList(AiProtocol.OPENAI_COMPATIBLE, openaiJson)
        )

        val geminiJson = """
            {
              "models": [
                {"name": "models/gemini-2.5-flash", "supportedGenerationMethods": ["generateContent"]},
                {"name": "models/text-embedding-004", "supportedGenerationMethods": ["embedContent"]},
                {"name": "models/gemini-2.5-pro", "supportedGenerationMethods": ["generateContent"]}
              ]
            }
        """.trimIndent()
        assertEquals(
            listOf("gemini-2.5-flash", "gemini-2.5-pro"),
            AiEndpointResolver.parseModelList(AiProtocol.GEMINI, geminiJson)
        )

        val anthropicJson = """{"data":[{"id":"claude-3-5-haiku-latest"},{"id":"claude-3-5-sonnet-latest"}]}"""
        assertEquals(
            listOf("claude-3-5-haiku-latest", "claude-3-5-sonnet-latest"),
            AiEndpointResolver.parseModelList(AiProtocol.ANTHROPIC, anthropicJson)
        )
    }

    @Test
    fun `multimodal color validation and config signature detect edits accurately`() {
        assertTrue(MultiProtocolAiRecognizer.isRedColorReply("红色"))
        assertTrue(MultiProtocolAiRecognizer.isRedColorReply("Red."))
        assertTrue(MultiProtocolAiRecognizer.isRedColorReply("这是红颜色"))
        assertFalse(MultiProtocolAiRecognizer.isRedColorReply("蓝色"))
        assertFalse(MultiProtocolAiRecognizer.isRedColorReply("I cannot see images"))

        val base = AiEndpointConfig(AiProtocol.GEMINI, "https://generativelanguage.googleapis.com", "key-1", "gemini-2.5-flash")
        val sameWithWhitespace = AiEndpointConfig(AiProtocol.GEMINI, " https://generativelanguage.googleapis.com ", "key-1 ", " gemini-2.5-flash")
        val changedModel = base.copy(modelId = "gemini-2.5-pro")
        assertEquals(base.signature(), sameWithWhitespace.signature())
        assertNotEquals(base.signature(), changedModel.signature())
    }

    @Test
    fun `gemini thought parts are excluded and prefix currency bank formats pass prefilter`() {
        val parts = JSONArray().apply {
            put(JSONObject().put("thought", true).put("text", "Thinking... maybe {\"bad\": 1}"))
            put(JSONObject().put("text", "{\"is_expense\": true, \"amount_minor\": 1890}"))
        }
        assertEquals(
            "{\"is_expense\": true, \"amount_minor\": 1890}",
            MultiProtocolAiRecognizer.extractGeminiAnswerParts(parts)
        )

        val settings = AiSettings(listenerEnabled = true)
        val rmbPrefix = RawNotificationInput("cmb.pb", "招商银行", "k1", 1000L, "动账提醒", "您尾号1234储蓄卡消费RMB 18.90")
        val cnyPrefix = RawNotificationInput("com.icbc", "工行", "k2", 1000L, "工行", "尾号8899支出人民币128.50")
        val usdPrefix = RawNotificationInput("com.bank", "银行", "k3", 1000L, "信用卡", "尾号5566已扣USD 9.99")

        assertTrue(NotificationPreFilter.evaluate(rmbPrefix, settings).allowed)
        assertTrue(NotificationPreFilter.evaluate(cnyPrefix, settings).allowed)
        assertTrue(NotificationPreFilter.evaluate(usdPrefix, settings).allowed)
    }

    @Test
    fun `occurredAtText parser handles standard datetime formats and multi-image preview passes batch`() = runTest {
        assertNotNull(MultiProtocolAiRecognizer.parseOccurredAtText("2026-12-09 21:53"))
        assertNotNull(MultiProtocolAiRecognizer.parseOccurredAtText("2026/12/09 21:53:42"))
        assertNull(MultiProtocolAiRecognizer.parseOccurredAtText(""))
        assertNull(MultiProtocolAiRecognizer.parseOccurredAtText("invalid-date"))

        val fake = FakeTransactionRecognizer()
        val pipeline = TransactionPipeline(
            store = InMemoryLedgerStore(),
            recognizer = fake,
            settingsProvider = { AiSettings(listenerEnabled = true) }
        )
        val preview = pipeline.extractScreenshotsPreview(
            listOf(
                ImagePayload("img1", "image/jpeg"),
                ImagePayload("img2", "image/jpeg")
            )
        )
        assertEquals(2, fake.lastScreenshotBatchSize)
        assertEquals("招商银行 *1234", preview.fundingAccount)
        assertEquals(1890L, preview.amountMinor)
    }

    @Test
    fun `adaptive max_tokens parses provider cap, steps down, and omits only on supported protocols`() {
        assertEquals(65536, MultiProtocolAiRecognizer.initialMaxTokensFor(AiProtocol.OPENAI_COMPATIBLE))
        assertEquals(65536, MultiProtocolAiRecognizer.initialMaxTokensFor(AiProtocol.GEMINI))
        assertEquals(64000, MultiProtocolAiRecognizer.initialMaxTokensFor(AiProtocol.ANTHROPIC))

        // 从区间提示解析具体上限 [1, 8192]
        assertEquals(
            8192,
            MultiProtocolAiRecognizer.resolveNextMaxTokens(
                AiProtocol.OPENAI_COMPATIBLE,
                400,
                """{"error":{"message":"Invalid max_tokens value, the valid range of max_tokens is [1, 8192]"}}""",
                65536
            )
        )
        // 从比较词解析上限 <= 16384
        assertEquals(
            16384,
            MultiProtocolAiRecognizer.resolveNextMaxTokens(
                AiProtocol.GEMINI,
                400,
                """{"error":{"message":"maxOutputTokens must not exceed 16384"}}""",
                65536
            )
        )
        // 无具体数字时阶梯降级 65536 -> 32768 -> ... -> 4096 -> -1(省略)
        assertEquals(
            32768,
            MultiProtocolAiRecognizer.resolveNextMaxTokens(
                AiProtocol.OPENAI_COMPATIBLE,
                422,
                """{"error":"max_completion_tokens is too large"}""",
                65536
            )
        )
        assertEquals(
            -1,
            MultiProtocolAiRecognizer.resolveNextMaxTokens(
                AiProtocol.OPENAI_COMPATIBLE,
                400,
                """{"error":"max_tokens exceeded"}""",
                4096
            )
        )
        // Anthropic 必须携带 max_tokens，不会回退到 -1
        assertNull(
            MultiProtocolAiRecognizer.resolveNextMaxTokens(
                AiProtocol.ANTHROPIC,
                400,
                """{"error":"max_tokens exceeded"}""",
                4096
            )
        )
        // 非 400/422 或无关错误不触发降级
        assertNull(
            MultiProtocolAiRecognizer.resolveNextMaxTokens(
                AiProtocol.OPENAI_COMPATIBLE,
                500,
                """{"error":"max_tokens error"}""",
                65536
            )
        )
    }
}
