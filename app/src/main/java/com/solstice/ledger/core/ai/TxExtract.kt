package com.solstice.ledger.core.ai

import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CardLast4Extractor
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.model.UserMemory
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

enum class AiItemKind { ITEM, FEE, DISCOUNT }

data class TxExtract(
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val amountMinor: Long? = null,
    val orderTotalMinor: Long? = null,
    val currency: String = "CNY",
    val merchant: String = "",
    val categoryPrimaryRaw: String = "",
    val categorySecondaryRaw: String = "",
    val purchasePlatform: String = "",
    val paymentMethod: String = "",
    val cardLast4: String = "",
    val orderNo: String = "",
    val occurredAtMillis: Long? = null,
    val occurredAtHasTime: Boolean = false,
    val items: List<ExpenseItem> = emptyList(),
    val note: String = ""
) {
    fun requireAmount(): Long = amountMinor ?: throw RecognitionException("缺少有效正数 amount")
}

object TxExtractCodec {
    val fieldSpec = """
        transaction / extracted 字段：
        tx_type 为 EXPENSE 或 INCOME。amount 为实收或实付的十进制正数字符串（如 "18.90"、"1500"），
        order_total 为可选的优惠前订单金额。所有金额均用原币金额，禁止换算成分。currency 为三位币种码。
        merchant 为原文商户，purchase_platform 为下单平台，payment_method 为实际资金账户，card_last4 为银行卡四位尾号。
        category_primary、category_secondary 按分类表填写，未知留空。分类表：${CategoryTaxonomy.promptDescription()}。
        order_no 为原文交易单号。occurred_at 填标准日期时间（如 "2026-12-11 14:25"、"12-11 14:25"、"14:25" 或 "2026-12-11"），不要编造年份。note 为简短备注。
        items 为明细数组，每行含 name、kind（ITEM/FEE/DISCOUNT）、quantity（正整数）、line_amount（该行合计金额或 null）。
        套餐按一件，保留实际附加费与优惠，未列明细用 []。
    """.trimIndent()

    fun parse(
        obj: JSONObject,
        referenceTimeMillis: Long,
        allowNonPositiveAmount: Boolean = false
    ): TxExtract {
        val type = obj.optNullableString("tx_type") ?: "EXPENSE"
        val currency = (obj.optNullableString("currency") ?: "CNY").uppercase(Locale.ROOT)
        if (!currency.matches(Regex("[A-Z]{3}"))) throw RecognitionException("无效币种 currency")
        val items = if (obj.isNull("items")) null else obj.optJSONArray("items")
            ?: throw RecognitionException("items 必须为数组")
        val parsedTime = obj.optNullableString("occurred_at")?.let {
            LedgerTimeFormatters.parseOccurredAt(it, referenceTimeMillis)
                ?: throw RecognitionException("无效交易时间 occurred_at")
        }
        return TxExtract(
            transactionType = TransactionType.entries.find { it.name == type }
                ?: throw RecognitionException("无效收支类型 tx_type"),
            amountMinor = parseAmount(obj, "amount", allowNonPositive = allowNonPositiveAmount),
            orderTotalMinor = parseAmount(obj, "order_total", allowNonPositive = false),
            currency = currency,
            merchant = obj.optNullableString("merchant").orEmpty(),
            categoryPrimaryRaw = obj.optNullableString("category_primary").orEmpty(),
            categorySecondaryRaw = obj.optNullableString("category_secondary").orEmpty(),
            purchasePlatform = obj.optNullableString("purchase_platform").orEmpty(),
            paymentMethod = obj.optNullableString("payment_method").orEmpty(),
            cardLast4 = obj.optNullableString("card_last4").orEmpty(),
            orderNo = obj.optNullableString("order_no").orEmpty(),
            occurredAtMillis = parsedTime?.epochMillis,
            occurredAtHasTime = parsedTime?.hasTimeOfDay == true,
            items = if (items == null) emptyList() else List(items.length()) { index ->
                parseItem(items.optJSONObject(index) ?: throw RecognitionException("无效明细行"))
            },
            note = obj.optNullableString("note").orEmpty()
        )
    }

    private fun parseAmount(obj: JSONObject, key: String, allowNonPositive: Boolean): Long? {
        val raw = obj.optNullableString(key) ?: return null
        val parsed = MoneyFormatters.parseSignedMajorToMinorAllowZero(raw)
        if (parsed != null && parsed > 0L) return parsed
        if (allowNonPositive && parsed != null) return null
        throw RecognitionException("$key 必须是有效正数金额")
    }

    private fun parseItem(obj: JSONObject): ExpenseItem {
        val name = obj.optNullableString("name") ?: throw RecognitionException("明细缺少名称")
        val kind = AiItemKind.entries.find { it.name == obj.optNullableString("kind") }
            ?: throw RecognitionException("无效明细类型 kind")
        val quantity = if (kind != AiItemKind.ITEM || obj.isNull("quantity")) 1
            else obj.optString("quantity").toIntOrNull()?.takeIf { it > 0 }
            ?: throw RecognitionException("无效明细数量")
        val line = obj.optNullableString("line_amount")?.let {
            MoneyFormatters.parseSignedMajorToMinorAllowZero(it) ?: throw RecognitionException("无效明细行金额")
        }?.takeIf { it != 0L }
        return when (kind) {
            AiItemKind.DISCOUNT -> {
                if (line == Long.MIN_VALUE) throw RecognitionException("优惠金额溢出")
                ExpenseItem(name, 1, line?.let { -abs(it) })
            }
            AiItemKind.FEE -> {
                if (line == Long.MIN_VALUE) throw RecognitionException("费用金额溢出")
                ExpenseItem(name, 1, line?.let(::abs))
            }
            AiItemKind.ITEM -> {
                if (line == Long.MIN_VALUE) throw RecognitionException("商品金额溢出")
                val positiveLine = line?.let(::abs)
                if (positiveLine != null && positiveLine % quantity != 0L) {
                    ExpenseItem("$name ×$quantity", 1, positiveLine)
                } else ExpenseItem(name, quantity, positiveLine?.div(quantity))
            }
        }
    }

    fun enrichWithMemories(
        tx: TxExtract,
        memories: List<UserMemory>,
        settings: AiSettings,
        autoCategorize: Boolean
    ): TxExtract {
        val last4 = tx.cardLast4.takeIf { it.matches(Regex("[0-9]{4}")) } ?: CardLast4Extractor.extract(tx.paymentMethod)
        val account = last4?.let { digits ->
            memories.find { it.type == MemoryType.OWN_CARD_LAST4 && it.matchKey == digits }?.valuePrimary
                ?: settings.allPaymentMethods().find { CardLast4Extractor.extract(it) == digits }
        }
        val result = tx.copy(paymentMethod = account ?: tx.paymentMethod, cardLast4 = last4.orEmpty())
        if (!autoCategorize) return result
        val merchant = memories.find { it.type == MemoryType.MERCHANT_ALIAS && it.matchKey == tx.merchant }
            ?.valuePrimary ?: tx.merchant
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
        .put("purchase_platforms", JSONArray(settings.allPurchasePlatforms()))
        .put("payment_methods", JSONArray(settings.allPaymentMethods()))
}

internal fun parseProtocolObject(content: String): JSONObject =
    findAiJsonObject(content) { it.opt("v") == 1 }
