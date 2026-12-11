package com.solstice.ledger.core.model

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 消费商品明细项。
 * 规则：组合商品（如外卖套餐内含多个配菜）整体算作 1 件商品（quantity = 1）。
 */
@Immutable
data class ExpenseItem(
    val name: String,
    val quantity: Int = 1,
    /** 单价（最小货币单位整数，如 18.90 元 -> 1890，美团红包 -5 元 -> -500；未知时为 null） */
    val unitPriceMinor: Long? = null
) {
    /** 是否为红包/满减/优惠券等负价抵扣项 */
    val isDiscount: Boolean get() = (unitPriceMinor ?: 0L) < 0L
}

data class DecodedItemSummary(
    val summary: String = "",
    val legacyItems: List<ExpenseItem> = emptyList()
)

object ExpenseItemCodec {

    fun sanitize(items: List<ExpenseItem>): List<ExpenseItem> = items.mapNotNull { item ->
        val name = item.name.trim()
        if (name.isBlank()) null
        else item.copy(
            name = name,
            quantity = item.quantity.coerceAtLeast(1),
            unitPriceMinor = item.unitPriceMinor?.takeIf { it != 0L }
        )
    }

    fun toJson(items: List<ExpenseItem>): String = toJsonArray(items).toString()

    fun decodeColumn(raw: String?): DecodedItemSummary {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "[]") return DecodedItemSummary()
        val text = DecodedItemSummary(summary = trimmed)
        if (!trimmed.startsWith("[")) return text

        val tokens = JSONTokener(trimmed)
        val array = try {
            JSONArray(tokens)
        } catch (_: JSONException) {
            return text
        }
        // JSONArray 只读取首个值，后续文字也属于用户的摘要。
        if (tokens.more()) return text
        val items = List(array.length()) { index ->
            val obj = array.optJSONObject(index) ?: return text
            val name = (obj.opt("name") as? String)?.trim() ?: return text
            if (name.isEmpty()) return text
            val quantity = (if (obj.isNull("quantity")) 1 else obj.optString("quantity").toIntOrNull() ?: return text)
                .coerceAtLeast(1)
            val price = (if (obj.isNull("unit_price_minor")) null else obj.optString("unit_price_minor").toLongOrNull() ?: return text)
                ?.takeIf { it != 0L }
            ExpenseItem(name, quantity, price)
        }
        val first = items.singleOrNull()
        return if (first != null && first.quantity <= 1 && first.unitPriceMinor == null) {
            DecodedItemSummary(summary = first.name)
        } else {
            DecodedItemSummary(legacyItems = items)
        }
    }

    fun encodeColumn(summary: String, legacyItems: List<ExpenseItem>): String {
        val clean = sanitize(legacyItems)
        return if (clean.isNotEmpty()) toJson(clean) else summary.trim()
    }

    fun toJsonArray(items: List<ExpenseItem>): JSONArray {
        val arr = JSONArray()
        sanitize(items).forEach { item ->
            arr.put(JSONObject().apply {
                put("name", item.name)
                put("quantity", item.quantity)
                put("unit_price_minor", item.unitPriceMinor ?: JSONObject.NULL)
            })
        }
        return arr
    }
}
