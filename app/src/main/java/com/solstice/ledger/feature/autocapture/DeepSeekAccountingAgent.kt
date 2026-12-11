package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.ai.DeepSeekToolChatClient
import com.solstice.ledger.core.ai.ToolCallRequest
import com.solstice.ledger.core.apps.AppCatalog
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MemoryType
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.LedgerStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/**
 * 清记 · DeepSeek 专属自主记账 Agent 决策引擎：
 * - 固定 `system` 与 `tools` 定义，最大化命中 DeepSeek 服务端磁盘前缀缓存（Context Caching）；
 * - 支持最多 3 轮并行只读 Tool Calling（`search_recent_expenses` + `lookup_memory`）；
 * - 遇到终结行动工具立即收敛；超步数或格式异常时安全降级为 `DeferToUser`，绝不静默丢单或误改库。
 */
class DeepSeekAccountingAgent(
    private val chatClient: DeepSeekToolChatClient,
    private val store: LedgerStore,
    private val settingsProvider: () -> AiSettings,
    private val maxTurns: Int = 3
) {
    suspend fun decide(
        input: RawNotificationInput,
        referenceTimeMillis: Long = input.postTime
    ): AgentDecisionResult {
        val settings = settingsProvider()
        val appName = AppCatalog.displayNameFor(input.packageName, input.appName)
        val tools = AgentToolSchemas.buildStaticToolsArray()

        // 动态字段全部放入 user 消息，确保 system + tools 字节级静态不变
        val userPayload = JSONObject().apply {
            put("source_type", input.sourceType.name)
            put("app_name", appName)
            put("package_name", input.packageName)
            put("event_time", LedgerTimeFormatters.formatFullDateTime(referenceTimeMillis))
            put("title", input.title)
            put("body", input.body)
            put("user_purchase_platforms", JSONArray(settings.allPurchasePlatforms()))
            put("user_payment_methods", JSONArray(settings.allPaymentMethods()))
        }.toString()

        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", AgentToolSchemas.STATIC_SYSTEM_PROMPT)
            })
            put(JSONObject().apply {
                put("role", "user")
                put("content", userPayload)
            })
        }

        val lastQueriedCandidateIds = linkedSetOf<Long>()

        for (turn in 1..maxTurns) {
            val response = chatClient.chatWithTools(messages = messages, tools = tools)

            if (response.toolCalls.isEmpty()) {
                // 若模型未调工具，仅在剩余轮次内温和纠偏一次
                if (turn < maxTurns) {
                    messages.put(JSONObject().apply {
                        put("role", "assistant")
                        put("content", response.content)
                    })
                    messages.put(JSONObject().apply {
                        put("role", "user")
                        put("content", "请直接调用一个终结工具（create_expense / merge_into_expense / apply_refund / ignore_event / defer_to_user）输出最终决策。")
                    })
                    continue
                }
                break
            }

            // 优先检查是否存在终结行动工具
            val terminalCall = response.toolCalls.firstOrNull { it.name in AgentToolSchemas.TERMINAL_TOOL_NAMES }
            if (terminalCall != null) {
                val parsedAction = parseTerminalAction(
                    call = terminalCall,
                    fallbackCandidateIds = lastQueriedCandidateIds.toList(),
                    defaultTimeMillis = referenceTimeMillis
                )
                return AgentDecisionResult(
                    action = parsedAction,
                    turnsUsed = turn,
                    recognizerTag = settings.modelConfig.modelId.ifBlank { "DeepSeek-Agent" }
                )
            }

            // 记录 assistant 的并行 tool_calls 消息
            messages.put(JSONObject().apply {
                put("role", "assistant")
                put("content", response.content.ifBlank { JSONObject.NULL })
                put("tool_calls", JSONArray().apply {
                    response.toolCalls.forEach { call ->
                        put(JSONObject().apply {
                            put("id", call.id)
                            put("type", "function")
                            put("function", JSONObject().apply {
                                put("name", call.name)
                                put("arguments", call.argumentsJson)
                            })
                        })
                    }
                })
            })

            // 并行执行所有只读工具
            val toolResults = coroutineScope {
                response.toolCalls.map { call ->
                    async {
                        val (resultJson, seenIds) = executeReadOnlyTool(
                            call = call,
                            referenceTimeMillis = referenceTimeMillis,
                            settings = settings
                        )
                        Triple(call.id, resultJson, seenIds)
                    }
                }.awaitAll()
            }

            toolResults.forEach { (callId, resultJson, seenIds) ->
                lastQueriedCandidateIds.addAll(seenIds)
                messages.put(JSONObject().apply {
                    put("role", "tool")
                    put("tool_call_id", callId)
                    put("content", resultJson)
                })
            }
        }

        // 超步数或未收敛：安全降级进首页「待确认」，绝不静默丢单或误改库
        val fallbackAmount = extractFallbackAmountMinor("${input.title} ${input.body}")
        return AgentDecisionResult(
            action = if (fallbackAmount > 0L) {
                AgentTerminalAction.DeferToUser(
                    candidateExpenseIds = lastQueriedCandidateIds.take(5),
                    transactionType = TransactionType.EXPENSE,
                    suggestedAmountMinor = fallbackAmount,
                    currency = "CNY",
                    merchant = appName,
                    categoryPrimary = "其他",
                    categorySecondary = "",
                    items = emptyList(),
                    purchasePlatform = "",
                    paymentMethod = "",
                    orderNo = "",
                    reason = "Agent 超过最大推理轮次，请手动确认归属"
                )
            } else {
                AgentTerminalAction.IgnoreEvent(
                    reasonType = "NON_TRANSACTION",
                    reason = "未解析出明确交易动作，已安全跳过"
                )
            },
            turnsUsed = maxTurns,
            recognizerTag = settings.modelConfig.modelId.ifBlank { "DeepSeek-Agent" }
        )
    }

    private suspend fun executeReadOnlyTool(
        call: ToolCallRequest,
        referenceTimeMillis: Long,
        settings: AiSettings
    ): Pair<String, List<Long>> {
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrElse { JSONObject() }
        return when (call.name) {
            AgentToolSchemas.TOOL_SEARCH_RECENT_EXPENSES -> {
                val windowHours = args.optDouble("window_hours", 2.0).coerceIn(0.02, 720.0)
                val windowMillis = (windowHours * 3600.0 * 1000.0).roundToLong()
                val sinceMillis = referenceTimeMillis - windowMillis
                // 允许少量时钟漂移（+3分钟）
                val untilMillis = referenceTimeMillis + 180_000L
                val amountMin = if (args.has("amount_min_minor") && !args.isNull("amount_min_minor")) {
                    args.optLong("amount_min_minor").takeIf { it > 0L }
                } else null
                val amountMax = if (args.has("amount_max_minor") && !args.isNull("amount_max_minor")) {
                    args.optLong("amount_max_minor").takeIf { it > 0L }
                } else null
                val keyword = args.optString("keyword", "").trim()
                val txType = args.optString("transaction_type", "").trim()
                    .takeIf { it.isNotBlank() }
                    ?.let { TransactionType.fromName(it) }

                val matches = store.searchRecentExpenses(
                    sinceMillis = sinceMillis,
                    untilMillis = untilMillis,
                    amountMin = amountMin,
                    amountMax = amountMax,
                    keyword = keyword,
                    transactionType = txType,
                    limit = 15
                )

                val seenIds = matches.map { it.id }
                val evidencesByExpense = store.getEvidencesForExpenses(seenIds)
                val arr = JSONArray()
                matches.forEach { exp ->
                    val evidences = evidencesByExpense[exp.id].orEmpty()
                    val sourceApps = evidences.map { it.sourceAppName }.filter { it.isNotBlank() }.distinct()
                    val sourcePackages = evidences.map { it.sourceAppPackage }.filter { it.isNotBlank() }.distinct()
                    arr.put(JSONObject().apply {
                        put("id", exp.id)
                        put("transaction_type", exp.transactionType.name)
                        put("amount_minor", exp.amountMinor)
                        put("currency", exp.currency)
                        put("merchant", exp.merchant)
                        put("category_primary", exp.categoryPrimary)
                        put("category_secondary", exp.categorySecondary)
                        put("purchase_platform", exp.purchasePlatform)
                        put("payment_method", exp.paymentMethodDisplay())
                        put("order_no", exp.orderNo)
                        put("occurred_at_text", LedgerTimeFormatters.formatFullDateTime(exp.occurredAt))
                        put("existing_source_apps", JSONArray(sourceApps))
                        put("existing_source_packages", JSONArray(sourcePackages))
                    })
                }
                val result = JSONObject().apply {
                    put("count", matches.size)
                    put("expenses", arr)
                }.toString()
                result to seenIds
            }

            AgentToolSchemas.TOOL_LOOKUP_MEMORY -> {
                val keywords = mutableListOf<String>()
                val kwArr = args.optJSONArray("merchant_keywords")
                if (kwArr != null) {
                    for (i in 0 until kwArr.length()) {
                        kwArr.optString(i).trim().takeIf { it.isNotBlank() }?.let(keywords::add)
                    }
                }
                val cardLast4 = args.optString("card_last4", "").filter { it.isDigit() }.takeLast(4)
                val allMemories = store.getAllMemories()

                val matchedCategories = JSONArray()
                val matchedAliases = JSONArray()
                val ownCards = JSONArray()

                allMemories.forEach { mem ->
                    when (mem.type) {
                        MemoryType.MERCHANT_CATEGORY -> {
                            val hit = keywords.isEmpty() || keywords.any { kw ->
                                mem.matchKey.contains(kw, ignoreCase = true) || kw.contains(mem.matchKey, ignoreCase = true)
                            }
                            if (hit) {
                                matchedCategories.put(JSONObject().apply {
                                    put("merchant", mem.matchKey)
                                    put("category_primary", mem.valuePrimary)
                                    put("category_secondary", mem.valueSecondary)
                                    put("hit_count", mem.hitCount)
                                })
                            }
                        }

                        MemoryType.MERCHANT_ALIAS -> {
                            val hit = keywords.isEmpty() || keywords.any { kw ->
                                mem.matchKey.contains(kw, ignoreCase = true) ||
                                    kw.contains(mem.matchKey, ignoreCase = true) ||
                                    mem.valuePrimary.contains(kw, ignoreCase = true)
                            }
                            if (hit) {
                                matchedAliases.put(JSONObject().apply {
                                    put("alias", mem.matchKey)
                                    put("canonical_merchant", mem.valuePrimary)
                                })
                            }
                        }

                        MemoryType.OWN_CARD_LAST4 -> {
                            val hit = cardLast4.isBlank() || mem.matchKey == cardLast4
                            if (hit) {
                                ownCards.put(JSONObject().apply {
                                    put("last4", mem.matchKey)
                                    put("payment_method", mem.valuePrimary)
                                })
                            }
                        }
                    }
                }

                // 若用户自定义支付方式里也含 4 位卡号，补充返回以提升识别准确率
                if (cardLast4.length == 4) {
                    settings.allPaymentMethods()
                        .filter { it.contains(cardLast4) }
                        .forEach { methodName ->
                            ownCards.put(JSONObject().apply {
                                put("last4", cardLast4)
                                put("payment_method", methodName)
                            })
                        }
                }

                val result = JSONObject().apply {
                    put("merchant_categories", matchedCategories)
                    put("merchant_aliases", matchedAliases)
                    put("own_cards", ownCards)
                }.toString()
                result to emptyList()
            }

            else -> JSONObject().put("error", "未知只读工具: ${call.name}").toString() to emptyList()
        }
    }

    private fun parseTerminalAction(
        call: ToolCallRequest,
        fallbackCandidateIds: List<Long>,
        defaultTimeMillis: Long
    ): AgentTerminalAction {
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrElse { JSONObject() }
        val reason = args.optString("reason", "").trim()

        return when (call.name) {
            AgentToolSchemas.TOOL_CREATE_EXPENSE -> {
                val txType = TransactionType.fromName(args.optString("transaction_type", "EXPENSE"))
                val amountMinor = args.optLong("amount_minor", 0L)
                if (amountMinor <= 0L) {
                    return AgentTerminalAction.IgnoreEvent("NON_TRANSACTION", reason.ifBlank { "金额无效，已忽略" })
                }
                val (p, s) = CategoryTaxonomy.normalize(
                    args.optString("category_primary", ""),
                    args.optString("category_secondary", ""),
                    type = txType
                )
                val occurredAt = LedgerTimeFormatters.parseOccurredAtText(args.optString("occurred_at_text", ""))
                    ?: defaultTimeMillis
                AgentTerminalAction.CreateExpense(
                    transactionType = txType,
                    amountMinor = amountMinor,
                    currency = args.optString("currency", "CNY").ifBlank { "CNY" }.uppercase(),
                    merchant = args.optString("merchant", "").trim(),
                    categoryPrimary = p,
                    categorySecondary = s,
                    items = ExpenseItemCodec.fromAnyJsonValue(args.opt("items")),
                    purchasePlatform = args.optString("purchase_platform", "").trim(),
                    paymentMethod = args.optString("payment_method", "").trim(),
                    orderNo = args.optString("order_no", "").trim(),
                    occurredAtMillis = occurredAt,
                    note = args.optString("note", "").trim(),
                    reason = reason.ifBlank { "Agent 判定为独立新账单" }
                )
            }

            AgentToolSchemas.TOOL_MERGE_INTO_EXPENSE -> {
                val targetId = args.optLong("target_expense_id", -1L)
                if (targetId <= 0L) {
                    return AgentTerminalAction.DeferToUser(
                        candidateExpenseIds = fallbackCandidateIds,
                        transactionType = TransactionType.EXPENSE,
                        suggestedAmountMinor = args.optLong("corrected_amount_minor", 0L).coerceAtLeast(1L),
                        currency = "CNY",
                        merchant = args.optString("merchant", "").trim(),
                        categoryPrimary = args.optString("category_primary", "其他").trim(),
                        categorySecondary = args.optString("category_secondary", "").trim(),
                        items = ExpenseItemCodec.fromAnyJsonValue(args.opt("items")),
                        purchasePlatform = args.optString("purchase_platform", "").trim(),
                        paymentMethod = args.optString("payment_method", "").trim(),
                        orderNo = args.optString("order_no", "").trim(),
                        reason = reason.ifBlank { "目标合并账单无效，请手动确认" }
                    )
                }
                val corrected = if (args.has("corrected_amount_minor") && !args.isNull("corrected_amount_minor")) {
                    args.optLong("corrected_amount_minor").takeIf { it > 0L }
                } else null
                AgentTerminalAction.MergeIntoExpense(
                    targetExpenseId = targetId,
                    merchant = args.optString("merchant", "").trim(),
                    categoryPrimary = args.optString("category_primary", "").trim(),
                    categorySecondary = args.optString("category_secondary", "").trim(),
                    items = ExpenseItemCodec.fromAnyJsonValue(args.opt("items")),
                    purchasePlatform = args.optString("purchase_platform", "").trim(),
                    paymentMethod = args.optString("payment_method", "").trim(),
                    orderNo = args.optString("order_no", "").trim(),
                    correctedAmountMinor = corrected,
                    amountCorrectionReason = args.optString("amount_correction_reason", "").trim(),
                    noteAppend = args.optString("note_append", "").trim(),
                    reason = reason.ifBlank { "Agent 跨应用关联并补全账单" }
                )
            }

            AgentToolSchemas.TOOL_APPLY_REFUND -> {
                val targetId = if (args.has("target_expense_id") && !args.isNull("target_expense_id")) {
                    args.optLong("target_expense_id", -1L).takeIf { it > 0L }
                } else null
                val refundMinor = args.optLong("refund_amount_minor", 0L)
                if (refundMinor <= 0L) {
                    return AgentTerminalAction.IgnoreEvent("NON_TRANSACTION", reason.ifBlank { "退款金额无效，已忽略" })
                }
                AgentTerminalAction.ApplyRefund(
                    targetExpenseId = targetId,
                    refundAmountMinor = refundMinor,
                    currency = args.optString("currency", "CNY").ifBlank { "CNY" }.uppercase(),
                    merchant = args.optString("merchant", "").trim(),
                    paymentMethod = args.optString("payment_method", "").trim(),
                    orderNo = args.optString("order_no", "").trim(),
                    reason = reason.ifBlank { "退款净额抵扣原账单" }
                )
            }

            AgentToolSchemas.TOOL_IGNORE_EVENT -> AgentTerminalAction.IgnoreEvent(
                reasonType = args.optString("reason_type", "NON_TRANSACTION").trim(),
                reason = reason.ifBlank { "非有效收支或内部资金划转" }
            )

            else -> {
                val txType = TransactionType.fromName(args.optString("transaction_type", "EXPENSE"))
                val candArr = args.optJSONArray("candidate_expense_ids")
                val candIds = buildList {
                    if (candArr != null) {
                        for (i in 0 until candArr.length()) {
                            candArr.optLong(i, -1L).takeIf { it > 0L }?.let(::add)
                        }
                    }
                    if (isEmpty()) addAll(fallbackCandidateIds.take(5))
                }
                val (p, s) = CategoryTaxonomy.normalize(
                    args.optString("category_primary", "其他"),
                    args.optString("category_secondary", ""),
                    type = txType
                )
                AgentTerminalAction.DeferToUser(
                    candidateExpenseIds = candIds,
                    transactionType = txType,
                    suggestedAmountMinor = args.optLong("suggested_amount_minor", 0L).coerceAtLeast(1L),
                    currency = args.optString("currency", "CNY").ifBlank { "CNY" }.uppercase(),
                    merchant = args.optString("merchant", "").trim(),
                    categoryPrimary = p,
                    categorySecondary = s,
                    items = ExpenseItemCodec.fromAnyJsonValue(args.opt("items")),
                    purchasePlatform = args.optString("purchase_platform", "").trim(),
                    paymentMethod = args.optString("payment_method", "").trim(),
                    orderNo = args.optString("order_no", "").trim(),
                    reason = reason.ifBlank { "证据不足，请手动确认归属" }
                )
            }
        }
    }

    private fun extractFallbackAmountMinor(text: String): Long {
        val m = FALLBACK_AMOUNT_REGEX.find(text) ?: return 0L
        val numStr = m.groupValues[1].replace(",", "")
        val d = numStr.toDoubleOrNull() ?: return 0L
        return (d * 100.0).roundToLong().coerceAtLeast(0L)
    }

    companion object {
        private val FALLBACK_AMOUNT_REGEX = Regex("""(\d+(?:,\d{3})*(?:\.\d{1,2})?)""")
    }
}
