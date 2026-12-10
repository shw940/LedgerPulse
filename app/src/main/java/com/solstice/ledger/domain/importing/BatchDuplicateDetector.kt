package com.solstice.ledger.domain.importing

import com.solstice.ledger.domain.model.Expense
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/**
 * 批量导入双层判重器：
 * 1. 批内切片重叠去重：自动合并超长账单图 220px 重叠区或重复截图产生的重复条目，保留信息更完整的一条；
 * 2. 跨库历史判重：比对本地已有账单，命中者标记「疑似重复」并默认取消勾选（不静默丢弃，允许用户手动勾回）。
 */
object BatchDuplicateDetector {

    private const val INTRA_BATCH_TIME_WINDOW_MS = 60_000L
    private const val EXISTING_TIME_CLOSE_WINDOW_MS = 5 * 60_000L

    private val MERCHANT_NOISE_PREFIXES = listOf(
        "财付通-", "财付通", "微信支付-", "支付宝-", "美团-", "京东-", "淘宝-", "拼多多-"
    )

    /**
     * 第 1 层：批内自动去重（仅针对相邻/重叠图片切片或同单号重复，不误删真实连续同金额消费）。
     */
    fun deduplicateWithinBatch(items: List<BatchImportItem>): List<BatchImportItem> {
        if (items.size <= 1) return items
        val kept = ArrayList<BatchImportItem>(items.size)

        for (candidate in items) {
            val dupIdx = kept.indexOfFirst { existing -> isIntraBatchDuplicate(existing, candidate) }
            if (dupIdx < 0) {
                kept.add(candidate)
            } else {
                val existing = kept[dupIdx]
                if (richnessScore(candidate) > richnessScore(existing)) {
                    kept[dupIdx] = candidate
                }
            }
        }
        return kept
    }

    /**
     * 第 2 层：与本地已有账单比对，标记疑似重复项并默认取消勾选。
     */
    fun markDuplicatesAgainstExisting(
        items: List<BatchImportItem>,
        existingExpenses: List<Expense>,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<BatchImportItem> {
        if (items.isEmpty() || existingExpenses.isEmpty()) return items

        val orderNoSet = existingExpenses
            .mapNotNull { it.orderNo.trim().takeIf(String::isNotEmpty) }
            .toHashSet()

        data class DayAmountKey(
            val date: LocalDate,
            val type: String,
            val currency: String,
            val amountMinor: Long
        )

        val byDayAmount: Map<DayAmountKey, List<Expense>> = existingExpenses.groupBy { exp ->
            DayAmountKey(
                date = Instant.ofEpochMilli(exp.occurredAt).atZone(zone).toLocalDate(),
                type = exp.transactionType.name,
                currency = exp.currency.uppercase(Locale.ROOT),
                amountMinor = exp.amountMinor
            )
        }

        return items.map { item ->
            val orderMatch = item.orderNo.trim().let { it.isNotEmpty() && it in orderNoSet }
            val matchedBySignature = if (orderMatch) {
                true
            } else {
                val key = DayAmountKey(
                    date = Instant.ofEpochMilli(item.occurredAt).atZone(zone).toLocalDate(),
                    type = item.transactionType.name,
                    currency = item.currency.uppercase(Locale.ROOT),
                    amountMinor = item.amountMinor
                )
                val sameDayCandidates = byDayAmount[key].orEmpty()
                sameDayCandidates.any { existing ->
                    val timeClose = abs(existing.occurredAt - item.occurredAt) <= EXISTING_TIME_CLOSE_WINDOW_MS
                    val merchantClose = merchantsLikelySame(existing.merchant, item.merchant)
                    timeClose || merchantClose
                }
            }

            if (matchedBySignature) {
                item.copy(
                    isPossibleDuplicate = true,
                    duplicateHint = if (orderMatch) "订单号与已有账单相同" else "与已有账单疑似重复",
                    selected = false
                )
            } else {
                item
            }
        }
    }

    private fun isIntraBatchDuplicate(a: BatchImportItem, b: BatchImportItem): Boolean {
        val ordA = a.orderNo.trim()
        val ordB = b.orderNo.trim()
        if (ordA.isNotEmpty() && ordA == ordB) return true

        // 同文件同批次内相邻两行极可能是真实连续消费（除非订单号相同），仅跨批次切片（不同 sourceLabel）执行重叠去重
        if (a.sourceLabel == b.sourceLabel && a.sourceLabel.isNotBlank()) return false

        if (a.transactionType != b.transactionType) return false
        if (!a.currency.equals(b.currency, ignoreCase = true)) return false
        if (a.amountMinor != b.amountMinor) return false
        if (abs(a.occurredAt - b.occurredAt) > INTRA_BATCH_TIME_WINDOW_MS) return false

        return merchantsLikelySame(a.merchant, b.merchant) ||
            (a.merchant.isBlank() && b.merchant.isBlank())
    }

    internal fun merchantsLikelySame(rawA: String, rawB: String): Boolean {
        val a = normalizeMerchant(rawA)
        val b = normalizeMerchant(rawB)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val shorter = if (a.length <= b.length) a else b
        val longer = if (a.length <= b.length) b else a
        return shorter.length >= 2 && longer.contains(shorter)
    }

    private fun normalizeMerchant(raw: String): String {
        var s = raw.trim().lowercase(Locale.ROOT)
        for (prefix in MERCHANT_NOISE_PREFIXES) {
            if (s.startsWith(prefix.lowercase(Locale.ROOT))) {
                s = s.removePrefix(prefix.lowercase(Locale.ROOT)).trim()
            }
        }
        return s.replace(Regex("[\\s\\-_()（）·•.,，。]"), "")
    }

    private fun richnessScore(item: BatchImportItem): Int {
        var score = 0
        if (item.merchant.isNotBlank()) score += 3
        if (item.categorySecondary.isNotBlank()) score += 2
        if (item.fundingAccount.isNotBlank()) score += 2
        if (item.purchasePlatform.isNotBlank()) score += 1
        if (item.orderNo.isNotBlank()) score += 3
        if (item.items.isNotEmpty()) score += 2
        if (item.note.isNotBlank()) score += 1
        return score
    }
}
