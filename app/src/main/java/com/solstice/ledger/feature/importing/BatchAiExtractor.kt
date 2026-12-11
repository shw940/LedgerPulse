package com.solstice.ledger.feature.importing

import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.OpenAiChatTransport
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.optNonNullString
import com.solstice.ledger.core.ai.parseAiJsonObject
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory
import org.json.JSONArray
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

class BatchAiExtractor(
    private val transport: OpenAiChatTransport,
    private val settingsProvider: () -> AiSettings,
    private val memoriesProvider: suspend () -> List<UserMemory> = { emptyList() }
) : BatchTransactionExtractor {
    override suspend fun extractBatchFromTextChunk(
        chunkText: String,
        headerHint: String,
        sourceLabel: String
    ): BatchExtractionResult {
        val settings = settingsProvider()
        val config = settings.modelConfig
        if (chunkText.isBlank()) {
            return BatchExtractionResult(emptyList(), config.modelId)
        }
        val memories = memoriesProvider()
        val systemPrompt = buildBatchSystemPrompt(settings, memories, isVision = false)
        val userPayload = buildString {
            append("来源文件：").append(sourceLabel).append('\n')
            append("当前系统年份参考：").append(LocalDate.now().year).append('\n')
            if (headerHint.isNotBlank()) {
                append("表头列说明：").append(headerHint).append('\n')
            }
            append("以下为待提取的账单流水记录，请逐行识别并按要求输出严格 JSON：\n")
            append(chunkText)
        }
        val content = transport.chatText(systemPrompt, userPayload, config)
        return parseBatchExtractionJson(content, defaultTime = System.currentTimeMillis(), tag = config.modelId)
    }

    override suspend fun extractBatchFromImages(
        images: List<ImagePayload>,
        sourceLabel: String
    ): BatchExtractionResult {
        if (images.isEmpty()) {
            throw RecognitionException("未提供待识别图片")
        }
        val settings = settingsProvider()
        val config = settings.modelConfig
        val memories = memoriesProvider()
        val systemPrompt = buildBatchSystemPrompt(settings, memories, isVision = true)
        val userPrompt = "来源：$sourceLabel。当前系统年份参考：${LocalDate.now().year}。请识别图片中出现的【每一笔】收支记录，按要求输出严格 JSON。"
        val content = transport.chatVision(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            images = images,
            configOverride = config
        )
        return parseBatchExtractionJson(content, defaultTime = System.currentTimeMillis(), tag = config.modelId)
    }

    private fun buildBatchSystemPrompt(
        settings: AiSettings,
        memories: List<UserMemory>,
        isVision: Boolean
    ): String {
        val platformsHint = settings.allPurchasePlatforms().joinToString("、")
        val methodsHint = settings.allPaymentMethods().joinToString("、")
        val memoryHint = formatMemoriesHint(memories)
        val modeNote = if (isVision) {
            "用户上传了账单列表截图、消费小票或银行 PDF 账单页，一张图中可能包含 0 条、1 条或多条独立交易。"
        } else {
            "用户上传了微信/支付宝/银行导出的账单文本或表格分片，每一行通常对应一笔独立交易。"
        }
        return """
            你是专业批量记账解析引擎。$modeNote
            请逐笔提取【全部】可见交易记录，严禁遗漏，也不要把不同交易合并成一笔。
            核心规则：
            1. status 仅允许 "VALID" 或 "SKIPPED"：
               - "VALID"：真实消费支出（EXPENSE）、真实收入（INCOME），以及退款记录。
               - 退款记录必须标为 status="VALID"、transaction_type="INCOME"、category_primary="退款"、category_secondary 从（购物退款/消费返现/保险理赔）中选其一，不要尝试冲销其他行。
               - "SKIPPED"：零钱提现/充值、余额宝/理财通转入转出、本人账户互转、信用卡还款、交易已关闭/未付款/取消订单、汇总合计行等非真实收支，并在 skip_reason 填简短中文原因（如"零钱提现"、"信用卡还款"、"交易关闭"）。
            2. transaction_type 填 "EXPENSE" 或 "INCOME"。
            3. amount_minor 必须是正整数（最小货币单位，如 ¥18.90 -> 1890）；若该行无有效正数金额则忽略不输出。
            4. 分类（一级 + 二级）必须严格从以下层级选择：${CategoryTaxonomy.promptDescription()}；无法细分二级时 category_secondary 填 ""。
            5. 支付信息三要素：
               - merchant：具体收款商户或对方名称（优先真实品牌名而非"财付通"）。
               - purchase_platform：下单平台（参考：[$platformsHint]，未知填 ""）。
               - payment_method：真实资金支付方式（参考：[$methodsHint]；微信/支付宝调用银行卡扣款时填该银行卡而非微信零钱，未知填 ""）。
            6. occurred_at_text：优先输出 "YYYY-MM-DD HH:mm"（24 小时制）；若原账单只有日期无时分，输出 "YYYY-MM-DD"；若只有月日缺年份，结合当前系统年份补全；实在无日期时间填 ""。
            7. order_no：如原记录含交易单号/订单号请保留（用于本地判重），否则填 ""；note 可留简短补充（如原备注或商品概要），无则填 ""。
            8. item_summary：如账单明确列出商品、非零附加费（打包费/配送费，正数）或非零优惠抵扣（红包/满减，负数如 -500），填数组 [{"name":"...","quantity":1,"unit_price_minor":1890}]（忽略 0 元免费项，尽量使求和等于实付 amount_minor），否则填 []。$memoryHint
            仅输出严格 JSON 对象，不要输出任何额外解释或 markdown 标记：
            {
              "records": [
                {
                  "status": "VALID",
                  "skip_reason": "",
                  "transaction_type": "EXPENSE",
                  "amount_minor": 1890,
                  "currency": "CNY",
                  "merchant": "瑞幸咖啡",
                  "category_primary": "餐饮",
                  "category_secondary": "饮品",
                  "item_summary": [],
                  "purchase_platform": "微信小程序",
                  "payment_method": "招商银行储蓄卡 *1234",
                  "order_no": "",
                  "occurred_at_text": "2026-12-10 12:30",
                  "note": ""
                }
              ]
            }
            若本批没有任何交易记录，返回 {"records": []}。
        """.trimIndent()
    }

    private fun formatMemoriesHint(memories: List<UserMemory>): String {
        if (memories.isEmpty()) return ""
        val lines = memories
            .sortedByDescending { it.hitCount }
            .take(20)
            .map { mem ->
                when (mem.type) {
                    MemoryType.MERCHANT_CATEGORY -> {
                        val cat = if (mem.valueSecondary.isNotBlank()) "${mem.valuePrimary}/${mem.valueSecondary}" else mem.valuePrimary
                        "${mem.matchKey}→$cat"
                    }
                    MemoryType.MERCHANT_ALIAS -> "${mem.matchKey}别名=${mem.valuePrimary}"
                    MemoryType.OWN_CARD_LAST4 -> "尾号${mem.matchKey}=${mem.valuePrimary}"
                }
            }
        return "\n9. 用户历史偏好参考（命中时优先采用）：${lines.joinToString("；")}。"
    }

    companion object {
        internal fun parseBatchExtractionJson(
            content: String,
            defaultTime: Long,
            tag: String
        ): BatchExtractionResult {
            val stripped = content.trim()
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val recordsArray: JSONArray = run {
                if (stripped.startsWith("[") && stripped.endsWith("]")) {
                    val directArray = runCatching { JSONArray(stripped) }.getOrNull()
                    if (directArray != null && (0 until directArray.length()).all { directArray.optJSONObject(it) != null }) {
                        return@run directArray
                    }
                }
                val objStart = stripped.indexOf('{')
                val objEnd = stripped.lastIndexOf('}')
                if (objStart >= 0 && objEnd > objStart) {
                    val obj = runCatching { parseAiJsonObject(stripped) }.getOrNull()
                    val wrapped = obj?.optJSONArray("records")
                        ?: obj?.optJSONArray("items")
                        ?: obj?.optJSONArray("transactions")
                    if (wrapped != null) return@run wrapped
                }
                val arrEnd = stripped.lastIndexOf(']')
                if (arrEnd > 0) {
                    var idx = stripped.indexOf('[')
                    while (idx in 0 until arrEnd) {
                        val candidate = runCatching { JSONArray(stripped.substring(idx, arrEnd + 1)) }.getOrNull()
                        if (candidate != null && (0 until candidate.length()).all { candidate.optJSONObject(it) != null }) {
                            return@run candidate
                        }
                        idx = stripped.indexOf('[', idx + 1)
                    }
                }
                throw RecognitionException("模型未返回有效批量 JSON")
            }

            val parsed = ArrayList<RawBatchRecord>(recordsArray.length())
            for (i in 0 until recordsArray.length()) {
                val obj = recordsArray.optJSONObject(i) ?: continue
                val amountMinor = abs(obj.optLong("amount_minor", 0L))
                if (amountMinor <= 0L) continue

                val statusRaw = obj.optNonNullString("status", "VALID").trim().uppercase(Locale.ROOT)
                val skipReason = obj.optNonNullString("skip_reason")
                    .ifBlank { obj.optNonNullString("ignore_reason") }
                    .trim()
                val isSkipped = statusRaw == "SKIPPED" ||
                    statusRaw == "IGNORED" ||
                    obj.optBoolean("skip", false) ||
                    (obj.has("is_expense") && !obj.optBoolean("is_expense", true))
                val status = if (isSkipped) BatchCandidateStatus.SKIPPED else BatchCandidateStatus.VALID

                val txType = TransactionType.fromName(obj.optNonNullString("transaction_type", "EXPENSE"))
                val (primary, secondary) = CategoryTaxonomy.normalize(
                    obj.optNonNullString("category_primary"),
                    obj.optNonNullString("category_secondary"),
                    type = txType
                )
                val parsedOccurredAt = LedgerTimeFormatters.parseOccurredAtText(obj.optNonNullString("occurred_at_text"))
                    ?: defaultTime
                val paymentMethod = obj.optNonNullString("payment_method").trim()
                    .ifBlank { obj.optNonNullString("funding_account").trim() }
                    .ifBlank { obj.optNonNullString("payment_channel").trim() }

                parsed.add(
                    RawBatchRecord(
                        status = status,
                        skipReason = if (isSkipped) skipReason.ifBlank { "非真实收支" } else "",
                        transactionType = txType,
                        amountMinor = amountMinor,
                        currency = obj.optNonNullString("currency", "CNY").ifBlank { "CNY" }.uppercase(Locale.ROOT),
                        merchant = obj.optNonNullString("merchant").trim(),
                        categoryPrimary = primary,
                        categorySecondary = secondary,
                        items = ExpenseItemCodec.sanitize(ExpenseItemCodec.fromAnyJsonValue(obj.opt("item_summary"))),
                        purchasePlatform = obj.optNonNullString("purchase_platform").trim(),
                        paymentMethod = paymentMethod,
                        orderNo = obj.optNonNullString("order_no").trim(),
                        occurredAt = parsedOccurredAt,
                        note = obj.optNonNullString("note").trim()
                    )
                )
            }
            return BatchExtractionResult(records = parsed, recognizerTag = tag)
        }
    }
}
