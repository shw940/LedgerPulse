package com.solstice.ledger.feature.importing

import com.solstice.ledger.core.ai.ChatRequestOptions
import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.OpenAiChatTransport
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.ResponseFormatMode
import com.solstice.ledger.core.ai.TxExtract
import com.solstice.ledger.core.ai.TxExtractCodec
import com.solstice.ledger.core.ai.optNullableString
import com.solstice.ledger.core.ai.parseProtocolObject
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.UserMemory
import org.json.JSONObject

class BatchAiExtractor(
    private val transport: OpenAiChatTransport,
    private val settingsProvider: () -> AiSettings,
    private val memoriesProvider: suspend () -> List<UserMemory> = { emptyList() }
) : BatchTransactionExtractor {
    override suspend fun extractBatchFromTextChunk(
        chunkText: String, headerHint: String, sourceLabel: String
    ): BatchExtractionResult {
        val rows = chunkText.lineSequence().filter { it.isNotBlank() }.toList()
        if (rows.isEmpty()) return BatchExtractionResult(emptyList(), settingsProvider().modelConfig.modelId)
        return extract(sourceLabel, rows.size) { user, settings ->
            val numbered = rows.mapIndexed { index, row -> "[#${index + 1}] $row" }.joinToString("\n")
            transport.chatText(SYSTEM_PROMPT, "$user\n表头：$headerHint\n$numbered", settings.modelConfig, OPTIONS)
        }
    }

    override suspend fun extractBatchFromImages(images: List<ImagePayload>, sourceLabel: String): BatchExtractionResult {
        if (images.isEmpty()) throw RecognitionException("未提供待识别图片")
        return extract(sourceLabel, null) { user, settings ->
            transport.chatVision(SYSTEM_PROMPT, user, images, settings.modelConfig, OPTIONS)
        }
    }

    private suspend fun extract(
        source: String, expectedRows: Int?, request: suspend (String, AiSettings) -> String
    ): BatchExtractionResult {
        val settings = settingsProvider()
        val memories = memoriesProvider()
        val now = System.currentTimeMillis()
        val user = JSONObject().put("source", source).put("reference_date", LedgerTimeFormatters.formatFullDateTime(now))
            .put("user_options", TxExtractCodec.userOptions(settings)).put("memories", TxExtractCodec.formatMemoriesForPrompt(memories))
        return parseBatchExtractionJson(request(user.toString(), settings), now, settings.modelConfig.modelId, expectedRows, settings, memories)
    }

    companion object {
        private val OPTIONS = ChatRequestOptions(ResponseFormatMode.JSON_OBJECT, maxTokens = 8192)
        private val SYSTEM_PROMPT = """
            提取文本或图片中的每一笔交易，文本按 [#编号] 逐行返回，图片按出现顺序从 1 编号。
            仅输出 JSON 对象 {"v":1,"records":[{"row_ref":1,"action":"IMPORT","skip_reason":null,"transaction":{}}]}。
            真实支出与收入用 IMPORT，退款记为 INCOME 的退款收入。内部互转、还款、提现充值、取消交易和汇总行用 SKIP，
            保留可见交易信息并填跳过原因，无交易信息时 transaction 可为 null。图片中没有交易时返回空 records。
            ${TxExtractCodec.fieldSpec}
        """.trimIndent()

        internal fun parseBatchExtractionJson(
            content: String, defaultTime: Long, tag: String, expectedRows: Int? = null,
            settings: AiSettings = AiSettings(), memories: List<UserMemory> = emptyList()
        ): BatchExtractionResult {
            val records = parseProtocolObject(content).optJSONArray("records") ?: throw RecognitionException("缺少批量记录 records")
            val seen = mutableSetOf<Int>()
            val result = buildList {
                for (i in 0 until records.length()) {
                    val row = records.optJSONObject(i) ?: throw RecognitionException("无效批导记录")
                    val ref = row.optString("row_ref").toIntOrNull()
                    if (ref == null || ref < 1 || (expectedRows != null && ref > expectedRows)) {
                        throw RecognitionException("无效行号 row_ref")
                    }
                    if (expectedRows != null && !seen.add(ref)) continue
                    val status = when (row.optNullableString("action")) {
                        "IMPORT" -> BatchCandidateStatus.VALID
                        "SKIP" -> BatchCandidateStatus.SKIPPED
                        else -> throw RecognitionException("无效批导动作 action")
                    }
                    val transaction = row.optJSONObject("transaction")
                    val raw = if (transaction == null && status == BatchCandidateStatus.SKIPPED && row.isNull("transaction")) TxExtract()
                        else TxExtractCodec.parse(
                            obj = transaction ?: throw RecognitionException("缺少 transaction"),
                            referenceTimeMillis = defaultTime,
                            allowNonPositiveAmount = status == BatchCandidateStatus.SKIPPED
                        )
                    val tx = TxExtractCodec.enrichWithMemories(raw, memories, settings, autoCategorize = true)
                    val amount = if (status == BatchCandidateStatus.VALID) tx.requireAmount() else tx.amountMinor ?: 0L
                    add(RawBatchRecord(
                        status = status, skipReason = row.optNullableString("skip_reason").orEmpty(), transactionType = tx.transactionType,
                        amountMinor = amount, currency = tx.currency, merchant = tx.merchant, categoryPrimary = tx.categoryPrimaryRaw,
                        categorySecondary = tx.categorySecondaryRaw, items = tx.items, purchasePlatform = tx.purchasePlatform,
                        paymentMethod = tx.paymentMethod, orderNo = tx.orderNo, occurredAt = tx.occurredAtMillis ?: defaultTime, note = tx.note
                    ))
                }
            }
            if (expectedRows != null && expectedRows > 0 && seen.size * 2 < expectedRows) {
                throw RecognitionException("批导仅返回 ${seen.size}/$expectedRows 行，请重试此分片")
            }
            return BatchExtractionResult(result, tag)
        }
    }
}
