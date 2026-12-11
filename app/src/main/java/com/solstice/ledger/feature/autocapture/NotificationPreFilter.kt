package com.solstice.ledger.feature.autocapture

import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.RawNotificationInput

data class PreFilterResult(
    val allowed: Boolean,
    val reason: String
)

/**
 * AI 调用前预过滤（默认全应用关键词模式，无需用户配置白名单）：
 * 自动忽略验证码、聊天噪音和无金额推送，兼容符号前缀（¥18.90）、币种前缀（RMB 18.90 / 人民币18.90 / USD 9.99）与单位后缀（18.90元）。
 */
object NotificationPreFilter {

    private val amountPattern = Regex(
        """([¥￥$€£]\s*\d+(?:,\d{3})*(?:\.\d{1,2})?|(?:人民币|CNY|RMB|USD|HKD|EUR|JPY|GBP)\s*\d+(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:,\d{3})*(?:\.\d{1,2})?\s*(?:元|块|人民币|CNY|RMB|USD|HKD|EUR|JPY|GBP))""",
        RegexOption.IGNORE_CASE
    )

    private val transactionKeywords = listOf(
        "支付", "付款", "消费", "扣款", "实付", "已付", "已扣", "支出", "买单",
        "下单", "订单支付", "扣费", "刷卡", "交易", "交易成功", "账单", "付款成功",
        "免密", "自动续费", "代扣", "储蓄卡", "信用卡", "尾号", "微信支付",
        "支付宝", "快捷支付", "快捷消费", "网上支付", "财付通", "美团支付",
        "云闪付", "银联", "转账支出",
        // 收入 / 入账 / 退款 / 冲正 / 还款 / 内部划转关键词（交由 DeepSeek Agent 语义决策）
        "收款", "收钱", "入账", "到账", "转入", "工资", "薪酬", "薪资",
        "退款", "退回", "原路退回", "退款成功", "撤销", "冲正", "退货",
        "红包", "收益", "分红", "报销", "收入", "转给你",
        "还款", "提现", "充值", "转出", "跨行转账"
    )

    private val noiseKeywords = listOf(
        "验证码", "校验码", "动态密码", "动态码", "安全码", "短信验证", "登录验证",
        "登录密码", "授权码", "切勿泄露", "请勿泄露", "切勿告知", "请勿转发",
        "取件码", "核销码", "正在输入", "请求加你为好友",
        "撤回了一条消息", "拍了拍", "群聊", "红包封面", "领券", "立减券待领取"
    )

    fun evaluate(input: RawNotificationInput, settings: AiSettings): PreFilterResult {
        if (!settings.listenerEnabled) {
            return PreFilterResult(false, "自动监听已关闭")
        }

        val fullText = "${input.title} ${input.body}"

        if (noiseKeywords.any { fullText.contains(it) }) {
            return PreFilterResult(false, "命中验证码/聊天/营销噪音过滤")
        }

        if (!amountPattern.containsMatchIn(fullText)) {
            return PreFilterResult(false, "未包含有效金额格式")
        }

        if (transactionKeywords.none { fullText.contains(it, ignoreCase = true) }) {
            return PreFilterResult(false, "未命中交易/收支关键词")
        }

        return PreFilterResult(true, "关键词命中")
    }
}
