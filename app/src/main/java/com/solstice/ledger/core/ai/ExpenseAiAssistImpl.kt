package com.solstice.ledger.core.ai

import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.ExtractedTransaction
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.UserMemory
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

class ExpenseAiAssistImpl(
    private val transport: OpenAiChatTransport,
    private val settingsProvider: () -> AiSettings,
    private val memoriesProvider: suspend () -> List<UserMemory> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis
) : ExpenseAiAssist {
    override suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction {
        AppLogger.i("Screenshot", "开始识图 张数=${images.size}")
        val result = try {
            recognizeScreenshots(images)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("Screenshot", "识图失败：${e.javaClass.simpleName}")
            throw e
        }
        val decision = when {
            result.isAmbiguous -> "AMBIGUOUS"
            result.isExpense -> "RECORD"
            else -> "REJECT"
        }
        AppLogger.i("Screenshot", "识图决策=$decision")
        return result
    }

    private suspend fun recognizeScreenshots(images: List<ImagePayload>): ExtractedTransaction {
        if (images.isEmpty()) throw RecognitionException("未提供待识别图片")
        val settings = settingsProvider()
        val now = clock()
        val memories = memoriesProvider()
        val user = JSONObject()
            .put("task", "请识别所选图片中的收支记录")
            .put("reference_date", LedgerTimeFormatters.formatFullDateTime(now))
            .put("user_options", TxExtractCodec.userOptions(settings))
            .put("memories", TxExtractCodec.formatMemoriesForPrompt(memories))
        val reply = transport.chatVision(SYSTEM_PROMPT, user.toString(), images, settings.modelConfig,
            ChatRequestOptions(ResponseFormatMode.JSON_OBJECT, maxTokens = 1536))
        val obj = parseProtocolObject(reply)
        val tag = settings.modelConfig.modelId
        when (obj.optNullableString("decision")) {
            "REJECT" -> return ExtractedTransaction(false, ignoreReason = obj.optNullableString("reason") ?: "未识别到有效收支记录", recognizerTag = tag)
            "AMBIGUOUS" -> return ExtractedTransaction(false, isAmbiguous = true,
                ignoreReason = (obj.optNullableString("reason") ?: "检测到多笔不同订单") + "。请分开选图识别", recognizerTag = tag)
            "RECORD" -> Unit
            else -> throw RecognitionException("无效识图决策 decision")
        }
        val raw = TxExtractCodec.parse(obj.optJSONObject("transaction") ?: throw RecognitionException("缺少 transaction"), now)
        val tx = TxExtractCodec.enrichWithMemories(raw, memories, settings, autoCategorize = true)
        return ExtractedTransaction(
            isExpense = true, transactionType = tx.transactionType, amountMinor = tx.requireAmount(),
            currency = tx.currency, merchant = tx.merchant, categoryPrimary = tx.categoryPrimaryRaw,
            categorySecondary = tx.categorySecondaryRaw, itemSummary = tx.itemSummary, note = tx.note,
            fundingAccount = tx.paymentMethod, orderNo = tx.orderNo, occurredAt = tx.occurredAtMillis ?: now, recognizerTag = tag
        )
    }

    companion object {
        private val SYSTEM_PROMPT = """
            综合截图中同一笔真实支出或收入的互补信息，重复的金额和商品只计一次。
            仅返回 JSON 对象 {"v":1,"decision":"RECORD","reason":null,"transaction":{}}。
            唯一交易用 RECORD。无交易用 REJECT。涉及多笔不同交易或无法确认同一订单用 AMBIGUOUS。
            后两者填简短中文 reason，transaction 为 null。
            ${TxExtractCodec.fieldSpec}
        """.trimIndent()
    }
}
