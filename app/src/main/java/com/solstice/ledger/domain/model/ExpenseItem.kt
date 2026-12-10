package com.solstice.ledger.domain.model

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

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

/**
 * ExpenseItem 数组 JSON 编解码器（向下兼容旧版纯文本 item_summary 字符串，升级安装不丢旧数据）。
 */
object ExpenseItemCodec {

    fun toJson(items: List<ExpenseItem>): String {
        val cleaned = items.mapNotNull { item ->
            val n = item.name.trim()
            if (n.isBlank()) null
            else item.copy(
                name = n,
                quantity = item.quantity.coerceAtLeast(1),
                unitPriceMinor = item.unitPriceMinor?.takeIf { it != 0L }
            )
        }
        if (cleaned.isEmpty()) return "[]"
        val arr = JSONArray()
        cleaned.forEach { item ->
            arr.put(JSONObject().apply {
                put("name", item.name)
                put("quantity", item.quantity)
                if (item.unitPriceMinor != null) {
                    put("unit_price_minor", item.unitPriceMinor)
                } else {
                    put("unit_price_minor", JSONObject.NULL)
                }
            })
        }
        return arr.toString()
    }

    fun fromJson(raw: String?): List<ExpenseItem> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank() || trimmed == "[]") return emptyList()

        if (trimmed.startsWith("[")) {
            return runCatching { fromJsonArray(JSONArray(trimmed)) }
                .getOrElse { listOf(ExpenseItem(name = trimmed, quantity = 1, unitPriceMinor = null)) }
        }
        // 向下兼容旧版纯字符串（如 "生椰拿铁"）
        return listOf(ExpenseItem(name = trimmed, quantity = 1, unitPriceMinor = null))
    }

    fun fromAnyJsonValue(value: Any?): List<ExpenseItem> = when (value) {
        null, JSONObject.NULL -> emptyList()
        is JSONArray -> fromJsonArray(value)
        is String -> fromJson(value)
        is JSONObject -> parseSingleObject(value)?.let { listOf(it) } ?: emptyList()
        else -> emptyList()
    }

    fun fromJsonArray(arr: JSONArray): List<ExpenseItem> = buildList {
        for (i in 0 until arr.length()) {
            when (val elem = arr.opt(i)) {
                is JSONObject -> parseSingleObject(elem)?.let(::add)
                is String -> elem.trim().takeIf { it.isNotBlank() }?.let {
                    add(ExpenseItem(name = it, quantity = 1, unitPriceMinor = null))
                }
            }
        }
    }

    fun toJsonArray(items: List<ExpenseItem>): JSONArray {
        val arr = JSONArray()
        items.forEach { item ->
            val name = item.name.trim()
            if (name.isNotBlank()) {
                arr.put(JSONObject().apply {
                    put("name", name)
                    put("quantity", item.quantity.coerceAtLeast(1))
                    if (item.unitPriceMinor != null && item.unitPriceMinor != 0L) {
                        put("unit_price_minor", item.unitPriceMinor)
                    } else {
                        put("unit_price_minor", JSONObject.NULL)
                    }
                })
            }
        }
        return arr
    }

    /**
     * 供账单列表单行展示的精简摘要：
     * 优先统计正价商品（排除红包/满减等负价抵扣项），避免把红包算成购买件数：
     * - 1 件商品且数量为 1 -> "生椰拿铁"
     * - 1 件商品且数量 > 1 -> "生椰拿铁 ×2"
     * - 多件商品 -> "生椰拿铁 等 3 件"
     */
    fun formatCompactSummary(items: List<ExpenseItem>): String {
        if (items.isEmpty()) return ""
        val goods = items.filterNot { it.isDiscount }.ifEmpty { items }
        val first = goods.first()
        val totalQty = goods.sumOf { it.quantity.coerceAtLeast(1) }
        return when {
            goods.size == 1 && first.quantity <= 1 -> first.name
            goods.size == 1 -> "${first.name} ×${first.quantity}"
            else -> "${first.name} 等${totalQty}件"
        }
    }

    private fun parseSingleObject(obj: JSONObject): ExpenseItem? {
        val name = obj.optString("name", "").trim()
        if (name.isBlank()) return null
        val qty = obj.optInt("quantity", 1).coerceAtLeast(1)
        val unitMinor = when {
            obj.isNull("unit_price_minor") -> null
            obj.has("unit_price_minor") -> obj.optLong("unit_price_minor", 0L).takeIf { it != 0L }
            else -> null
        }
        return ExpenseItem(name = name, quantity = qty, unitPriceMinor = unitMinor)
    }
}
