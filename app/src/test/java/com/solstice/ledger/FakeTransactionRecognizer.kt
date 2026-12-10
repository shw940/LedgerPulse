package com.solstice.ledger

import com.solstice.ledger.domain.capture.AppCatalog
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.CandidateExpenseContext
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.MatchDecision
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.model.TransactionEvidence
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.recognition.ImagePayload
import com.solstice.ledger.domain.recognition.TransactionRecognizer

/**
 * 仅用于 JVM 单元测试的确定性 Fake 识别器（生产代码已彻底移除本地启发式规则模式）。
 */
open class FakeTransactionRecognizer : TransactionRecognizer {

    private val amountRegex = Regex("""(\d+(?:\.\d{1,2})?)\s*元""")
    private val orderNoRegex = Regex("""订单号([A-Za-z0-9_-]+)""")
    private val tailRegex = Regex("""尾号(\d{4})""")

    override suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction {
        val text = "${input.title} ${input.body}"
        if (text.contains("自己转账") || text.contains("未付款")) {
            return ExtractedTransaction(isExpense = false, ignoreReason = "非有效收支")
        }
        val minor = amountRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { Math.round(it * 100) }
            ?: return ExtractedTransaction(isExpense = false, ignoreReason = "无金额")

        val isIncome = text.contains("收款") || text.contains("到账") || text.contains("退款") || text.contains("工资")
        val txType = if (isIncome) TransactionType.INCOME else TransactionType.EXPENSE

        val merchant = when {
            text.contains("瑞幸") -> "瑞幸咖啡"
            text.contains("麦当劳") -> "麦当劳"
            text.contains("肯德基") -> "肯德基"
            text.contains("美团") -> "美团"
            text.contains("面包") -> "社区面包店"
            text.contains("工资") -> "公司发薪"
            isIncome -> "微信收款"
            else -> ""
        }
        val items = if (text.contains("生椰拿铁")) {
            listOf(ExpenseItem(name = "生椰拿铁", quantity = 1, unitPriceMinor = minor))
        } else emptyList()
        val channel = when {
            input.packageName == "com.tencent.mm" || text.contains("财付通") -> "微信支付"
            input.packageName == "com.eg.android.AlipayGphone" -> "支付宝"
            else -> ""
        }
        val tail = tailRegex.find(text)?.groupValues?.getOrNull(1)
        val bank = AppCatalog.displayNameFor(input.packageName, input.appName)
        val account = if (tail != null) "$bank *$tail" else ""
        val orderNo = orderNoRegex.find(text)?.groupValues?.getOrNull(1).orEmpty()
        val category = if (isIncome) {
            when {
                text.contains("工资") -> "工资"
                text.contains("退款") -> "退款"
                else -> "其他"
            }
        } else {
            "餐饮"
        }

        return ExtractedTransaction(
            isExpense = true,
            transactionType = txType,
            amountMinor = minor,
            currency = "CNY",
            merchant = merchant,
            categoryPrimary = category,
            categorySecondary = "",
            items = items,
            paymentChannel = channel,
            fundingAccount = account,
            orderNo = orderNo,
            occurredAt = input.postTime,
            recognizerTag = "fake-llm"
        )
    }

    var lastScreenshotBatchSize: Int = 0
        private set

    override suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction {
        lastScreenshotBatchSize = images.size
        return ExtractedTransaction(
            isExpense = true,
            transactionType = TransactionType.EXPENSE,
            amountMinor = 1890L,
            currency = "CNY",
            merchant = "瑞幸咖啡",
            categoryPrimary = "餐饮",
            categorySecondary = "",
            items = listOf(ExpenseItem(name = "生椰拿铁", quantity = 1, unitPriceMinor = 1890L)),
            paymentChannel = "微信支付",
            fundingAccount = if (images.size >= 2) "招商银行 *1234" else "",
            occurredAt = System.currentTimeMillis(),
            recognizerTag = "fake-vlm"
        )
    }

    override suspend fun decideMatch(
        newEvidence: TransactionEvidence,
        candidates: List<CandidateExpenseContext>
    ): MatchDecision {
        if (candidates.isEmpty()) return MatchDecision.New("无候选")

        if (newEvidence.orderNo.isNotBlank()) {
            candidates.firstOrNull {
                it.expense.orderNo == newEvidence.orderNo || it.existingOrderNos.contains(newEvidence.orderNo)
            }?.let { ctx ->
                return MatchDecision.Match(ctx.expense.id, merge(ctx.expense, newEvidence), "订单号一致")
            }
        }

        val uncertain = mutableListOf<Long>()
        for (ctx in candidates) {
            if (ctx.existingSourcePackages.contains(newEvidence.sourceAppPackage)) continue
            if (newEvidence.merchant.isBlank()) {
                uncertain.add(ctx.expense.id)
                continue
            }
            if (ctx.expense.merchant == newEvidence.merchant) {
                return MatchDecision.Match(ctx.expense.id, merge(ctx.expense, newEvidence), "跨应用同商户")
            }
        }

        if (uncertain.isNotEmpty()) {
            return MatchDecision.Uncertain(uncertain, "缺少商户证据")
        }
        return MatchDecision.New("独立新消费")
    }

    override suspend fun mergeIntoExpense(
        target: Expense,
        targetEvidences: List<TransactionEvidence>,
        incomingEvidences: List<TransactionEvidence>
    ): MergedExpensePayload {
        var acc = MergedExpensePayload(
            merchant = target.merchant,
            categoryPrimary = target.categoryPrimary,
            categorySecondary = target.categorySecondary,
            items = target.items,
            paymentChannel = target.paymentChannel,
            fundingAccount = target.fundingAccount,
            orderNo = target.orderNo,
            occurredAt = target.occurredAt
        )
        for (ev in incomingEvidences) {
            val (p, s) = CategoryTaxonomy.normalize(
                acc.categoryPrimary.ifBlank { ev.categoryPrimary },
                acc.categorySecondary.ifBlank { ev.categorySecondary }
            )
            acc = acc.copy(
                merchant = acc.merchant.ifBlank { ev.merchant },
                categoryPrimary = p,
                categorySecondary = s,
                items = acc.items.ifEmpty { ev.items },
                paymentChannel = acc.paymentChannel.ifBlank { ev.paymentChannel },
                fundingAccount = acc.fundingAccount.ifBlank { ev.fundingAccount },
                orderNo = acc.orderNo.ifBlank { ev.orderNo },
                occurredAt = minOf(acc.occurredAt, ev.occurredAt)
            )
        }
        return acc
    }

    override suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>> =
        Result.success(listOf("gpt-4o-mini", "gemini-2.5-flash"))

    override suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String> = Result.success("多模态连接通过")

    private fun merge(target: Expense, ev: TransactionEvidence): MergedExpensePayload = MergedExpensePayload(
        merchant = target.merchant.ifBlank { ev.merchant },
        categoryPrimary = target.categoryPrimary,
        categorySecondary = target.categorySecondary,
        items = target.items.ifEmpty { ev.items },
        paymentChannel = target.paymentChannel.ifBlank { ev.paymentChannel },
        fundingAccount = target.fundingAccount.ifBlank { ev.fundingAccount },
        orderNo = target.orderNo.ifBlank { ev.orderNo },
        occurredAt = minOf(target.occurredAt, ev.occurredAt)
    )
}
