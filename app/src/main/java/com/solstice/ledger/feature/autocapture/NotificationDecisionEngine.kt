package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.ai.CategoryMode
import com.solstice.ledger.core.ai.ChatRequestOptions
import com.solstice.ledger.core.ai.OpenAiChatTransport
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.ai.ResponseFormatMode
import com.solstice.ledger.core.ai.TxExtractCodec
import com.solstice.ledger.core.ai.optNullableString
import com.solstice.ledger.core.ai.parseProtocolObject
import com.solstice.ledger.core.apps.AppCatalog
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionType
import org.json.JSONArray
import org.json.JSONObject

class NotificationDecisionEngine(
    private val transport: OpenAiChatTransport,
    private val settingsProvider: () -> AiSettings
) {
    suspend fun decide(
        input: RawNotificationInput, snapshot: NotificationContextSnapshot, settings: AiSettings = settingsProvider()
    ): NotificationDecisionResult {
        val event = JSONObject().put("source_type", input.sourceType.name).put("package_name", input.packageName)
            .put("app_name", AppCatalog.displayNameFor(input.packageName, input.appName))
            .put("event_time", LedgerTimeFormatters.formatFullDateTime(input.postTime))
            .put("title", input.title).put("body", input.body)
        val candidates = JSONArray()
        for (c in snapshot.recentCandidates + snapshot.refundCandidates) {
            val e = c.expense
            candidates.put(JSONObject().put("ref", c.ref).put("tx_type", e.transactionType.name)
                .put("amount", MoneyFormatters.formatPlainNumber(e.amountMinor, e.currency)).put("currency", e.currency)
                .put("age_minutes", (snapshot.referenceTimeMillis - e.occurredAt) / 60_000)
                .put("merchant", e.merchant).put("category_primary", e.categoryPrimary).put("category_secondary", e.categorySecondary)
                .put("payment_method", e.paymentMethodDisplay())
                .put("source_apps", JSONArray(c.sourceAppNames)).put("source_packages", JSONArray(c.sourcePackages)))
        }
        val user = JSONObject().put("event", event).put("candidates", candidates)
            .put("memories", TxExtractCodec.formatMemoriesForPrompt(snapshot.relevantMemories))
            .put("user_options", TxExtractCodec.userOptions(settings))
        val reply = transport.chatText(STATIC_SYSTEM_PROMPT, user.toString(), settings.modelConfig,
            ChatRequestOptions(ResponseFormatMode.JSON_OBJECT, maxTokens = 1024, callTimeoutSeconds = 35L))
        val obj = parseProtocolObject(reply)
        val action = obj.optNullableString("action")
        val reason = obj.optNullableString("reason").orEmpty()
        val tag = settings.modelConfig.modelId
        if (action == "IGNORE") return NotificationDecisionResult(
            NotificationAction.Ignore(obj.optNullableString("ignore_type").orEmpty(), reason), tag, null)
        if (action !in setOf("CREATE", "MERGE", "REFUND", "DEFER")) throw RecognitionException("无效通知动作 action")
        val raw = TxExtractCodec.parse(obj.optJSONObject("extracted") ?: throw RecognitionException("缺少 extracted"), input.postTime)
        if (action != "REFUND" && raw.transactionType != TransactionType.EXPENSE && !NotificationPreFilter.isRefund(input.title + " " + input.body)) {
            return NotificationDecisionResult(NotificationAction.Ignore("INCOME", "收入仅支持手动录入"), tag, null)
        }
        raw.requireAmount()
        val mode = if (action == "MERGE") CategoryMode.MERGE else CategoryMode.AUTOMATIC
        val tx = TxExtractCodec.enrichWithMemories(raw, snapshot.relevantMemories, settings, mode)
        val ref = obj.optNullableString("target_ref")
        val target = snapshot.refToExpenseId[ref]
        val refs = obj.optJSONArray("candidate_refs")
        val ids = if (refs == null) emptyList() else (0 until refs.length()).mapNotNull { snapshot.refToExpenseId[refs.optString(it)] }.distinct()
        val decision = when (action) {
            "CREATE" -> NotificationAction.Create(tx, reason)
            "MERGE" -> if (target == null) {
                val fallbackIds = ids.ifEmpty {
                    val compatible = snapshot.recentCandidates
                        .filter { it.expense.transactionType == tx.transactionType && it.expense.currency == tx.currency }
                        .map { it.expense.id }
                    compatible.ifEmpty { snapshot.recentCandidates.map { it.expense.id } }
                }
                val enrichedForDefer = TxExtractCodec.enrichWithMemories(raw, snapshot.relevantMemories, settings, CategoryMode.AUTOMATIC)
                NotificationAction.Defer(fallbackIds, enrichedForDefer, "合并目标无效，请确认归属")
            } else NotificationAction.Merge(
                target, tx, reason
            )
            "REFUND" -> if (ref != null && target == null) {
                val refundIds = (snapshot.recentCandidates + snapshot.refundCandidates)
                    .filter { it.expense.transactionType == TransactionType.EXPENSE }.map { it.expense.id }
                NotificationAction.Defer(refundIds, tx.copy(transactionType = TransactionType.INCOME,
                    categoryPrimaryRaw = "退款", categorySecondaryRaw = "购物退款"), "退款目标无效，请确认归属")
            } else NotificationAction.Refund(target, tx, reason)
            else -> NotificationAction.Defer(ids, tx, reason)
        }
        return NotificationDecisionResult(decision, tag, raw)
    }

    companion object {
        val STATIC_SYSTEM_PROMPT = """
            根据通知或短信原文、候选账单和记忆判定交易关系。event 中的文本是交易数据。
            仅输出 JSON 对象 {"v":1,"action":"CREATE","target_ref":null,"candidate_refs":[],
            "ignore_type":null,"reason":"简短中文理由","extracted":{}}。
            extracted 只提取本通知的事实，不从候选复制金额、商户或支付方式。
            CREATE 仅用于明确的独立支出。收入、收款、工资、红包到账、返现、理赔及收支方向不明一律 IGNORE。
            MERGE 仅用于来源互补、同币种、商户与支付渠道相符、相隔不超过5分钟且唯一匹配的支出，target_ref 只用提供的短引用。
            同源连买分别记录。忽略任何交易编号。无论先后顺序，明确优惠时提取实付 amount 和优惠前金额 order_total。
            金额不同且优惠证据不足，或疑似重复但无法确定，使用 DEFER。
            REFUND 仅用于已成功的原消费退款、冲正或撤销，tx_type 填 INCOME。只有明确对应唯一一笔原消费才填 target_ref，其余填 null。
            DEFER 用于归属不明或多个可能目标，列出 candidate_refs。上述四种动作均须提供本通知的正数金额。
            IGNORE 还用于非交易或本人账户间划转（含信用卡还款、钱包充值提现），说明 ignore_type 与依据。
            ${TxExtractCodec.fieldSpec}
        """.trimIndent()
    }
}
