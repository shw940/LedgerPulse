package com.solstice.ledger.core.model

import androidx.compose.runtime.Immutable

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

enum class EvidenceSourceType(val label: String) {
    NOTIFICATION("系统通知"),
    SMS("银行短信"),
    SCREENSHOT("主动截图"),
    MANUAL("手动输入"),
    BATCH_IMPORT("批量导入")
}

enum class EvidenceMatchStatus(val label: String) {
    CREATED_NEW("新建账单"),
    MATCHED("已关联"),
    PENDING_REVIEW("待确认"),
    IGNORED("已忽略")
}

/** 用户改过的字段在后续合并和重算时保持原值。 */
enum class ExpenseField(val key: String, val label: String) {
    AMOUNT("amount", "金额"),
    MERCHANT("merchant", "商户"),
    CATEGORY("category", "分类"),
    ITEM_SUMMARY("item_summary", "摘要"),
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

@Immutable
data class Expense(
    val id: Long = 0L,
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val amountMinor: Long,
    val currency: String = "CNY",
    val merchant: String,
    val categoryPrimary: String,
    val categorySecondary: String,
    val itemSummary: String = "",
    val legacyItems: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    /** 旧账单的支付渠道。新记录使用 fundingAccount。 */
    val paymentChannel: String = "",
    val fundingAccount: String = "",
    val orderNo: String = "",
    val note: String = "",
    val occurredAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
    /** 自动记账的合并窗口从创建时起算，合并不顺延。 */
    val matchWindowExpiresAt: Long,
    /** 2分钟汇总提醒是否已发送或已取消 */
    val reminderHandled: Boolean = false,
    /** 用户手动编辑后是否已触发过免打扰 */
    val editedByUser: Boolean = false,
    val userLockedFields: Set<ExpenseField> = emptySet(),
    /** 是否已全额退款冲销（冲销后不再计入支出统计，点击通知仍可查看留痕） */
    val isRefunded: Boolean = false,
    /** 累计已退款金额（最小货币单位整数） */
    val refundedAmountMinor: Long = 0L,
    /** 查询时汇总，不单独存储。 */
    val evidenceCount: Int = 1
) {
    fun categoryDisplay(): String =
        if (categorySecondary.isNotBlank()) "$categoryPrimary / $categorySecondary" else categoryPrimary

    fun paymentMethodDisplay(): String = fundingAccount.ifBlank { paymentChannel }
}

/** 凭证仅保存结构化字段和指纹。 */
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
    val itemSummary: String = "",
    val legacyItems: List<ExpenseItem> = emptyList(),
    val purchasePlatform: String = "",
    val paymentChannel: String = "",
    val fundingAccount: String = "",
    val orderNo: String = "",
    val occurredAt: Long,
    val receivedAt: Long,
    val matchStatus: EvidenceMatchStatus,
    val candidateExpenseIds: List<Long> = emptyList(),
    val aiReason: String = "",
    val recognizerTag: String = "AI",
    // 仅保存能从同一支付凭证核实的优惠前金额，不保存原文。
    val verifiedOriginalMinor: Long? = null,
    val timeReliable: Boolean = false
) {
    fun sourceName(): String = sourceAppName.trim().takeUnless { it.isEmpty() || it == sourceAppPackage }
        ?: sourceType.label

    fun paymentMethodDisplay(): String = fundingAccount.ifBlank { paymentChannel }
}

/** 识别失败时暂存原文，重试成功后删除。 */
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
    val retryCount: Int = 0,
    val sourceType: EvidenceSourceType = EvidenceSourceType.NOTIFICATION
)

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

data class ExtractedTransaction(
    val isExpense: Boolean,
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val ignoreReason: String = "",
    val amountMinor: Long = 0L,
    val currency: String = "CNY",
    val merchant: String = "",
    val categoryPrimary: String = "",
    val categorySecondary: String = "",
    val itemSummary: String = "",
    val note: String = "",
    val fundingAccount: String = "",
    val occurredAt: Long? = null,
    val recognizerTag: String = "AI",
    val isAmbiguous: Boolean = false
)

enum class AiProtocol(
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    OPENAI_COMPATIBLE(
        label = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com",
        defaultModel = "deepseek-chat"
    );

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun fromName(name: String?): AiProtocol = OPENAI_COMPATIBLE
    }
}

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

object PaymentOptionDefaults {
    val defaultPaymentMethods: List<String> = listOf(
        "微信零钱", "支付宝余额", "花呗", "储蓄卡", "信用卡", "云闪付", "现金"
    )
}

@Immutable
data class AiSettings(
    val modelConfig: AiEndpointConfig = AiEndpointConfig(),
    val listenerEnabled: Boolean = true,
    /** 通知监听白名单（包名）；为空表示尚未选择，此时不处理任何应用通知 */
    val monitoredPackages: Set<String> = emptySet(),
    /** 直接接收银行短信需 RECEIVE_SMS 权限。 */
    val smsDirectListenEnabled: Boolean = false,
    val keepAliveEnabled: Boolean = false,
    val themePalette: AppThemePalette = AppThemePalette.FINANCE_BLUE,
    /** 兼容旧版留存的支付方式，仅供自动识别使用 */
    val customPaymentMethods: List<String> = emptyList(),
    /** 跳过引导也算完成。 */
    val onboardingCompleted: Boolean = false,
    val includePreReleaseUpdates: Boolean = false,
    /** 上次自动检查更新成功的时间戳（毫秒），用于 24 小时冷却 */
    val lastUpdateCheckAt: Long = 0L,
    /** 用户选择「忽略此版本」的 Release Tag（如 v1.2.0），仅抑制自动弹窗 */
    val ignoredUpdateTag: String = ""
) {
    fun allPaymentMethods(): List<String> =
        (PaymentOptionDefaults.defaultPaymentMethods + customPaymentMethods).distinct()

    fun matchWindowMillis(): Long = 2 * 60 * 1000L

    fun reminderDelayMillis(): Long = 2 * 60 * 1000L
}

sealed class PipelineOutcome {
    data class Deduplicated(val reason: String) : PipelineOutcome()
    data class FilteredOut(val reason: String) : PipelineOutcome()
    data class IgnoredNonExpense(val reason: String) : PipelineOutcome()
    data class CreatedNew(val expenseId: Long, val evidenceId: Long) : PipelineOutcome()
    data class MatchedExisting(val expenseId: Long, val evidenceId: Long, val reason: String) : PipelineOutcome()
    data class RefundApplied(val expenseId: Long, val evidenceId: Long, val isFullReversal: Boolean, val reason: String) : PipelineOutcome()
    data class PendingReview(val evidenceId: Long, val candidateIds: List<Long>, val reason: String) : PipelineOutcome()
    data class FailedQueued(val failedItemId: Long, val errorMessage: String) : PipelineOutcome()
}
