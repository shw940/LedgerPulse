package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.model.CardLast4Extractor
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseField
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import kotlin.math.abs

/** 只使用凭证能相互印证的事实，模型选出的目标和优惠标记不能单独作为改账依据。 */
internal object ExpenseMatchPolicy {
    const val WINDOW = 5 * 60_000L
    private val prefix = Regex("^(?:财付通|微信支付|支付宝|银联)[\\s:：*－-]+")
    private val generic = setOf("商户", "商家", "微信", "支付宝", "微信支付", "财付通", "银联", "未知商户", "银行卡")
    private val paid = Regex("""(?:实付|实际支付|实际扣款|实际付款|折后支付|扣款|实扣)[金额为共计：:\s¥￥]*([\d,.]+)""")
    private val saved = Regex("""(?:优惠|立减金?|减免|抵扣|已减)[金额为共计：:\s¥￥]*([\d,.]+)""")
    private val original = Regex("""(?:原价|原金额|订单金额|应付)[金额为共计：:\s¥￥]*([\d,.]+)""")

    fun merchant(name: String) = name.trim().replace(prefix, "").lowercase()
        .takeIf { it.length >= 2 && it !in generic && !it.endsWith("银行") }

    fun channel(input: RawNotificationInput): String {
        val text = input.title + " " + input.body
        return when {
            "财付通" in text || "微信支付" in text || "微信付款" in text || input.packageName == "com.tencent.mm" -> "微信支付"
            "支付宝" in text || input.packageName == "com.eg.android.AlipayGphone" -> "支付宝"
            "银联" in text || "云闪付" in text -> "银联"
            else -> ""
        }
    }

    fun verifiedOriginal(text: String, amount: Long, reported: Long?): Long? {
        fun Regex.money() = findAll(text).singleOrNull()?.groupValues?.get(1)
            ?.let { MoneyFormatters.parseMajorToMinor(it) }
        if (paid.money() != amount) return null
        val delta = saved.money()
        val originalAmount = original.money()
        val total = when {
            delta != null && delta > 0 && Long.MAX_VALUE - amount >= delta -> amount + delta
            originalAmount != null && ("优惠" in text || "立减" in text || "折后" in text) -> originalAmount
            else -> return null
        }
        return total.takeIf { it > amount && (reported == null || reported == it) &&
            (originalAmount == null || originalAmount == it) }
    }

    fun sameMerchant(target: Expense, incoming: TransactionEvidence): Boolean =
        merchant(incoming.merchant)?.let { it == merchant(target.merchant) } == true

    fun conflictingChannel(target: Expense, payments: List<TransactionEvidence>, incoming: TransactionEvidence): Boolean {
        val card = CardLast4Extractor.extract(incoming.fundingAccount)
        val accounts = payments.map { it.fundingAccount } + target.fundingAccount
        if (card != null && accounts.mapNotNull { CardLast4Extractor.extract(it) }.any { it != card }) return true
        return incoming.paymentChannel.isNotBlank() && payments.any {
            it.paymentChannel.isNotBlank() && it.paymentChannel != incoming.paymentChannel
        }
    }

    fun reviewReason(target: Expense, sources: List<TransactionEvidence>, incoming: TransactionEvidence): String? {
        val payments = sources.filter { it.transactionType == TransactionType.EXPENSE }
        if (target.transactionType != TransactionType.EXPENSE || incoming.currency != target.currency) return "收支类型或币种不符"
        if (target.refundedAmountMinor > 0) return "原账单已有退款，请核对剩余实付"
        if (payments.any { it.sourceAppPackage == incoming.sourceAppPackage }) return "同一来源可能发生连续消费"
        if (!sameMerchant(target, incoming)) return "商户信息不足或不一致"
        if (!incoming.timeReliable || abs(target.occurredAt - incoming.occurredAt) > WINDOW ||
            payments.none { it.timeReliable && abs(it.occurredAt - incoming.occurredAt) <= WINDOW }
        ) return "缺少可靠交易时间或相隔超过 5 分钟"
        val channels = payments.map { it.paymentChannel }.filter { it.isNotBlank() }.toSet()
        val cards = (payments.map { it.fundingAccount } + target.fundingAccount)
            .mapNotNull { CardLast4Extractor.extract(it) }.toSet()
        val card = CardLast4Extractor.extract(incoming.fundingAccount)
        val channel = incoming.paymentChannel
        if (conflictingChannel(target, payments, incoming)) return "支付渠道不一致"
        if (channel !in channels && card !in cards) return "缺少能相互印证的支付渠道"
        if (incoming.amountMinor == target.amountMinor) return null
        if (target.editedByUser || ExpenseField.AMOUNT in target.userLockedFields) return "保留手动确认的金额，请核对"
        val explained = if (incoming.amountMinor < target.amountMinor) {
            incoming.verifiedOriginalMinor == target.amountMinor
        } else {
            payments.any { it.amountMinor == target.amountMinor && it.verifiedOriginalMinor == incoming.amountMinor }
        }
        return if (explained) null else "金额不一致，缺少明确的优惠和实付依据"
    }
}
