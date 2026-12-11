package com.solstice.ledger.domain.model

import androidx.compose.runtime.Immutable

/**
 * 收支类型（支出 / 收入）
 */
enum class TransactionType(val label: String) {
    EXPENSE("支出"),
    INCOME("收入");

    companion object {
        fun fromName(raw: String?): TransactionType = when (raw?.trim()?.uppercase()) {
            "INCOME", "收入" -> INCOME
            else -> EXPENSE
        }
    }
}

/**
 * 凭证采集来源类型
 */
enum class EvidenceSourceType(val label: String) {
    NOTIFICATION("系统通知"),
    SMS("银行短信"),
    SCREENSHOT("主动截图"),
    MANUAL("手动输入"),
    BATCH_IMPORT("批量导入")
}

/**
 * 凭证的关联状态
 */
enum class EvidenceMatchStatus(val label: String) {
    CREATED_NEW("新建账单"),
    MATCHED("已关联"),
    PENDING_REVIEW("待确认"),
    IGNORED("已忽略")
}

/**
 * 账单可被用户手动修改并锁定的字段
 * 一旦用户手动编辑某字段，后续 AI MATCH 或拆分重算都不会覆盖该字段。
 */
enum class ExpenseField(val key: String, val label: String) {
    AMOUNT("amount", "金额"),
    MERCHANT("merchant", "商户"),
    CATEGORY("category", "分类"),
    ITEM_SUMMARY("item_summary", "商品明细"),
    PURCHASE_PLATFORM("purchase_platform", "购买平台"),
    PAYMENT_CHANNEL("payment_channel", "支付渠道"),
    FUNDING_ACCOUNT("funding_account", "支付方式"),
    ORDER_NO("order_no", "交易订单号"),
    OCCURRED_AT("occurred_at", "交易时间"),
    NOTE("note", "备注");

    companion object {
        fun fromKey(key: String): ExpenseField? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 正式账单（Expense）：最终用于展示和统计的支出记录（第一版仅支持支出）。
 */
@Immutable
data class Expense(
    val id: Long = 0L,
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val amountMinor: Long,
    val currency: String = "CNY",
    val merchant: String,
    val categoryPrimary: String,
    val categorySecondary: String,
    val items: List<ExpenseItem> = emptyList(),
    /** 购买平台（下单处：如美团、淘宝、京东、线下门店） */
    val purchasePlatform: String = "",
    /** 兼容旧版通道字段；新版统一以 fundingAccount 表示真实支付方式 */
    val paymentChannel: String = "",
    /** 支付方式（真实资金出口：如微信零钱、招行储蓄卡、工行信用卡、支付宝余额） */
    val fundingAccount: String = "",
    val orderNo: String = "",
    val note: String = "",
    val occurredAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
    /** 自动合并窗口截止时间 = createdAt + 2分钟（固定不顺延） */
    val matchWindowExpiresAt: Long,
    /** 2分钟汇总提醒是否已发送或已取消 */
    val reminderHandled: Boolean = false,
    /** 用户手动编辑后是否已触发过免打扰 */
    val editedByUser: Boolean = false,
    /** 用户手动修改并锁定的字段集合 */
    val userLockedFields: Set<ExpenseField> = emptySet(),
    /** 是否已全额退款冲销（冲销后不再计入支出统计，点击通知仍可查看留痕） */
    val isRefunded: Boolean = false,
    /** 累计已退款金额（最小货币单位整数） */
    val refundedAmountMinor: Long = 0L,
    /** 冗余展示：已关联凭证数（查询联表/聚合填充） */
    val evidenceCount: Int = 1
) {
    fun categoryDisplay(): String =
        if (categorySecondary.isNotBlank()) "$categoryPrimary / $categorySecondary" else categoryPrimary

    /** 统一读取支付方式（优先真实资金账户/支付方式，回退旧版支付渠道） */
    fun paymentMethodDisplay(): String = fundingAccount.ifBlank { paymentChannel }
}

/**
 * 交易凭证（TransactionEvidence）：每次识别产生的一条纯结构化凭证。
 * 隐私原则：绝不持久化原始通知正文和原始截图文件，只保存结构化字段与事件指纹。
 */
@Immutable
data class TransactionEvidence(
    val id: Long = 0L,
    val expenseId: Long? = null,
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val sourceType: EvidenceSourceType,
    val sourceAppPackage: String,
    val sourceAppName: String,
    val eventFingerprint: String,
    val amountMinor: Long,
    val currency: String = "CNY",
    val merchant: String = "",
    val categoryPrimary: String = "",
    val categorySecondary: String = "",
    val items: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    val paymentChannel: String = "",
    val fundingAccount: String = "",
    val orderNo: String = "",
    val occurredAt: Long,
    val receivedAt: Long,
    val matchStatus: EvidenceMatchStatus,
    val candidateExpenseIds: List<Long> = emptyList(),
    val aiReason: String = "",
    val recognizerTag: String = "AI"
)

/**
 * AI 调用失败时的临时队列记录：
 * 仅在调用大模型失败（断网/超时/报错）时暂存通知识别信息，
 * 用户点击重新上传并处理成功后立即物理删除，确保最终数据库纯结构化零原文。
 */
@Immutable
data class FailedNotificationItem(
    val id: Long = 0L,
    val packageName: String,
    val appName: String,
    val notificationKey: String,
    val postTime: Long,
    val title: String,
    val body: String,
    val eventFingerprint: String,
    val errorMessage: String,
    val failedAt: Long,
    val retryCount: Int = 0
)

/**
 * 本地静默自学习记忆类型（纯结构化偏好，绝不保存通知/短信原文）
 */
enum class MemoryType(val label: String) {
    MERCHANT_CATEGORY("商户分类偏好"),
    MERCHANT_ALIAS("商户别名映射"),
    OWN_CARD_LAST4("名下银行卡尾号");

    companion object {
        fun fromName(raw: String?): MemoryType =
            entries.firstOrNull { it.name == raw } ?: MERCHANT_CATEGORY
    }
}

@Immutable
data class UserMemory(
    val id: Long = 0L,
    val type: MemoryType,
    /** 规范化检索键：如商户名、泛化别名、或 4 位银行卡尾号 */
    val matchKey: String,
    /** 主值：分类一级名 / 规范商户名 / 完整支付方式名 */
    val valuePrimary: String,
    /** 副值：分类二级名（其他类型留空） */
    val valueSecondary: String = "",
    val hitCount: Int = 1,
    val updatedAt: Long = 0L
)

/**
 * 仅在内存中流转的原始通知/短信输入，正常路径下处理完立即丢弃不落盘。
 */
data class RawNotificationInput(
    val packageName: String,
    val appName: String,
    val notificationKey: String,
    val postTime: Long,
    val title: String,
    val body: String,
    val isGroupSummary: Boolean = false,
    val isOngoing: Boolean = false,
    val sourceType: EvidenceSourceType = EvidenceSourceType.NOTIFICATION
)

/**
 * LLM / VLM 提取出的结构化消费信息
 */
data class ExtractedTransaction(
    val isExpense: Boolean,
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val ignoreReason: String = "",
    val amountMinor: Long = 0L,
    val currency: String = "CNY",
    val merchant: String = "",
    val categoryPrimary: String = "其他",
    val categorySecondary: String = "",
    val items: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    val paymentChannel: String = "",
    val fundingAccount: String = "",
    val orderNo: String = "",
    val occurredAt: Long? = null,
    val recognizerTag: String = "AI"
)

/**
 * AI 返回的合并补全后的账单字段快照
 */
data class MergedExpensePayload(
    val merchant: String,
    val categoryPrimary: String,
    val categorySecondary: String,
    val items: List<ExpenseItem>,
    val purchasePlatform: String = "",
    val paymentChannel: String,
    val fundingAccount: String,
    val orderNo: String,
    val occurredAt: Long
)

/**
 * AI 语义交易关联结果
 */
sealed class MatchDecision {
    data class Match(
        val targetExpenseId: Long,
        val mergedExpense: MergedExpensePayload,
        val reason: String
    ) : MatchDecision()

    data class New(
        val reason: String
    ) : MatchDecision()

    data class Uncertain(
        val candidateExpenseIds: List<Long>,
        val reason: String
    ) : MatchDecision()
}

/**
 * 供 AI 关联判断使用的候选账单上下文（含已关联来源 App 列表，防同源连买误合并）
 */
data class CandidateExpenseContext(
    val expense: Expense,
    val existingSourceApps: List<String>,
    val existingSourcePackages: List<String>,
    val existingOrderNos: List<String>
)

/**
 * 支持的远端 AI 协议类型（统一多模态模型）
 */
enum class AiProtocol(
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    OPENAI_COMPATIBLE(
        label = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com",
        defaultModel = "deepseek-chat"
    ),
    GEMINI(
        label = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-flash"
    ),
    ANTHROPIC(
        label = "Anthropic Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-3-5-sonnet-latest"
    );

    companion object {
        fun fromName(name: String?): AiProtocol =
            entries.firstOrNull { it.name == name } ?: OPENAI_COMPATIBLE
    }
}

/**
 * 单一多模态模型接入配置（同时负责通知识别、语义关联与截图识别）
 */
@Immutable
data class AiEndpointConfig(
    val protocol: AiProtocol = AiProtocol.OPENAI_COMPATIBLE,
    val baseUrl: String = AiProtocol.OPENAI_COMPATIBLE.defaultBaseUrl,
    val apiKey: String = "",
    val modelId: String = AiProtocol.OPENAI_COMPATIBLE.defaultModel,
    val cachedModels: List<String> = emptyList()
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && modelId.isNotBlank()

    val canFetchModels: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    fun signature(): String = "${protocol.name}|${baseUrl.trim()}|${apiKey.trim()}|${modelId.trim()}"
}

/**
 * 应用内置正统 MD3 配色方案（默认「清透金融蓝」，支持在设置页自由切换或跟随 Android 12+ 动态色）
 */
enum class AppThemePalette(val label: String, val subtitle: String) {
    FINANCE_BLUE("清透金融蓝", "白卡冷灰底 · 专业通透"),
    PINE_TEAL("清记松石青", "青绿品牌色 · 清爽现代"),
    WARM_SAGE("暖纸鼠尾草", "米白纸感底 · 柔和护眼"),
    DYNAMIC("跟随系统", "Android 动态壁纸取色");

    companion object {
        fun fromName(raw: String?): AppThemePalette =
            entries.firstOrNull { it.name == raw } ?: FINANCE_BLUE
    }
}

/**
 * 默认购买平台与支付方式预设（用户可自由新增自定义项并持久化复用）
 */
object PaymentOptionDefaults {
    val defaultPurchasePlatforms: List<String> = listOf(
        "线下门店", "美团", "淘宝", "京东", "拼多多", "抖音", "微信小程序", "饿了么", "App 直购"
    )
    val defaultPaymentMethods: List<String> = listOf(
        "微信零钱", "支付宝余额", "花呗", "储蓄卡", "信用卡", "云闪付", "现金"
    )
}

/**
 * AI 与采集设置模型（统一单多模态模型配置）
 */
@Immutable
data class AiSettings(
    val modelConfig: AiEndpointConfig = AiEndpointConfig(),
    val listenerEnabled: Boolean = true,
    /** 通知监听白名单（包名）；为空表示尚未选择，此时不处理任何应用通知 */
    val monitoredPackages: Set<String> = emptySet(),
    /** 可选原生银行短信直收开关（需 RECEIVE_SMS 权限，补齐国产 ROM 折叠短信漏单） */
    val smsDirectListenEnabled: Boolean = false,
    val keepAliveEnabled: Boolean = false,
    /** 月度总预算（最小货币单位整数，如 3000.00 元 -> 300000；0 表示未设置） */
    val monthlyBudgetMinor: Long = 0L,
    /** 外观配色方案 */
    val themePalette: AppThemePalette = AppThemePalette.FINANCE_BLUE,
    /** 用户自定义购买平台 */
    val customPurchasePlatforms: List<String> = emptyList(),
    /** 用户自定义支付方式（如具体银行卡/信用卡名） */
    val customPaymentMethods: List<String> = emptyList(),
    /** 首次启动引导是否已完成（完成或跳过后不再出现） */
    val onboardingCompleted: Boolean = false,
    /** 是否接收 GitHub Pre-release 测试版更新 */
    val includePreReleaseUpdates: Boolean = false,
    /** 上次自动检查更新成功的时间戳（毫秒），用于 24 小时冷却 */
    val lastUpdateCheckAt: Long = 0L,
    /** 用户选择「忽略此版本」的 Release Tag（如 v1.2.0），仅抑制自动弹窗 */
    val ignoredUpdateTag: String = ""
) {
    fun allPurchasePlatforms(): List<String> =
        (PaymentOptionDefaults.defaultPurchasePlatforms + customPurchasePlatforms).distinct()

    fun allPaymentMethods(): List<String> =
        (PaymentOptionDefaults.defaultPaymentMethods + customPaymentMethods).distinct()

    fun matchWindowMillis(): Long = 2 * 60 * 1000L

    fun reminderDelayMillis(): Long = 2 * 60 * 1000L
}
