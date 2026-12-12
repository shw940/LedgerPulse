package com.solstice.ledger.core.ai

import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CardLast4Extractor
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class TxExtract(
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val amountMinor: Long? = null,
    val orderTotalMinor: Long? = null,
    val currency: String = "CNY",
    val merchant: String = "",
    val categoryPrimaryRaw: String = "",
    val categorySecondaryRaw: String = "",
    val paymentMethod: String = "",
    val cardLast4: String = "",
    val occurredAtMillis: Long? = null,
    val occurredAtHasTime: Boolean = false,
    val itemSummary: String = "",
    val note: String = ""
) {
    fun requireAmount(): Long = amountMinor ?: throw RecognitionException("缺少有效正数 amount")
}

enum class CategoryMode { AUTOMATIC, SCREENSHOT, MERGE }

object TxExtractCodec {
    val fieldSpec = """
        transaction / extracted 字段：
        tx_type 必填，为 EXPENSE 或 INCOME。amount 为实收或实付的十进制正数字符串（如 "18.90"、"1500"），
        order_total 为可选的优惠前订单金额。所有金额均用原币金额，禁止换算成分。currency 为三位币种码。
        merchant 仅填原文明示的商户或交易对方，未知留空，不得以微信支付、财付通、银行或分类名凑数。
        payment_method 仅在原文明示实际资金账户或银行卡时填写，未知留空，禁止凭微信或支付宝猜测微信零钱、支付宝余额。
        card_last4 为原文明示的银行卡四位尾号。
        category_primary、category_secondary 按分类表填写，未知留空。分类表：${CategoryTaxonomy.promptDescription()}。
        occurred_at 填标准日期时间（如 "2026-12-11 14:25"、"12-11 14:25"、"14:25" 或 "2026-12-11"），不要编造年份。
        item_summary 从原文摘取一句简短商品或用途摘要（如「生椰拿铁」「打车」），原文未提或与商户重复则留空。
        note 仅记录优惠、立减、退款等额外说明，无则留空，勿重复商户或摘要。
    """.trimIndent()

    fun parse(
        obj: JSONObject,
        referenceTimeMillis: Long
    ): TxExtract {
        val type = obj.optNullableString("tx_type") ?: throw RecognitionException("未明确收支方向 tx_type")
        val currency = (obj.optNullableString("currency") ?: "CNY").uppercase(Locale.ROOT)
        if (!currency.matches(Regex("[A-Z]{3}"))) throw RecognitionException("无效币种 currency")
        val parsedTime = obj.optNullableString("occurred_at")?.let {
            LedgerTimeFormatters.parseOccurredAt(it, referenceTimeMillis)
                ?: throw RecognitionException("无效交易时间 occurred_at")
        }
        return TxExtract(
            transactionType = TransactionType.entries.find { it.name == type }
                ?: throw RecognitionException("无效收支类型 tx_type"),
            amountMinor = parseAmount(obj, "amount"),
            orderTotalMinor = parseAmount(obj, "order_total"),
            currency = currency,
            merchant = obj.optNullableString("merchant").orEmpty(),
            categoryPrimaryRaw = obj.optNullableString("category_primary").orEmpty(),
            categorySecondaryRaw = obj.optNullableString("category_secondary").orEmpty(),
            paymentMethod = obj.optNullableString("payment_method").orEmpty(),
            cardLast4 = obj.optNullableString("card_last4").orEmpty(),
            occurredAtMillis = parsedTime?.epochMillis,
            occurredAtHasTime = parsedTime?.hasTimeOfDay == true,
            itemSummary = obj.optNullableString("item_summary").orEmpty(),
            note = obj.optNullableString("note").orEmpty()
        )
    }

    private fun parseAmount(obj: JSONObject, key: String): Long? {
        val raw = obj.optNullableString(key) ?: return null
        val parsed = MoneyFormatters.parseSignedMajorToMinorAllowZero(raw)
        if (parsed != null && parsed > 0L) return parsed
        throw RecognitionException("$key 必须是有效正数金额")
    }

    fun enrichWithMemories(
        tx: TxExtract,
        memories: List<UserMemory>,
        settings: AiSettings,
        categoryMode: CategoryMode
    ): TxExtract {
        val last4 = tx.cardLast4.takeIf { it.matches(Regex("[0-9]{4}")) } ?: CardLast4Extractor.extract(tx.paymentMethod)
        val account = last4?.let { digits ->
            memories.find { it.type == MemoryType.OWN_CARD_LAST4 && it.matchKey == digits }?.valuePrimary
                ?: settings.allPaymentMethods().find { CardLast4Extractor.extract(it) == digits }
        }
        val result = tx.copy(paymentMethod = account ?: tx.paymentMethod, cardLast4 = last4.orEmpty())
        if (categoryMode == CategoryMode.MERGE) return result
        val merchant = memories.find { it.type == MemoryType.MERCHANT_ALIAS && it.matchKey == tx.merchant }
            ?.valuePrimary ?: tx.merchant
        if (categoryMode == CategoryMode.SCREENSHOT) {
            val category = CategoryTaxonomy.recognizedCategory(
                tx.categoryPrimaryRaw, tx.categorySecondaryRaw, tx.transactionType
            )
            return result.copy(merchant = merchant, categoryPrimaryRaw = category?.first.orEmpty(),
                categorySecondaryRaw = category?.second.orEmpty())
        }
        val preference = memories.find { it.type == MemoryType.MERCHANT_CATEGORY && it.matchKey == merchant }
        val (primary, secondary) = CategoryTaxonomy.normalize(
            tx.categoryPrimaryRaw.ifBlank { preference?.valuePrimary.orEmpty() },
            tx.categorySecondaryRaw.ifBlank {
                preference?.takeIf { tx.categoryPrimaryRaw.isBlank() || it.valuePrimary == tx.categoryPrimaryRaw }
                    ?.valueSecondary.orEmpty()
            },
            tx.transactionType
        )
        return result.copy(merchant = merchant, categoryPrimaryRaw = primary, categorySecondaryRaw = secondary)
    }

    fun formatMemoriesForPrompt(memories: List<UserMemory>): JSONArray = JSONArray().apply {
        memories.sortedByDescending { it.hitCount }.take(20).forEach {
            put(JSONObject().put("type", it.type.name).put("key", it.matchKey)
                .put("value", it.valuePrimary).put("secondary", it.valueSecondary))
        }
    }

    fun userOptions(settings: AiSettings): JSONObject = JSONObject()
        .put("payment_methods", JSONArray(settings.allPaymentMethods()))
}

internal fun parseProtocolObject(content: String): JSONObject =
    findAiJsonObject(content) { it.opt("v") == 1 }
