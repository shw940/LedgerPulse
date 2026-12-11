package com.solstice.ledger.feature.autocapture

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
                .put("purchase_platform", e.purchasePlatform).put("payment_method", e.paymentMethodDisplay()).put("order_no", e.orderNo)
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
        raw.requireAmount()
        val tx = TxExtractCodec.enrichWithMemories(raw, snapshot.relevantMemories, settings, autoCategorize = action != "MERGE")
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
                val enrichedForDefer = TxExtractCodec.enrichWithMemories(raw, snapshot.relevantMemories, settings, autoCategorize = true)
                NotificationAction.Defer(fallbackIds, enrichedForDefer, "合并目标无效，请确认归属")
            } else NotificationAction.Merge(
                target, tx, obj.opt("is_discount_settlement") == true,
                obj.optNullableString("discount_note").orEmpty(), reason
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
            "ignore_type":null,"is_discount_settlement":false,"discount_note":null,"reason":"简短中文理由","extracted":{}}。
            extracted 只提取本通知的事实，不从候选复制金额、商户或支付方式。
            CREATE 用于独立收支。MERGE 用于同一笔交易的跨应用通知或延迟银行扣款，target_ref 只用提供的短引用。
            同源连买须区分，除非订单号相同。金额有差异，仅在有立减依据且实付更低时标记 is_discount_settlement 并说明。
            REFUND 用于退款、冲正或撤销，tx_type 填 INCOME。找得到原消费填 target_ref，查无原单填 null。
            DEFER 用于归属不明或多个可能目标，列出 candidate_refs。上述四种动作均须提供本通知的正数金额。
            IGNORE 仅限明确非交易或本人账户间划转（含信用卡还款、钱包充值提现），说明 ignore_type 与依据。
            ${TxExtractCodec.fieldSpec}
        """.trimIndent()
    }
}
