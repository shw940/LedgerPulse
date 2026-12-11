package com.solstice.ledger.core.ai

import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.ExtractedTransaction
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MergedExpensePayload
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import org.json.JSONArray
import org.json.JSONObject

class ExpenseAiAssistImpl(
    private val transport: OpenAiChatTransport,
    private val settingsProvider: () -> AiSettings
) : ExpenseAiAssist {
    override suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction {
        if (images.isEmpty()) {
            throw RecognitionException("未提供待识别图片")
        }
        val settings = settingsProvider()
        val config = settings.modelConfig
        val imageCount = images.size
        val platformsHint = settings.allPurchasePlatforms().joinToString("、")
        val methodsHint = settings.allPaymentMethods().joinToString("、")
        val systemPrompt = """
            你是多模态收支账单识别引擎（VLM）。用户上传了 $imageCount 张照片/截图，它们共同描述【同一笔消费支出或收入】（例如：订单详情页 + 支付扣款页，小票分段拍摄，或工资/收款到账截图）。
            请综合所有图片中的互补信息，合并提取出唯一一条最完整的结构化收支 JSON。
            核心规则：
            1. 同时支持识别真实支出（EXPENSE）与真实收入（INCOME，如工资、收款、理财收益、退款）。若全部图片均不是收支凭证，返回 is_expense=false。
            2. transaction_type 填 "EXPENSE" 或 "INCOME"。
            3. 多张图只输出【一条】合并后的记录，严禁把多张图拆成多笔重复累加金额；amount_minor 为最终金额的最小货币单位整数（如 ¥18.90 -> 1890）。
            4. 分类（一级 + 二级）必须严格从以下层级选择：${CategoryTaxonomy.promptDescription()}；无法细分二级时 category_secondary 填 ""。
            5. 支付信息三要素：
               - merchant：最终收款商户名。
               - purchase_platform：下单平台（参考：[$platformsHint]，未知填 ""）。
               - payment_method：真实资金支付方式（参考：[$methodsHint]；微信/支付宝调用银行卡付款时填该银行卡而非微信零钱，未知填 ""）。
            6. item_summary 必须是商品与费用明细数组（每项含 name、quantity 数量整数默认 1、unit_price_minor 单价整数最小货币单位，未知填 null）：
               - 组合商品/套餐整体算作 1 件商品（quantity=1），多张图拍到重复商品行时需去重；
               - 必须包含所有实际收取的非零附加费（如「打包费」「配送费」「运费」「服务费」，unit_price_minor 为正整数）；
               - 必须包含所有实际抵扣的非零优惠/红包（如「美团红包」「满减优惠」「店铺券」「积分抵扣」，unit_price_minor 为负整数，例如 -¥5 填 -500）；
               - 忽略 0 元免费/赠送项（如「免配送费」「黑金会员免费」「商家赠送」）；
               - 请自检所有 item_summary 的 quantity * unit_price_minor 之和尽量等于最终实付 amount_minor（例如：橙C美式 2100 + 打包费 100 + 美团红包 -500 = 实付 1700）；未出现明细返回 []。
            7. occurred_at_text：若图片中明确出现交易日期与时间，输出 "YYYY-MM-DD HH:mm"（24 小时制）；若未出现完整日期时间则填空字符串 ""。
            8. 未知文本字段填空字符串 ""。仅输出纯 JSON 对象：
            {
              "is_expense": true,
              "transaction_type": "EXPENSE",
              "ignore_reason": "",
              "amount_minor": 1890,
              "currency": "CNY",
              "merchant": "瑞幸咖啡",
              "category_primary": "餐饮",
              "category_secondary": "饮品",
              "item_summary": [
                {"name": "生椰拿铁", "quantity": 1, "unit_price_minor": 1890}
              ],
              "purchase_platform": "美团",
              "payment_method": "招商银行储蓄卡 *1234",
              "order_no": "",
              "occurred_at_text": ""
            }
        """.trimIndent()

        val userPrompt = if (imageCount == 1) {
            "请识别这张图片中的消费支出信息并按要求返回严格 JSON。"
        } else {
            "这 $imageCount 张图片属于同一笔消费，请综合全部图片的互补信息合并提取为唯一一条消费支出 JSON。"
        }

        val content = transport.chatVision(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            images = images,
            configOverride = config
        )
        return parseExtractedJson(content, defaultTime = System.currentTimeMillis(), tag = config.modelId)
    }

    override suspend fun mergeIntoExpense(
        target: Expense,
        targetEvidences: List<TransactionEvidence>,
        incomingEvidences: List<TransactionEvidence>
    ): MergedExpensePayload {
        val config = settingsProvider().modelConfig
        val systemPrompt = """
            用户已确认将新凭证合并到指定账单。请综合目标账单与所有关联凭证的互补字段，输出一份最完整准确的 merged_expense JSON。
            规则：商户名优先选具体消费品牌；payment_method 有具体银行卡/信用卡时优先保留卡而非微信零钱；分类遵循：${CategoryTaxonomy.promptDescription()}；不可留空已有信息。
            仅输出纯 JSON：
            {
              "merchant": "",
              "category_primary": "",
              "category_secondary": "",
              "item_summary": [{"name": "", "quantity": 1, "unit_price_minor": null}],
              "purchase_platform": "",
              "payment_method": "",
              "order_no": "",
              "occurred_at": 1700000000000
            }
        """.trimIndent()

        val payload = JSONObject().apply {
            put("target_expense", JSONObject().apply {
                put("amount_minor", target.amountMinor)
                put("currency", target.currency)
                put("merchant", target.merchant)
                put("category_primary", target.categoryPrimary)
                put("category_secondary", target.categorySecondary)
                put("item_summary", ExpenseItemCodec.toJsonArray(target.items))
                put("purchase_platform", target.purchasePlatform)
                put("payment_method", target.paymentMethodDisplay())
                put("order_no", target.orderNo)
                put("occurred_at", target.occurredAt)
            })
            put("existing_evidences", JSONArray().apply {
                targetEvidences.forEach { put(evidenceToJson(it)) }
            })
            put("incoming_evidences", JSONArray().apply {
                incomingEvidences.forEach { put(evidenceToJson(it)) }
            })
        }.toString()

        val content = transport.chatText(systemPrompt, payload, config)
        val obj = parseAiJsonObject(content)
        return parseMergedPayload(obj, fallback = target)
    }

    private fun parseExtractedJson(content: String, defaultTime: Long, tag: String): ExtractedTransaction {
        val obj = parseAiJsonObject(content)
        val isRecordable = obj.optBoolean("is_expense", obj.optBoolean("is_recordable", false))
        if (!isRecordable) {
            return ExtractedTransaction(
                isExpense = false,
                ignoreReason = obj.optNonNullString("ignore_reason", "非有效收支"),
                recognizerTag = tag
            )
        }
        val amountMinor = obj.optLong("amount_minor", 0L)
        if (amountMinor <= 0L) {
            throw RecognitionException("AI 未返回有效金额 amount_minor")
        }
        val txType = TransactionType.fromName(obj.optNonNullString("transaction_type", "EXPENSE"))
        val (primary, secondary) = CategoryTaxonomy.normalize(
            obj.optNonNullString("category_primary"),
            obj.optNonNullString("category_secondary"),
            type = txType
        )
        val parsedOccurredAt = LedgerTimeFormatters.parseOccurredAtText(obj.optNonNullString("occurred_at_text"))
            ?: defaultTime
        val parsedPaymentMethod = obj.optNonNullString("payment_method").trim()
            .ifBlank { obj.optNonNullString("funding_account").trim() }
            .ifBlank { obj.optNonNullString("payment_channel").trim() }
        return ExtractedTransaction(
            isExpense = true,
            transactionType = txType,
            amountMinor = amountMinor,
            currency = obj.optNonNullString("currency", "CNY").ifBlank { "CNY" }.uppercase(),
            merchant = obj.optNonNullString("merchant").trim(),
            categoryPrimary = primary,
            categorySecondary = secondary,
            items = ExpenseItemCodec.sanitize(ExpenseItemCodec.fromAnyJsonValue(obj.opt("item_summary"))),
            purchasePlatform = obj.optNonNullString("purchase_platform").trim(),
            paymentChannel = obj.optNonNullString("payment_channel").trim(),
            fundingAccount = parsedPaymentMethod,
            orderNo = obj.optNonNullString("order_no").trim(),
            occurredAt = parsedOccurredAt,
            recognizerTag = tag
        )
    }

    private fun parseMergedPayload(obj: JSONObject, fallback: Expense): MergedExpensePayload {
        val (primary, secondary) = CategoryTaxonomy.normalize(
            obj.optNonNullString("category_primary", fallback.categoryPrimary),
            obj.optNonNullString("category_secondary", fallback.categorySecondary),
            type = fallback.transactionType
        )
        val occurredAt = obj.optLong("occurred_at", fallback.occurredAt).let {
            if (it > 1_000_000_000_000L) it else fallback.occurredAt
        }
        val mergedPaymentMethod = obj.optNonNullString("payment_method").trim()
            .ifBlank { obj.optNonNullString("funding_account").trim() }
            .ifBlank { fallback.paymentMethodDisplay() }
        val items = ExpenseItemCodec.fromAnyJsonValue(obj.opt("item_summary"))
        return MergedExpensePayload(
            merchant = obj.optNonNullString("merchant").trim().ifBlank { fallback.merchant },
            categoryPrimary = primary,
            categorySecondary = secondary,
            items = ExpenseItemCodec.sanitize(items).ifEmpty { fallback.items },
            purchasePlatform = obj.optNonNullString("purchase_platform").trim().ifBlank { fallback.purchasePlatform },
            paymentChannel = obj.optNonNullString("payment_channel").trim().ifBlank { fallback.paymentChannel },
            fundingAccount = mergedPaymentMethod,
            orderNo = obj.optNonNullString("order_no").trim().ifBlank { fallback.orderNo },
            occurredAt = occurredAt
        )
    }

    private fun evidenceToJson(ev: TransactionEvidence): JSONObject = JSONObject().apply {
        put("transaction_type", ev.transactionType.name)
        put("source_type", ev.sourceType.name)
        put("source_app", ev.sourceAppName)
        put("source_package", ev.sourceAppPackage)
        put("amount_minor", ev.amountMinor)
        put("currency", ev.currency)
        put("merchant", ev.merchant)
        put("category_primary", ev.categoryPrimary)
        put("category_secondary", ev.categorySecondary)
        put("item_summary", ExpenseItemCodec.toJsonArray(ev.items))
        put("purchase_platform", ev.purchasePlatform)
        put("payment_method", ev.fundingAccount.ifBlank { ev.paymentChannel })
        put("order_no", ev.orderNo)
        put("occurred_at", ev.occurredAt)
        put("occurred_at_text", LedgerTimeFormatters.formatTimeWithSeconds(ev.occurredAt))
    }
}
