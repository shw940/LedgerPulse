package com.solstice.ledger.domain.recognition

import com.solstice.ledger.domain.agent.AgentChatResponse
import com.solstice.ledger.domain.agent.DeepSeekToolChatClient
import com.solstice.ledger.domain.agent.ToolCallRequest
import com.solstice.ledger.domain.importing.BatchCandidateStatus
import com.solstice.ledger.domain.importing.BatchExtractionResult
import com.solstice.ledger.domain.importing.RawBatchRecord
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.AiProtocol
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.CandidateExpenseContext
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseItemCodec
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.MatchDecision
import com.solstice.ledger.domain.model.MemoryType
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.model.TransactionEvidence
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.model.UserMemory
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 多协议远端 AI 识别客户端：
 * - 单一多模态模型同时负责文本提取、多图联合识图与交易关联；
 * - 原生支持 OpenAI 兼容 / Google Gemini / Anthropic Claude 三种协议；
 * - 支持自适应 max_tokens 上限协商与连接池驱逐重试，兼顾推理模型与息屏弱网场景；
 * - 彻底不依赖本地启发式回退：网络或配置错误直接抛 RecognitionException，交由上层失败重试队列或 UI 提示。
 */
class MultiProtocolAiRecognizer(
    private val settingsProvider: () -> AiSettings,
    private val memoriesProvider: suspend () -> List<UserMemory> = { emptyList() },
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
        .retryOnConnectionFailure(true)
        .build(),
    private val retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS
) : TransactionRecognizer, DeepSeekToolChatClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val resolvedMaxTokensByEndpoint = ConcurrentHashMap<String, Int>()

    private class HttpStatusException(
        val statusCode: Int,
        val rawBody: String
    ) : Exception("HTTP $statusCode") {
        fun formatMessage(): String {
            val snippet = rawBody.take(180).replace("\n", " ")
            return "HTTP $statusCode: $snippet"
        }
    }

    private class ResponseReadException(cause: Throwable) : IOException(cause)

    override suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction {
        val settings = settingsProvider()
        val config = requireConfigured(settings.modelConfig)
        val platformsHint = settings.allPurchasePlatforms().joinToString("、")
        val methodsHint = settings.allPaymentMethods().joinToString("、")
        val systemPrompt = """
            你是精准的个人收支记账提取引擎。请将一条 Android 支付/订单/银行/收款通知提取为严格 JSON。
            核心规则：
            1. 同时支持记录【个人支出（EXPENSE）】和【个人收入（INCOME）】（如工资到账、他人收款转账、红包、理财收益、退款到账）。如果是验证码、聊天消息、营销优惠券、未付款提醒或自己名下卡间互转，必须返回 is_expense=false。
            2. transaction_type 填 "EXPENSE"（支出）或 "INCOME"（收入）。
            3. 金额转为整数最小货币单位 amount_minor（例如 18.90 元 -> 1890）。
            4. 币种默认 CNY，若明确为其他币种填标准 3 位码（USD/HKD/EUR/JPY 等）。
            5. 分类（一级 + 二级）必须严格从以下层级中选择：${CategoryTaxonomy.promptDescription()}；若无法细分二级则 category_secondary 填空字符串 ""。
            6. 支付信息三要素严格区分：
               - merchant：最终收款商户名（如「瑞幸咖啡」「楼下便利店」，勿填泛化的“财付通”）。
               - purchase_platform：下单平台（参考：[$platformsHint]，如美团、淘宝、京东、拼多多、线下门店等，未知填 ""）。
               - payment_method：真实资金支付方式（参考：[$methodsHint]）。关键规则：若通过微信/支付宝调用银行卡或信用卡付款，payment_method 必须填实际银行卡/信用卡（如「招商银行储蓄卡 *1234」），不算微信零钱；只有明确用零钱/余额/花呗时才填对应项，未知填 ""。
            7. item_summary 必须是商品与费用明细数组（每项含 name、quantity 整数默认 1、unit_price_minor 整数最小货币单位，未知填 null）。组合商品或套餐整体算作 1 件（quantity=1）；若明确出现非零附加费（如打包费、实付配送费/运费）填正整数单价，非零优惠抵扣（如美团红包、满减、店铺券）填负整数单价（如 -500）；忽略 0 元免费项；未提及商品返回 []。
            8. 严禁臆造通知中未出现的信息；未知文本字段填空字符串 ""。
            仅输出 JSON 对象，不要输出任何额外解释或 markdown 标记：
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
              "purchase_platform": "微信小程序",
              "payment_method": "招商银行储蓄卡 *1234",
              "order_no": ""
            }
        """.trimIndent()

        val userPayload = JSONObject().apply {
            put("app_name", input.appName)
            put("package_name", input.packageName)
            put("time", LedgerTimeFormatters.formatFullDateTime(input.postTime))
            put("title", input.title)
            put("body", input.body)
        }.toString()

        val content = invokeTextModel(config, systemPrompt, userPayload)
        return parseExtractedJson(content, defaultTime = input.postTime, tag = config.modelId)
    }

    override suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction {
        val settings = settingsProvider()
        val config = requireConfigured(settings.modelConfig)
        if (images.isEmpty()) {
            throw RecognitionException("未提供待识别图片")
        }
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

        val content = invokeVisionModel(
            config = config,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            images = images
        )
        return parseExtractedJson(content, defaultTime = System.currentTimeMillis(), tag = config.modelId)
    }

    override suspend fun extractBatchFromTextChunk(
        chunkText: String,
        headerHint: String,
        sourceLabel: String
    ): BatchExtractionResult {
        val settings = settingsProvider()
        val config = requireConfigured(settings.modelConfig)
        if (chunkText.isBlank()) {
            return BatchExtractionResult(emptyList(), config.modelId)
        }
        val memories = runCatching { memoriesProvider() }.getOrDefault(emptyList())
        val systemPrompt = buildBatchSystemPrompt(settings, memories, isVision = false)
        val userPayload = buildString {
            append("来源文件：").append(sourceLabel).append('\n')
            append("当前系统年份参考：").append(LocalDate.now().year).append('\n')
            if (headerHint.isNotBlank()) {
                append("表头列说明：").append(headerHint).append('\n')
            }
            append("以下为待提取的账单流水记录，请逐行识别并按要求输出严格 JSON：\n")
            append(chunkText)
        }
        val content = invokeTextModel(config, systemPrompt, userPayload)
        return parseBatchExtractionJson(content, defaultTime = System.currentTimeMillis(), tag = config.modelId)
    }

    override suspend fun extractBatchFromImages(
        images: List<ImagePayload>,
        sourceLabel: String
    ): BatchExtractionResult {
        val settings = settingsProvider()
        val config = requireConfigured(settings.modelConfig)
        if (images.isEmpty()) {
            throw RecognitionException("未提供待识别图片")
        }
        val memories = runCatching { memoriesProvider() }.getOrDefault(emptyList())
        val systemPrompt = buildBatchSystemPrompt(settings, memories, isVision = true)
        val userPrompt = "来源：$sourceLabel。当前系统年份参考：${LocalDate.now().year}。请识别图片中出现的【每一笔】收支记录，按要求输出严格 JSON。"
        val content = invokeVisionModel(
            config = config,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            images = images
        )
        return parseBatchExtractionJson(content, defaultTime = System.currentTimeMillis(), tag = config.modelId)
    }

    private fun buildBatchSystemPrompt(
        settings: AiSettings,
        memories: List<UserMemory>,
        isVision: Boolean
    ): String {
        val platformsHint = settings.allPurchasePlatforms().joinToString("、")
        val methodsHint = settings.allPaymentMethods().joinToString("、")
        val memoryHint = formatMemoriesHint(memories)
        val modeNote = if (isVision) {
            "用户上传了账单列表截图、消费小票或银行 PDF 账单页，一张图中可能包含 0 条、1 条或多条独立交易。"
        } else {
            "用户上传了微信/支付宝/银行导出的账单文本或表格分片，每一行通常对应一笔独立交易。"
        }
        return """
            你是专业批量记账解析引擎。$modeNote
            请逐笔提取【全部】可见交易记录，严禁遗漏，也不要把不同交易合并成一笔。
            核心规则：
            1. status 仅允许 "VALID" 或 "SKIPPED"：
               - "VALID"：真实消费支出（EXPENSE）、真实收入（INCOME），以及退款记录。
               - 退款记录必须标为 status="VALID"、transaction_type="INCOME"、category_primary="退款"、category_secondary 从（购物退款/消费返现/保险理赔）中选其一，不要尝试冲销其他行。
               - "SKIPPED"：零钱提现/充值、余额宝/理财通转入转出、本人账户互转、信用卡还款、交易已关闭/未付款/取消订单、汇总合计行等非真实收支，并在 skip_reason 填简短中文原因（如"零钱提现"、"信用卡还款"、"交易关闭"）。
            2. transaction_type 填 "EXPENSE" 或 "INCOME"。
            3. amount_minor 必须是正整数（最小货币单位，如 ¥18.90 -> 1890）；若该行无有效正数金额则忽略不输出。
            4. 分类（一级 + 二级）必须严格从以下层级选择：${CategoryTaxonomy.promptDescription()}；无法细分二级时 category_secondary 填 ""。
            5. 支付信息三要素：
               - merchant：具体收款商户或对方名称（优先真实品牌名而非"财付通"）。
               - purchase_platform：下单平台（参考：[$platformsHint]，未知填 ""）。
               - payment_method：真实资金支付方式（参考：[$methodsHint]；微信/支付宝调用银行卡扣款时填该银行卡而非微信零钱，未知填 ""）。
            6. occurred_at_text：优先输出 "YYYY-MM-DD HH:mm"（24 小时制）；若原账单只有日期无时分，输出 "YYYY-MM-DD"；若只有月日缺年份，结合当前系统年份补全；实在无日期时间填 ""。
            7. order_no：如原记录含交易单号/订单号请保留（用于本地判重），否则填 ""；note 可留简短补充（如原备注或商品概要），无则填 ""。
            8. item_summary：如账单明确列出商品、非零附加费（打包费/配送费，正数）或非零优惠抵扣（红包/满减，负数如 -500），填数组 [{"name":"...","quantity":1,"unit_price_minor":1890}]（忽略 0 元免费项，尽量使求和等于实付 amount_minor），否则填 []。$memoryHint
            仅输出严格 JSON 对象，不要输出任何额外解释或 markdown 标记：
            {
              "records": [
                {
                  "status": "VALID",
                  "skip_reason": "",
                  "transaction_type": "EXPENSE",
                  "amount_minor": 1890,
                  "currency": "CNY",
                  "merchant": "瑞幸咖啡",
                  "category_primary": "餐饮",
                  "category_secondary": "饮品",
                  "item_summary": [],
                  "purchase_platform": "微信小程序",
                  "payment_method": "招商银行储蓄卡 *1234",
                  "order_no": "",
                  "occurred_at_text": "2026-12-10 12:30",
                  "note": ""
                }
              ]
            }
            若本批没有任何交易记录，返回 {"records": []}。
        """.trimIndent()
    }

    private fun formatMemoriesHint(memories: List<UserMemory>): String {
        if (memories.isEmpty()) return ""
        val lines = memories
            .sortedByDescending { it.hitCount }
            .take(20)
            .map { mem ->
                when (mem.type) {
                    MemoryType.MERCHANT_CATEGORY -> {
                        val cat = if (mem.valueSecondary.isNotBlank()) "${mem.valuePrimary}/${mem.valueSecondary}" else mem.valuePrimary
                        "${mem.matchKey}→$cat"
                    }
                    MemoryType.MERCHANT_ALIAS -> "${mem.matchKey}别名=${mem.valuePrimary}"
                    MemoryType.OWN_CARD_LAST4 -> "尾号${mem.matchKey}=${mem.valuePrimary}"
                }
            }
        return "\n9. 用户历史偏好参考（命中时优先采用）：${lines.joinToString("；")}。"
    }

    override suspend fun decideMatch(
        newEvidence: TransactionEvidence,
        candidates: List<CandidateExpenseContext>
    ): MatchDecision {
        val config = requireConfigured(settingsProvider().modelConfig)
        val systemPrompt = """
            你是跨应用交易关联专家。现在收到一条新的交易凭证（new_evidence）和若干本地筛选出的候选账单（candidates）。
            你需要判断 new_evidence 属于候选账单中的哪一笔，还是新交易，还是证据不足无法确定。

            严格遵守以下判断原则：
            1. 【严防同源连买误合】：如果候选账单的 existing_source_apps / existing_source_packages 已经包含新凭证的来源应用，且两者没有相同的 order_no，不能直接判 MATCH（应判 NEW，或极度疑似时判 UNCERTAIN）。
            2. 【跨应用互补】：例如商家 App（瑞幸）、支付渠道（微信/支付宝）、银行卡扣款（招商银行）先后发送同一笔消费，若商户一致/等价（如 瑞幸咖啡 与 财付通-瑞幸）或订单号一致，判 MATCH。
            3. 【金额相同但商户明显不同】（如瑞幸咖啡 vs 麦当劳）：必须判 NEW。
            4. 【仅金额和时间相近但缺乏关联证据】（如银行仅提示扣款 18.90 元，无商户、无渠道指向）：应判 UNCERTAIN，交由用户确认。
            5. 【MATCH 必须返回完整合并账单 merged_expense】：当 decision 为 "MATCH" 时，你必须综合候选账单与新凭证的互补信息，返回已经补充完善的 merged_expense（商户优先选更精准具体的品牌名，而非银行泛化的“财付通”；payment_method 若已有具体银行卡/信用卡则优先填卡而非“微信零钱”；分类遵循：${CategoryTaxonomy.promptDescription()}）。

            仅输出严格 JSON，不要额外文本：
            {
              "decision": "MATCH" | "NEW" | "UNCERTAIN",
              "target_expense_id": 1,
              "candidate_expense_ids": [1],
              "reason": "简短中文理由",
              "merged_expense": {
                "merchant": "瑞幸咖啡",
                "category_primary": "餐饮",
                "category_secondary": "饮品",
                "item_summary": [
                  {"name": "生椰拿铁", "quantity": 1, "unit_price_minor": 1890}
                ],
                "purchase_platform": "美团",
                "payment_method": "招商银行储蓄卡 *1234",
                "order_no": "",
                "occurred_at": 1700000000000
              }
            }
        """.trimIndent()

        val payload = JSONObject().apply {
            put("new_evidence", evidenceToJson(newEvidence))
            put("candidates", JSONArray().apply {
                candidates.forEach { ctx ->
                    put(JSONObject().apply {
                        put("id", ctx.expense.id)
                        put("amount_minor", ctx.expense.amountMinor)
                        put("currency", ctx.expense.currency)
                        put("merchant", ctx.expense.merchant)
                        put("category_primary", ctx.expense.categoryPrimary)
                        put("category_secondary", ctx.expense.categorySecondary)
                        put("item_summary", ExpenseItemCodec.toJsonArray(ctx.expense.items))
                        put("purchase_platform", ctx.expense.purchasePlatform)
                        put("payment_method", ctx.expense.paymentMethodDisplay())
                        put("order_no", ctx.expense.orderNo)
                        put("occurred_at", ctx.expense.occurredAt)
                        put("occurred_at_text", LedgerTimeFormatters.formatTimeWithSeconds(ctx.expense.occurredAt))
                        put("existing_source_apps", JSONArray(ctx.existingSourceApps))
                        put("existing_source_packages", JSONArray(ctx.existingSourcePackages))
                        put("existing_order_nos", JSONArray(ctx.existingOrderNos))
                    })
                }
            })
        }.toString()

        val content = invokeTextModel(config, systemPrompt, payload)
        return parseMatchDecision(content, candidates)
    }

    override suspend fun mergeIntoExpense(
        target: Expense,
        targetEvidences: List<TransactionEvidence>,
        incomingEvidences: List<TransactionEvidence>
    ): MergedExpensePayload {
        val config = requireConfigured(settingsProvider().modelConfig)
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

        val content = invokeTextModel(config, systemPrompt, payload)
        val obj = parseJsonObject(content)
        return parseMergedPayload(obj, fallback = target)
    }

    override suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>> = runCatching {
        if (!config.canFetchModels) {
            throw RecognitionException("请先填写 Base URL 和 API Key")
        }
        val url = AiEndpointResolver.resolveModelsUrl(config.protocol, config.baseUrl)
        val rawBody = executeGet(url, config)
        val models = AiEndpointResolver.parseModelList(config.protocol, rawBody)
        if (models.isEmpty()) {
            throw RecognitionException("接口返回成功，但未解析出可用模型")
        }
        models
    }

    override suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String> = runCatching {
        val valid = requireConfigured(config)
        val reply = invokeVisionModel(
            config = valid,
            systemPrompt = "你是图像颜色识别助手，请直接识别图片颜色，不要多余解释。",
            userPrompt = "这张纯色图片是什么颜色？只回复一个颜色词（如：红、蓝、绿）。",
            images = listOf(ImagePayload(base64 = RED_16X16_PNG_BASE64, mimeType = "image/png"))
        )
        if (!isRedColorReply(reply)) {
            throw RecognitionException("未通过多模态校验（模型回复：${reply.take(24).trim()}），请选择支持图像识别的多模态模型")
        }
        "多模态连接通过（${valid.modelId}）"
    }

    /**
     * DeepSeek 原生并行 Tool Calling 通道（自动复用自适应 max_tokens 与连接池驱逐重试）
     */
    override suspend fun chatWithTools(
        messages: JSONArray,
        tools: JSONArray
    ): AgentChatResponse {
        val rawConfig = requireConfigured(settingsProvider().modelConfig)
        val config = rawConfig.copy(protocol = AiProtocol.OPENAI_COMPATIBLE)
        val rawBody = invokeRawWithAdaptiveMaxTokens(config) { maxTokens ->
            JSONObject().apply {
                val modelName = config.modelId.trim()
                put("model", modelName)
                applyOpenAiSamplingAndLimit(this, modelName, maxTokens)
                put("messages", messages)
                put("tools", tools)
                put("tool_choice", "auto")
                put("parallel_tool_calls", true)
            }
        }
        return parseOpenAiToolResponse(rawBody)
    }

    private fun parseOpenAiToolResponse(rawBody: String): AgentChatResponse {
        val root = JSONObject(rawBody)
        val choices = root.optJSONArray("choices")
            ?: throw RecognitionException("DeepSeek 返回缺少 choices")
        if (choices.length() == 0) {
            throw RecognitionException("DeepSeek 返回空 choices")
        }
        val message = choices.getJSONObject(0).optJSONObject("message")
            ?: throw RecognitionException("DeepSeek 返回缺少 message")
        val content = message.optString("content", "").let { if (it == "null") "" else it }
        val toolCallsArr = message.optJSONArray("tool_calls")
        val calls = buildList {
            if (toolCallsArr != null) {
                for (i in 0 until toolCallsArr.length()) {
                    val tc = toolCallsArr.optJSONObject(i) ?: continue
                    val fn = tc.optJSONObject("function") ?: continue
                    val id = tc.optString("id", "call_$i")
                    val name = fn.optString("name", "").trim()
                    val args = fn.optString("arguments", "{}")
                    if (name.isNotBlank()) {
                        add(ToolCallRequest(id = id, name = name, argumentsJson = args))
                    }
                }
            }
        }
        return AgentChatResponse(content = content, toolCalls = calls)
    }

    private fun requireConfigured(config: AiEndpointConfig): AiEndpointConfig {
        if (config.baseUrl.isBlank()) throw RecognitionException("未配置 Base URL")
        if (config.apiKey.isBlank()) throw RecognitionException("未配置 API Key")
        if (config.modelId.isBlank()) throw RecognitionException("未配置模型名称")
        return config
    }

    private suspend fun invokeTextModel(
        config: AiEndpointConfig,
        systemPrompt: String,
        userText: String
    ): String = invokeWithAdaptiveMaxTokens(config) { maxTokens ->
        when (config.protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> JSONObject().apply {
                val modelName = config.modelId.trim()
                put("model", modelName)
                applyOpenAiSamplingAndLimit(this, modelName, maxTokens)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userText))
                })
            }

            AiProtocol.GEMINI -> JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                put("contents", JSONArray().put(
                    JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText)))
                ))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    if (maxTokens > 0) put("maxOutputTokens", maxTokens)
                })
            }

            AiProtocol.ANTHROPIC -> JSONObject().apply {
                put("model", config.modelId.trim())
                put("max_tokens", maxTokens)
                put("temperature", 0.1)
                put("system", systemPrompt)
                put("messages", JSONArray().put(
                    JSONObject().put("role", "user").put("content", userText)
                ))
            }
        }
    }

    private suspend fun invokeVisionModel(
        config: AiEndpointConfig,
        systemPrompt: String,
        userPrompt: String,
        images: List<ImagePayload>
    ): String = invokeWithAdaptiveMaxTokens(config) { maxTokens ->
        when (config.protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> JSONObject().apply {
                val modelName = config.modelId.trim()
                put("model", modelName)
                applyOpenAiSamplingAndLimit(this, modelName, maxTokens)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", JSONArray().apply {
                        put(JSONObject().put("type", "text").put("text", userPrompt))
                        images.forEach { image ->
                            put(
                                JSONObject().put("type", "image_url").put(
                                    "image_url",
                                    JSONObject().put("url", "data:${image.mimeType};base64,${image.base64}")
                                )
                            )
                        }
                    }))
                })
            }

            AiProtocol.GEMINI -> JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                put("contents", JSONArray().put(
                    JSONObject().put("role", "user").put("parts", JSONArray().apply {
                        put(JSONObject().put("text", userPrompt))
                        images.forEach { image ->
                            put(
                                JSONObject().put(
                                    "inline_data",
                                    JSONObject()
                                        .put("mime_type", image.mimeType)
                                        .put("data", image.base64)
                                )
                            )
                        }
                    })
                ))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.1)
                    if (maxTokens > 0) put("maxOutputTokens", maxTokens)
                })
            }

            AiProtocol.ANTHROPIC -> JSONObject().apply {
                put("model", config.modelId.trim())
                put("max_tokens", maxTokens)
                put("temperature", 0.1)
                put("system", systemPrompt)
                put("messages", JSONArray().put(
                    JSONObject().put("role", "user").put("content", JSONArray().apply {
                        images.forEach { image ->
                            put(
                                JSONObject()
                                    .put("type", "image")
                                    .put(
                                        "source",
                                        JSONObject()
                                            .put("type", "base64")
                                            .put("media_type", image.mimeType)
                                            .put("data", image.base64)
                                    )
                            )
                        }
                        put(JSONObject().put("type", "text").put("text", userPrompt))
                    })
                ))
            }
        }
    }

    /**
     * 自适应 max_tokens 调用封装：
     * 优先使用高上限（65536 / Claude 64000）防止推理模型思考耗尽长度；
     * 若接口返回 400/422 提示 token 上限超界，则从错误信息解析上限或阶梯降级重试，成功后按模型签名缓存。
     */
    private suspend fun invokeWithAdaptiveMaxTokens(
        config: AiEndpointConfig,
        buildBody: (maxTokens: Int) -> JSONObject
    ): String {
        val rawResponse = invokeRawWithAdaptiveMaxTokens(config, buildBody)
        return extractAssistantText(config.protocol, rawResponse)
    }

    private suspend fun invokeRawWithAdaptiveMaxTokens(
        config: AiEndpointConfig,
        buildBody: (maxTokens: Int) -> JSONObject
    ): String {
        val url = AiEndpointResolver.resolveChatUrl(config.protocol, config.baseUrl, config.modelId)
        val cacheKey = config.signature()
        var currentMaxTokens = resolvedMaxTokensByEndpoint[cacheKey] ?: initialMaxTokensFor(config.protocol)
        val triedLimits = HashSet<Int>()

        while (true) {
            triedLimits.add(currentMaxTokens)
            val bodyJson = buildBody(currentMaxTokens).toString()
            try {
                val rawResponse = executePost(url, config, bodyJson)
                resolvedMaxTokensByEndpoint[cacheKey] = currentMaxTokens
                return rawResponse
            } catch (e: HttpStatusException) {
                val nextLimit = resolveNextMaxTokens(
                    protocol = config.protocol,
                    statusCode = e.statusCode,
                    rawBody = e.rawBody,
                    currentMaxTokens = currentMaxTokens
                )
                if (nextLimit != null && nextLimit !in triedLimits) {
                    currentMaxTokens = nextLimit
                } else {
                    throw RecognitionException(e.formatMessage(), e)
                }
            }
        }
    }

    private suspend fun executePost(url: String, config: AiEndpointConfig, jsonBody: String): String {
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(jsonBody.toRequestBody(jsonMediaType))
        applyAuthHeaders(builder, config)
        return executeCall(builder.build())
    }

    private suspend fun executeGet(url: String, config: AiEndpointConfig): String {
        val builder = Request.Builder()
            .url(url)
            .get()
        applyAuthHeaders(builder, config)
        return try {
            executeCall(builder.build())
        } catch (e: HttpStatusException) {
            throw RecognitionException(e.formatMessage(), e)
        }
    }

    private fun applyOpenAiSamplingAndLimit(obj: JSONObject, modelName: String, maxTokens: Int) {
        val normalized = modelName.substringAfterLast('/').lowercase(Locale.ROOT)
        val isOpenAiReasoning = normalized.startsWith("o1") ||
            normalized.startsWith("o3") ||
            normalized.startsWith("o4") ||
            normalized.startsWith("gpt-5")
        if (isOpenAiReasoning) {
            // OpenAI 推理系列模型不接受 max_tokens 与自定义 temperature
            if (maxTokens > 0) obj.put("max_completion_tokens", maxTokens)
        } else {
            obj.put("temperature", 0.1)
            if (maxTokens > 0) obj.put("max_tokens", maxTokens)
        }
    }

    private fun applyAuthHeaders(builder: Request.Builder, config: AiEndpointConfig) {
        val key = config.apiKey.trim()
        when (config.protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> builder.header("Authorization", "Bearer $key")
            AiProtocol.GEMINI -> builder.header("x-goog-api-key", key)
            AiProtocol.ANTHROPIC -> {
                builder.header("x-api-key", key)
                builder.header("anthropic-version", "2023-06-01")
            }
        }
    }

    private suspend fun executeCall(request: Request): String {
        val totalAttempts = retryDelaysMs.size + 1
        for (attempt in 0 until totalAttempts) {
            try {
                return executeSingleCall(request)
            } catch (e: ResponseReadException) {
                if (attempt < retryDelaysMs.size) {
                    client.connectionPool.evictAll()
                    val waitMs = retryDelaysMs[attempt]
                    if (waitMs > 0L) delay(waitMs)
                } else {
                    val cause = e.cause ?: e
                    throw RecognitionException("读取响应失败：${cause.message}", cause)
                }
            } catch (e: IOException) {
                if (attempt < retryDelaysMs.size) {
                    client.connectionPool.evictAll()
                    val waitMs = retryDelaysMs[attempt]
                    if (waitMs > 0L) delay(waitMs)
                } else {
                    throw RecognitionException("网络异常：${e.message ?: "请检查网络或 Base URL"}", e)
                }
            }
        }
        throw RecognitionException("网络异常：请检查网络或 Base URL")
    }

    private suspend fun executeSingleCall(request: Request): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }

        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isCancelled) return
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val rawBody = try {
                        resp.body?.string().orEmpty()
                    } catch (e: IOException) {
                        if (cont.isCancelled) return
                        cont.resumeWithException(ResponseReadException(e))
                        return
                    }
                    if (!resp.isSuccessful) {
                        cont.resumeWithException(HttpStatusException(resp.code, rawBody))
                        return
                    }
                    cont.resume(rawBody)
                }
            }
        })
    }

    private fun extractAssistantText(protocol: AiProtocol, rawBody: String): String {
        val root = JSONObject(rawBody)
        return when (protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> {
                val choices = root.optJSONArray("choices")
                    ?: throw RecognitionException("响应缺少 choices")
                if (choices.length() == 0) throw RecognitionException("响应 choices 为空")
                val firstChoice = choices.getJSONObject(0)
                val finishReason = firstChoice.optString("finish_reason", "")
                val msg = firstChoice.optJSONObject("message")
                    ?: throw RecognitionException("响应缺少 message")
                val contentVal = msg.opt("content")
                val extracted = when (contentVal) {
                    is String -> contentVal
                    is JSONArray -> buildString {
                        for (i in 0 until contentVal.length()) {
                            val part = contentVal.optJSONObject(i)
                            if (part != null) append(part.optString("text", ""))
                        }
                    }
                    else -> ""
                }.trim()
                if (extracted.isNotBlank()) {
                    extracted
                } else {
                    val hasReasoning = msg.optString("reasoning_content", "").isNotBlank()
                    val detail = when {
                        hasReasoning && finishReason == "length" -> "模型思考耗尽输出长度，未输出正文"
                        finishReason.isNotBlank() -> "模型返回空内容 (finish_reason=$finishReason)"
                        else -> "模型返回空内容"
                    }
                    throw RecognitionException(detail)
                }
            }

            AiProtocol.GEMINI -> {
                val candidates = root.optJSONArray("candidates")
                    ?: throw RecognitionException("Gemini 响应缺少 candidates")
                if (candidates.length() == 0) throw RecognitionException("Gemini 响应 candidates 为空")
                val firstCandidate = candidates.getJSONObject(0)
                val finishReason = firstCandidate.optString("finishReason", "")
                val parts = firstCandidate
                    .optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?: throw RecognitionException(
                        if (finishReason == "MAX_TOKENS") "Gemini 思考或输出耗尽长度，未输出正文"
                        else "Gemini 响应缺少 parts"
                    )
                extractGeminiAnswerParts(parts).ifBlank {
                    throw RecognitionException(
                        if (finishReason == "MAX_TOKENS") "Gemini 思考或输出耗尽长度，未输出正文"
                        else "Gemini 返回空内容"
                    )
                }
            }

            AiProtocol.ANTHROPIC -> {
                val blocks = root.optJSONArray("content")
                    ?: throw RecognitionException("Claude 响应缺少 content")
                buildString {
                    for (i in 0 until blocks.length()) {
                        val b = blocks.optJSONObject(i)
                        if (b?.optString("type") == "text") {
                            append(b.optString("text", ""))
                        }
                    }
                }.ifBlank { throw RecognitionException("Claude 返回空内容") }
            }
        }
    }

    private fun parseExtractedJson(content: String, defaultTime: Long, tag: String): ExtractedTransaction {
        val obj = parseJsonObject(content)
        val isRecordable = obj.optBoolean("is_expense", obj.optBoolean("is_recordable", false))
        if (!isRecordable) {
            return ExtractedTransaction(
                isExpense = false,
                ignoreReason = obj.optString("ignore_reason", "非有效收支"),
                recognizerTag = tag
            )
        }
        val amountMinor = obj.optLong("amount_minor", 0L)
        if (amountMinor <= 0L) {
            throw RecognitionException("AI 未返回有效金额 amount_minor")
        }
        val txType = TransactionType.fromName(obj.optString("transaction_type", "EXPENSE"))
        val (primary, secondary) = CategoryTaxonomy.normalize(
            obj.optString("category_primary", ""),
            obj.optString("category_secondary", ""),
            type = txType
        )
        val parsedOccurredAt = parseOccurredAtText(obj.optString("occurred_at_text", "")) ?: defaultTime
        val parsedPaymentMethod = obj.optString("payment_method", "").trim()
            .ifBlank { obj.optString("funding_account", "").trim() }
            .ifBlank { obj.optString("payment_channel", "").trim() }
        return ExtractedTransaction(
            isExpense = true,
            transactionType = txType,
            amountMinor = amountMinor,
            currency = obj.optString("currency", "CNY").ifBlank { "CNY" }.uppercase(),
            merchant = obj.optString("merchant", "").trim(),
            categoryPrimary = primary,
            categorySecondary = secondary,
            items = ExpenseItemCodec.fromAnyJsonValue(obj.opt("item_summary")),
            purchasePlatform = obj.optString("purchase_platform", "").trim(),
            paymentChannel = obj.optString("payment_channel", "").trim(),
            fundingAccount = parsedPaymentMethod,
            orderNo = obj.optString("order_no", "").trim(),
            occurredAt = parsedOccurredAt,
            recognizerTag = tag
        )
    }

    private fun parseMatchDecision(
        content: String,
        candidates: List<CandidateExpenseContext>
    ): MatchDecision {
        val obj = parseJsonObject(content)
        val decision = obj.optString("decision", "").trim().uppercase()
        val reason = obj.optString("reason", "").trim()
        val candidateMap = candidates.associateBy { it.expense.id }

        return when (decision) {
            "MATCH" -> {
                val targetId = obj.optLong("target_expense_id", -1L)
                val targetCtx = candidateMap[targetId]
                    ?: throw RecognitionException("AI 返回 MATCH 但 target_expense_id=$targetId 无效")
                val mergedObj = obj.optJSONObject("merged_expense")
                    ?: throw RecognitionException("AI 返回 MATCH 但缺少 merged_expense")
                MatchDecision.Match(
                    targetExpenseId = targetId,
                    mergedExpense = parseMergedPayload(mergedObj, fallback = targetCtx.expense),
                    reason = reason.ifBlank { "同一笔交易" }
                )
            }
            "NEW" -> MatchDecision.New(reason.ifBlank { "独立新交易" })
            "UNCERTAIN" -> {
                val idsArray = obj.optJSONArray("candidate_expense_ids")
                val ids = buildList {
                    if (idsArray != null) {
                        for (i in 0 until idsArray.length()) {
                            val id = idsArray.optLong(i, -1L)
                            if (candidateMap.containsKey(id)) add(id)
                        }
                    }
                    if (isEmpty()) addAll(candidates.map { it.expense.id })
                }
                MatchDecision.Uncertain(
                    candidateExpenseIds = ids,
                    reason = reason.ifBlank { "证据不足，请手动确认" }
                )
            }
            else -> throw RecognitionException("无法识别的 decision: $decision")
        }
    }

    private fun parseMergedPayload(obj: JSONObject, fallback: Expense): MergedExpensePayload {
        val (primary, secondary) = CategoryTaxonomy.normalize(
            obj.optString("category_primary", fallback.categoryPrimary),
            obj.optString("category_secondary", fallback.categorySecondary),
            type = fallback.transactionType
        )
        val occurredAt = obj.optLong("occurred_at", fallback.occurredAt).let {
            if (it > 1_000_000_000_000L) it else fallback.occurredAt
        }
        val mergedPaymentMethod = obj.optString("payment_method", "").trim()
            .ifBlank { obj.optString("funding_account", "").trim() }
            .ifBlank { fallback.paymentMethodDisplay() }
        return MergedExpensePayload(
            merchant = obj.optString("merchant", "").trim().ifBlank { fallback.merchant },
            categoryPrimary = primary,
            categorySecondary = secondary,
            items = ExpenseItemCodec.fromAnyJsonValue(obj.opt("item_summary")).ifEmpty { fallback.items },
            purchasePlatform = obj.optString("purchase_platform", "").trim().ifBlank { fallback.purchasePlatform },
            paymentChannel = obj.optString("payment_channel", "").trim().ifBlank { fallback.paymentChannel },
            fundingAccount = mergedPaymentMethod,
            orderNo = obj.optString("order_no", "").trim().ifBlank { fallback.orderNo },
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

    private fun parseJsonObject(raw: String): JSONObject {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) {
            throw RecognitionException("模型未返回有效 JSON")
        }
        return JSONObject(stripped.substring(start, end + 1))
    }

    companion object {
        // 合法 16x16 纯红色 (#FF0000) PNG（79 字节），专用于真实校验多模态图像识别能力
        private const val RED_16X16_PNG_BASE64 =
            "iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAIAAACQkWg2AAAAFklEQVR42mP4z8BAEmIY1TCqYfhqAACQ+f8B8u7oVwAAAABJRU5ErkJggg=="

        private const val OMIT_MAX_TOKENS = -1
        private val FALLBACK_MAX_TOKENS = listOf(32768, 16384, 8192, 4096)
        private val DEFAULT_RETRY_DELAYS_MS = listOf(1500L, 3000L)
        private val TOKEN_LIMIT_ERROR_KEYWORDS = listOf(
            "max_tokens",
            "max_completion_tokens",
            "maxoutputtokens",
            "max_output_tokens",
            "output token",
            "output_tokens",
            "completion token",
            "completion_tokens"
        )
        private val TOKEN_LIMIT_PATTERNS = listOf(
            Regex("""(?:\[\s*1\s*,\s*|between\s+1\s+and\s+|from\s+1\s+to\s+)(\d{4,6})""", RegexOption.IGNORE_CASE),
            Regex(
                """(?:<=|less\s+than\s+or\s+equal\s+to|at\s+most|not\s+exceed|exceeds?(?:\s+the)?(?:\s+maximum)?(?:\s+limit)?(?:\s+of)?|maximum(?:\s+allowed)?(?:\s+value)?(?:\s+is|\s+of|:)?|max(?:\s+allowed)?(?:\s+is|:)?|limit(?:\s+of|\s+is|:)?|>)\s*(\d{4,6})""",
                RegexOption.IGNORE_CASE
            )
        )

        internal fun initialMaxTokensFor(protocol: AiProtocol): Int = when (protocol) {
            AiProtocol.OPENAI_COMPATIBLE, AiProtocol.GEMINI -> 65536
            AiProtocol.ANTHROPIC -> 64000
        }

        internal fun resolveNextMaxTokens(
            protocol: AiProtocol,
            statusCode: Int,
            rawBody: String,
            currentMaxTokens: Int
        ): Int? {
            if ((statusCode != 400 && statusCode != 422) || currentMaxTokens <= 0) return null
            val lower = rawBody.lowercase(Locale.ROOT)
            if (TOKEN_LIMIT_ERROR_KEYWORDS.none { lower.contains(it) }) return null

            for (pattern in TOKEN_LIMIT_PATTERNS) {
                for (match in pattern.findAll(rawBody)) {
                    val parsed = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
                    if (parsed in 1024 until currentMaxTokens) {
                        return parsed
                    }
                }
            }

            FALLBACK_MAX_TOKENS.firstOrNull { it < currentMaxTokens }?.let { return it }

            return when (protocol) {
                AiProtocol.OPENAI_COMPATIBLE, AiProtocol.GEMINI -> OMIT_MAX_TOKENS
                AiProtocol.ANTHROPIC -> null
            }
        }

        internal fun isRedColorReply(reply: String): Boolean {
            val normalized = reply.trim().lowercase()
            return listOf("红", "red", "crimson", "scarlet", "赤").any { normalized.contains(it) }
        }

        internal fun parseBatchExtractionJson(
            content: String,
            defaultTime: Long,
            tag: String
        ): BatchExtractionResult {
            val stripped = content.trim()
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val recordsArray: JSONArray = when {
                stripped.startsWith("[") -> {
                    val end = stripped.lastIndexOf(']')
                    if (end <= 0) throw RecognitionException("模型未返回有效批量 JSON 数组")
                    JSONArray(stripped.substring(0, end + 1))
                }
                else -> {
                    val start = stripped.indexOf('{')
                    val end = stripped.lastIndexOf('}')
                    if (start < 0 || end <= start) {
                        val arrStart = stripped.indexOf('[')
                        val arrEnd = stripped.lastIndexOf(']')
                        if (arrStart >= 0 && arrEnd > arrStart) {
                            JSONArray(stripped.substring(arrStart, arrEnd + 1))
                        } else {
                            throw RecognitionException("模型未返回有效批量 JSON")
                        }
                    } else {
                        val obj = JSONObject(stripped.substring(start, end + 1))
                        obj.optJSONArray("records")
                            ?: obj.optJSONArray("items")
                            ?: obj.optJSONArray("transactions")
                            ?: JSONArray()
                    }
                }
            }

            val parsed = ArrayList<RawBatchRecord>(recordsArray.length())
            for (i in 0 until recordsArray.length()) {
                val obj = recordsArray.optJSONObject(i) ?: continue
                val amountMinor = kotlin.math.abs(obj.optLong("amount_minor", 0L))
                if (amountMinor <= 0L) continue

                val statusRaw = obj.optString("status", "VALID").trim().uppercase(Locale.ROOT)
                val skipReason = obj.optString("skip_reason", obj.optString("ignore_reason", "")).trim()
                val isSkipped = statusRaw == "SKIPPED" ||
                    statusRaw == "IGNORED" ||
                    obj.optBoolean("skip", false) ||
                    (obj.has("is_expense") && !obj.optBoolean("is_expense", true))
                val status = if (isSkipped) BatchCandidateStatus.SKIPPED else BatchCandidateStatus.VALID

                val txType = TransactionType.fromName(obj.optString("transaction_type", "EXPENSE"))
                val (primary, secondary) = CategoryTaxonomy.normalize(
                    obj.optString("category_primary", ""),
                    obj.optString("category_secondary", ""),
                    type = txType
                )
                val parsedOccurredAt = parseOccurredAtText(obj.optString("occurred_at_text", "")) ?: defaultTime
                val paymentMethod = obj.optString("payment_method", "").trim()
                    .ifBlank { obj.optString("funding_account", "").trim() }
                    .ifBlank { obj.optString("payment_channel", "").trim() }

                parsed.add(
                    RawBatchRecord(
                        status = status,
                        skipReason = if (isSkipped) skipReason.ifBlank { "非真实收支" } else "",
                        transactionType = txType,
                        amountMinor = amountMinor,
                        currency = obj.optString("currency", "CNY").ifBlank { "CNY" }.uppercase(Locale.ROOT),
                        merchant = obj.optString("merchant", "").trim(),
                        categoryPrimary = primary,
                        categorySecondary = secondary,
                        items = ExpenseItemCodec.fromAnyJsonValue(obj.opt("item_summary")),
                        purchasePlatform = obj.optString("purchase_platform", "").trim(),
                        paymentMethod = paymentMethod,
                        orderNo = obj.optString("order_no", "").trim(),
                        occurredAt = parsedOccurredAt,
                        note = obj.optString("note", "").trim()
                    )
                )
            }
            return BatchExtractionResult(records = parsed, recognizerTag = tag)
        }

        internal fun parseOccurredAtText(raw: String): Long? {
            val cleaned = raw.trim()
                .replace('/', '-')
                .replace('T', ' ')
                .replace("年", "-")
                .replace("月", "-")
                .replace("日", " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.isBlank()) return null
            val dateTimePatterns = listOf(
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
                DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"),
                DateTimeFormatter.ofPattern("yyyy-M-d H:mm")
            )
            for (fmt in dateTimePatterns) {
                try {
                    val ldt = LocalDateTime.parse(cleaned, fmt)
                    return ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    // try next pattern
                }
            }
            val dateOnlyPatterns = listOf(
                DateTimeFormatter.ofPattern("yyyy-MM-dd"),
                DateTimeFormatter.ofPattern("yyyy-M-d")
            )
            for (fmt in dateOnlyPatterns) {
                try {
                    val ld = LocalDate.parse(cleaned, fmt)
                    return ld.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    // try next pattern
                }
            }
            return null
        }

        /**
         * 过滤 Gemini 2.5 思考模型的 thought=true 片段，只提取最终正文输出，避免思考过程里带大括号破坏 JSON 解析。
         */
        internal fun extractGeminiAnswerParts(parts: JSONArray): String {
            val nonThought = buildString {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (!part.optBoolean("thought", false)) {
                        append(part.optString("text", ""))
                    }
                }
            }.trim()
            if (nonThought.isNotBlank()) return nonThought
            return buildString {
                for (i in 0 until parts.length()) {
                    append(parts.optJSONObject(i)?.optString("text", "").orEmpty())
                }
            }.trim()
        }
    }
}
