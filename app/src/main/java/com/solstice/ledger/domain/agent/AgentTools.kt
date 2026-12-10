package com.solstice.ledger.domain.agent

import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.TransactionType
import org.json.JSONArray
import org.json.JSONObject

data class ToolCallRequest(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AgentChatResponse(
    val content: String,
    val toolCalls: List<ToolCallRequest>
)

/**
 * DeepSeek Tool-Calling 传输层抽象（生产环境由 MultiProtocolAiRecognizer 实现，单测可纯 JVM 替身注入）
 */
interface DeepSeekToolChatClient {
    suspend fun chatWithTools(
        messages: JSONArray,
        tools: JSONArray
    ): AgentChatResponse
}

/**
 * Agent 决策终结动作（所有写库与忽略动作均由此收敛，由本地护栏校验后串行执行）
 */
sealed class AgentTerminalAction {
    abstract val reason: String

    data class CreateExpense(
        val transactionType: TransactionType,
        val amountMinor: Long,
        val currency: String,
        val merchant: String,
        val categoryPrimary: String,
        val categorySecondary: String,
        val items: List<ExpenseItem>,
        val purchasePlatform: String,
        val paymentMethod: String,
        val orderNo: String,
        val occurredAtMillis: Long?,
        val note: String,
        override val reason: String
    ) : AgentTerminalAction()

    data class MergeIntoExpense(
        val targetExpenseId: Long,
        val merchant: String,
        val categoryPrimary: String,
        val categorySecondary: String,
        val items: List<ExpenseItem>,
        val purchasePlatform: String,
        val paymentMethod: String,
        val orderNo: String,
        /** 优惠/立减差额修正：仅当银行/支付实扣与原商家订单价不同时填写，以实扣金额为准 */
        val correctedAmountMinor: Long? = null,
        val amountCorrectionReason: String = "",
        val noteAppend: String = "",
        override val reason: String
    ) : AgentTerminalAction()

    data class ApplyRefund(
        /** 查找到的原消费账单 ID；若 30 天内查无原单则置空，本地自动降级记为一笔「退款」收入 */
        val targetExpenseId: Long?,
        val refundAmountMinor: Long,
        val currency: String,
        val merchant: String,
        val paymentMethod: String,
        val orderNo: String,
        override val reason: String
    ) : AgentTerminalAction()

    data class IgnoreEvent(
        val reasonType: String,
        override val reason: String
    ) : AgentTerminalAction()

    data class DeferToUser(
        val candidateExpenseIds: List<Long>,
        val transactionType: TransactionType,
        val suggestedAmountMinor: Long,
        val currency: String,
        val merchant: String,
        val categoryPrimary: String,
        val categorySecondary: String,
        val items: List<ExpenseItem>,
        val purchasePlatform: String,
        val paymentMethod: String,
        val orderNo: String,
        override val reason: String
    ) : AgentTerminalAction()
}

data class AgentDecisionResult(
    val action: AgentTerminalAction,
    val turnsUsed: Int,
    val recognizerTag: String = "DeepSeek-Agent"
)

/**
 * 100% 静态不变的 System Prompt 与 Tools Schema：
 * 严禁混入当前时间戳、用户自定义卡名等动态字段，确保 DeepSeek 服务端磁盘前缀缓存（Context Caching）稳定命中。
 */
object AgentToolSchemas {

    const val TOOL_SEARCH_RECENT_EXPENSES = "search_recent_expenses"
    const val TOOL_LOOKUP_MEMORY = "lookup_memory"

    const val TOOL_CREATE_EXPENSE = "create_expense"
    const val TOOL_MERGE_INTO_EXPENSE = "merge_into_expense"
    const val TOOL_APPLY_REFUND = "apply_refund"
    const val TOOL_IGNORE_EVENT = "ignore_event"
    const val TOOL_DEFER_TO_USER = "defer_to_user"

    val TERMINAL_TOOL_NAMES = setOf(
        TOOL_CREATE_EXPENSE,
        TOOL_MERGE_INTO_EXPENSE,
        TOOL_APPLY_REFUND,
        TOOL_IGNORE_EVENT,
        TOOL_DEFER_TO_USER
    )

    val STATIC_SYSTEM_PROMPT: String = """
        你是「清记」App 的个人自动记账自主 Agent。你收到一条 Android 支付/订单/银行通知或银行短信，必须通过调用工具完成决策。

        【核心业务规则】
        1. 先查再定（并行查库与记忆）：
           - 面对任何有效支付、银行扣款、延迟短信、退款/撤销/冲正、疑似转账事件，第 1 轮应【并行】调用 `search_recent_expenses` 与 `lookup_memory`，核对历史账单和用户记忆后再调用终结工具。
           - 只有非常明显的非交易噪音（如聊天、营销、余额提醒）才可在第 1 轮直接调用 `ignore_event`。
        2. 反查时间窗规范：
           - 常规支付/商家通知：查近 0.05 小时（约 3 分钟）同金额或相近金额账单；
           - 银行扣款短信 / 延迟银行通知：查近 2 小时（window_hours=2），金额范围可略放宽（例如实扣可能比原订单价低，查 amount_min=实扣, amount_max=实扣*1.5），识别优惠立减差额；
           - 退款 / 撤销 / 冲正 / 原路退回：查近 720 小时（30 天，transaction_type="EXPENSE"），按商户或金额区间回溯原消费账单。
        3. 四大高难场景判断准则：
           - 【跨应用合并 & 延迟银行短信】：商户一致/等价（如 瑞幸咖啡 与 财付通-瑞幸）或订单号一致且不与已有来源 App 重复连买，调用 `merge_into_expense` 补全商户、分类、平台或真实银行卡；若银行实扣与原订单价有优惠立减差额，在 `merge_into_expense` 中填写 `corrected_amount_minor`（以银行/支付实扣为准）并在 `note_append` 注明原价与立减说明。
           - 【严防同源连买误合】：若候选账单的 `existing_source_apps` 已包含当前通知的来源应用且无相同 `order_no`，严禁直接合并（应 `create_expense` 新建，或高度疑似时 `defer_to_user`）。
           - 【退款 / 撤销 / 冲正】：找到高置信原消费账单时调用 `apply_refund(target_expense_id=原单ID)` 净额抵扣/冲销原单；若 30 天内查无原单则 `apply_refund(target_expense_id=null)` 降级记为「退款」收入；若有多个模糊候选则 `defer_to_user`。
           - 【内部转账 / 信用卡还款 / 零钱提现充值】：结合 `lookup_memory` 返回的 `OWN_CARD_LAST4` 名下银行卡尾号或明显自转文案（如“信用卡还款”“零钱提现至本人储蓄卡”），高置信确认属于自己名下资金搬家时，调用 `ignore_event(reason_type="INTERNAL_TRANSFER" / "CREDIT_CARD_REPAYMENT" / "WALLET_TOPUP_WITHDRAW")` 静默忽略，不计入收支。
        4. 证据不足或多候选时：严禁猜测改库，必须调用 `defer_to_user` 并用 1 句简明中文说明理由，交给用户拍板。
        5. 字段规范：
           - 分类（一级 + 二级）必须严格从以下层级中选择：${CategoryTaxonomy.promptDescription()}；无法细分二级时 `category_secondary` 填 ""。
           - 支付三要素严格区分：
             * `merchant`：最终收款商户名（优先具体品牌名，绝不填泛化的“财付通”）；
             * `purchase_platform`：下单平台（如美团、淘宝、京东、拼多多、抖音、微信小程序、线下门店等，未知填 ""）；
             * `payment_method`：真实资金出口（关键规则：通过微信/支付宝刷银行卡或信用卡付款时，填实际银行卡/信用卡如「招商银行储蓄卡 *1234」，不算微信零钱；仅明确用零钱/余额/花呗时填对应项；优先匹配用户消息里提供的已有名称与记忆）。
           - `items`：商品与费用明细数组（每项含 name、quantity 默认 1、unit_price_minor 未知填 null）；外卖套餐整体算 1 件；若明确出现非零附加费（如打包费、实付配送费）填正数单价，非零优惠抵扣（如红包、满减、店铺券）填负数单价（如 -500），忽略 0 元免费项，尽量使明细求和等于实付总额。
           - 金额一律使用整数最小货币单位（如 ¥18.90 -> 1890）。
        6. 必须通过调用且仅调用一个终结工具结束决策，不要输出长段解释文本。
    """.trimIndent()

    val STATIC_TOOLS_JSON_STRING: String = buildToolsJsonString()

    fun buildStaticToolsArray(): JSONArray = JSONArray(STATIC_TOOLS_JSON_STRING)

    private fun buildToolsJsonString(): String {
        val itemSchema = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("name", prop("string", "商品名称"))
                put("quantity", prop("integer", "商品数量，默认1"))
                put("unit_price_minor", JSONObject().apply {
                    put("type", JSONArray(listOf("integer", "null")))
                    put("description", "单价（分），商品与附加费填正整数，红包/满减等优惠抵扣填负整数，未知填 null")
                })
            })
            put("required", JSONArray(listOf("name")))
        }

        val tools = JSONArray().apply {
            // 1. 只读工具：跨时间窗检索历史账单
            put(functionTool(
                name = TOOL_SEARCH_RECENT_EXPENSES,
                description = "只读查询本地历史账单。支持按时间窗（最多720小时即30天）、金额区间、关键词和收支类型检索，用于跨应用合并、延迟短信补全、优惠差额核对与退款回溯。",
                properties = JSONObject().apply {
                    put("window_hours", prop("number", "向前反查小时数，例如 0.05(3分钟)、2(延迟短信)、720(30天退款)"))
                    put("amount_min_minor", prop("integer", "可选：最小金额（分）"))
                    put("amount_max_minor", prop("integer", "可选：最大金额（分）"))
                    put("keyword", prop("string", "可选：商户/平台/卡尾号/商品关键词"))
                    put("transaction_type", prop("string", "可选：EXPENSE 或 INCOME"))
                },
                required = listOf("window_hours")
            ))

            // 2. 只读工具：查询本地自学习记忆
            put(functionTool(
                name = TOOL_LOOKUP_MEMORY,
                description = "只读查询本地自学习记忆：商户分类偏好、商户别名映射、用户本人名下银行卡尾号（用于识别内部互转与补全卡名）。",
                properties = JSONObject().apply {
                    put("merchant_keywords", JSONObject().apply {
                        put("type", "array")
                        put("items", JSONObject().put("type", "string"))
                        put("description", "待查商户名或别名关键词列表")
                    })
                    put("card_last4", prop("string", "可选：通知/短信中出现的4位银行卡尾号"))
                },
                required = emptyList()
            ))

            // 3. 终结工具：新建账单
            put(functionTool(
                name = TOOL_CREATE_EXPENSE,
                description = "终结动作：确认为一笔独立的新支出或新收入时调用，立即落库。",
                properties = JSONObject().apply {
                    put("transaction_type", prop("string", "EXPENSE 或 INCOME"))
                    put("amount_minor", prop("integer", "金额（最小货币单位整数，>0）"))
                    put("currency", prop("string", "3位币种码，默认 CNY"))
                    put("merchant", prop("string", "商户或收入来源名称"))
                    put("category_primary", prop("string", "一级分类"))
                    put("category_secondary", prop("string", "二级分类，无则填空字符串"))
                    put("items", JSONObject().apply {
                        put("type", "array")
                        put("items", itemSchema)
                    })
                    put("purchase_platform", prop("string", "购买平台，未知填空字符串"))
                    put("payment_method", prop("string", "真实支付方式，未知填空字符串"))
                    put("order_no", prop("string", "交易订单号，无则填空字符串"))
                    put("occurred_at_text", prop("string", "交易时间 YYYY-MM-DD HH:mm，未知填空字符串"))
                    put("note", prop("string", "简短备注，无则填空字符串"))
                    put("reason", prop("string", "简短中文判断理由"))
                },
                required = listOf("transaction_type", "amount_minor", "merchant", "category_primary", "reason")
            ))

            // 4. 终结工具：合并到已有账单（含延迟短信补卡与优惠差额修正）
            put(functionTool(
                name = TOOL_MERGE_INTO_EXPENSE,
                description = "终结动作：高置信确认当前事件属于已有账单 target_expense_id 时调用。可补全商户/分类/平台/支付方式/商品；若遇优惠立减差额，可传 corrected_amount_minor 将账单修正为实际扣款金额。",
                properties = JSONObject().apply {
                    put("target_expense_id", prop("integer", "目标已有账单 ID"))
                    put("merchant", prop("string", "补全后的商户名，未知填空字符串保留原值"))
                    put("category_primary", prop("string", "补全后的一级分类，未知填空字符串保留原值"))
                    put("category_secondary", prop("string", "补全后的二级分类，未知填空字符串"))
                    put("items", JSONObject().apply {
                        put("type", "array")
                        put("items", itemSchema)
                    })
                    put("purchase_platform", prop("string", "补全后的购买平台，未知填空字符串"))
                    put("payment_method", prop("string", "补全后的真实支付方式（银行卡优先于微信零钱）"))
                    put("order_no", prop("string", "补全后的订单号"))
                    put("corrected_amount_minor", prop("integer", "可选：仅当银行/支付实扣与原单存在优惠立减差额时填写实扣金额（分）"))
                    put("amount_correction_reason", prop("string", "可选：差额修正说明，如 满减立减3元"))
                    put("note_append", prop("string", "可选：追加到备注的简短留痕"))
                    put("reason", prop("string", "简短中文合并理由"))
                },
                required = listOf("target_expense_id", "reason")
            ))

            // 5. 终结工具：退款 / 撤销 / 冲正净额抵扣
            put(functionTool(
                name = TOOL_APPLY_REFUND,
                description = "终结动作：处理退款、交易撤销或冲正。若查到原消费账单传 target_expense_id 做净额抵扣/全额冲销；若30天内查无原单则不传 target_expense_id，本地自动降级记为退款收入。",
                properties = JSONObject().apply {
                    put("target_expense_id", JSONObject().apply {
                        put("type", JSONArray(listOf("integer", "null")))
                        put("description", "原消费账单 ID；查无原单传 null")
                    })
                    put("refund_amount_minor", prop("integer", "退款/冲正金额（分，>0）"))
                    put("currency", prop("string", "币种，默认 CNY"))
                    put("merchant", prop("string", "退款商户名"))
                    put("payment_method", prop("string", "退回的支付方式/银行卡"))
                    put("order_no", prop("string", "关联订单号，无则填空字符串"))
                    put("reason", prop("string", "简短中文退款冲销理由"))
                },
                required = listOf("refund_amount_minor", "merchant", "reason")
            ))

            // 6. 终结工具：忽略非交易或内部资金划转
            put(functionTool(
                name = TOOL_IGNORE_EVENT,
                description = "终结动作：忽略非交易消息，或忽略已确认的本人账户内部转账、信用卡还款、零钱提现/充值。",
                properties = JSONObject().apply {
                    put("reason_type", prop("string", "NON_TRANSACTION | INTERNAL_TRANSFER | CREDIT_CARD_REPAYMENT | WALLET_TOPUP_WITHDRAW"))
                    put("reason", prop("string", "简短中文忽略理由"))
                },
                required = listOf("reason_type", "reason")
            ))

            // 7. 终结工具：证据不足交由用户确认
            put(functionTool(
                name = TOOL_DEFER_TO_USER,
                description = "终结动作：当存在多个模糊候选、延迟短信无商户指向、或退款无法确定归属哪笔原单时调用，不修改原账单，送入首页待确认队列并说明原因。",
                properties = JSONObject().apply {
                    put("candidate_expense_ids", JSONObject().apply {
                        put("type", "array")
                        put("items", JSONObject().put("type", "integer"))
                        put("description", "疑似关联的候选账单 ID 列表")
                    })
                    put("transaction_type", prop("string", "EXPENSE 或 INCOME"))
                    put("suggested_amount_minor", prop("integer", "提取到的金额（分，>0）"))
                    put("currency", prop("string", "币种，默认 CNY"))
                    put("merchant", prop("string", "提取到的商户名"))
                    put("category_primary", prop("string", "建议一级分类"))
                    put("category_secondary", prop("string", "建议二级分类"))
                    put("items", JSONObject().apply {
                        put("type", "array")
                        put("items", itemSchema)
                    })
                    put("purchase_platform", prop("string", "建议购买平台"))
                    put("payment_method", prop("string", "提取到的支付方式"))
                    put("order_no", prop("string", "订单号"))
                    put("reason", prop("string", "1句给用户看的人话原因"))
                },
                required = listOf("suggested_amount_minor", "reason")
            ))
        }
        return tools.toString()
    }

    private fun prop(type: String, description: String): JSONObject = JSONObject().apply {
        put("type", type)
        put("description", description)
    }

    private fun functionTool(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>
    ): JSONObject = JSONObject().apply {
        put("type", "function")
        put("function", JSONObject().apply {
            put("name", name)
            put("description", description)
            put("parameters", JSONObject().apply {
                put("type", "object")
                put("properties", properties)
                put("required", JSONArray(required))
            })
        })
    }
}
