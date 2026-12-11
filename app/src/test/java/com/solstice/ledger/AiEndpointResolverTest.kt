package com.solstice.ledger

import com.solstice.ledger.core.ai.AiEndpointResolver
import com.solstice.ledger.core.ai.OpenAiCompatibleClient
import com.solstice.ledger.core.model.AiEndpointConfig
import com.solstice.ledger.core.model.AiProtocol
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.feature.autocapture.NotificationPreFilter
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
            AiEndpointResolver.resolveChatUrl("https://api.deepseek.com")
        )
        assertEquals(
            "https://api.deepseek.com/v1/models",
            AiEndpointResolver.resolveModelsUrl("https://api.deepseek.com")
        )

        // 省略协议头与本地 Ollama
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl("api.openai.com")
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl("localhost:11434")
        )

        // 已含 /v1 或自定义版本路径（通义 DashScope / 智谱 v4）
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl("https://dashscope.aliyuncs.com/compatible-mode/v1")
        )
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/models",
            AiEndpointResolver.resolveModelsUrl("https://open.bigmodel.cn/api/paas/v4")
        )

        // 末尾显式 / 不强插 /v1
        assertEquals(
            "https://proxy.example.com/custom/chat/completions",
            AiEndpointResolver.resolveChatUrl("https://proxy.example.com/custom/")
        )

        // 已粘贴完整 /chat/completions 地址
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            AiEndpointResolver.resolveChatUrl("https://api.openai.com/v1/chat/completions")
        )
        assertEquals(
            "https://api.openai.com/v1/models",
            AiEndpointResolver.resolveModelsUrl("https://api.openai.com/v1/chat/completions")
        )

        // 末尾 # 强制原样路径
        assertEquals(
            "https://gateway.example.com/my/raw-chat",
            AiEndpointResolver.resolveChatUrl("https://gateway.example.com/my/raw-chat#")
        )
    }

    @Test
    fun `parseModelList sorts distinct model ids from data, models and top level arrays`() {
        val expected = listOf("alpha", "beta")
        assertEquals(expected, AiEndpointResolver.parseModelList("""{"data":[{"id":"beta"},{"id":"alpha"}]}"""))
        assertEquals(expected, AiEndpointResolver.parseModelList("""{"models":[{"name":"models/beta"},"models/alpha"]}"""))
        assertEquals(expected, AiEndpointResolver.parseModelList("""["models/beta",{"id":"models/alpha"},"beta"]"""))
    }

    @Test
    fun `multimodal color validation and config signature detect edits accurately`() {
        assertTrue(OpenAiCompatibleClient.isRedColorReply("红色"))
        assertTrue(OpenAiCompatibleClient.isRedColorReply("Red."))
        assertTrue(OpenAiCompatibleClient.isRedColorReply("这是红颜色"))
        assertFalse(OpenAiCompatibleClient.isRedColorReply("蓝色"))
        assertFalse(OpenAiCompatibleClient.isRedColorReply("I cannot see images"))

        val base = AiEndpointConfig(baseUrl = "https://example.com", apiKey = "key-1", modelId = "model-a")
        val sameWithWhitespace = base.copy(baseUrl = " https://example.com ", apiKey = "key-1 ", modelId = " model-a")
        val changedModel = base.copy(modelId = "model-b")
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, AiProtocol.fromName("legacy-protocol"))
        assertEquals(base.signature(), sameWithWhitespace.signature())
        assertNotEquals(base.signature(), changedModel.signature())
    }

    @Test
    fun `prefix currency bank formats pass prefilter`() {
        val settings = AiSettings(listenerEnabled = true)
        val rmbPrefix = RawNotificationInput("cmb.pb", "招商银行", "k1", 1000L, "动账提醒", "您尾号1234储蓄卡消费RMB 18.90")
        val cnyPrefix = RawNotificationInput("com.icbc", "工行", "k2", 1000L, "工行", "尾号8899支出人民币128.50")
        val usdPrefix = RawNotificationInput("com.bank", "银行", "k3", 1000L, "信用卡", "尾号5566已扣USD 9.99")

        assertTrue(NotificationPreFilter.evaluate(rmbPrefix, settings).allowed)
        assertTrue(NotificationPreFilter.evaluate(cnyPrefix, settings).allowed)
        assertTrue(NotificationPreFilter.evaluate(usdPrefix, settings).allowed)
    }

    @Test
    fun `occurredAtText parser handles standard datetime formats`() {
        assertNotNull(LedgerTimeFormatters.parseOccurredAtText("2026-12-09 21:53"))
        assertNotNull(LedgerTimeFormatters.parseOccurredAtText("2026/12/09 21:53:42"))
        assertNull(LedgerTimeFormatters.parseOccurredAtText(""))
        assertNull(LedgerTimeFormatters.parseOccurredAtText("invalid-date"))
    }

    @Test
    fun `adaptive max_tokens uses provider cap then descending limits and finally omits the field`() {
        assertEquals(
            8192,
            OpenAiCompatibleClient.resolveNextMaxTokens(400, "the valid range of max_tokens is [1, 8192]", 16384)
        )
        assertEquals(
            4096,
            OpenAiCompatibleClient.resolveNextMaxTokens(400, "max_completion_tokens must not exceed 4096", 16384)
        )
        assertEquals(
            2048,
            OpenAiCompatibleClient.resolveNextMaxTokens(400, "max_tokens must be > 1 and <= 2048", 4096)
        )
        val error = "max_tokens exceeded"
        val steps = listOf(65536, 32768, 16384, 8192, 4096, 2048, 1024, -1)
        for ((current, next) in steps.zipWithNext()) {
            assertEquals(next, OpenAiCompatibleClient.resolveNextMaxTokens(422, error, current))
        }
        assertNull(OpenAiCompatibleClient.resolveNextMaxTokens(400, error, -1))
        assertNull(OpenAiCompatibleClient.resolveNextMaxTokens(500, error, 16384))
        assertNull(OpenAiCompatibleClient.resolveNextMaxTokens(400, "invalid model", 16384))
    }
}
