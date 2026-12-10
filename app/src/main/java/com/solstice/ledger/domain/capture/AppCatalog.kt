package com.solstice.ledger.domain.capture

data class MonitoredAppSpec(
    val packageName: String,
    val displayName: String,
    val group: String,
    val defaultEnabled: Boolean = true
)

/**
 * 预置常见支付、银行、电商/商家与短信应用清单（支持用户在设置页勾选增删）。
 */
object AppCatalog {
    val presetApps: List<MonitoredAppSpec> = listOf(
        // 支付平台
        MonitoredAppSpec("com.tencent.mm", "微信", "支付平台"),
        MonitoredAppSpec("com.eg.android.AlipayGphone", "支付宝", "支付平台"),
        MonitoredAppSpec("com.unionpay", "云闪付", "支付平台"),
        MonitoredAppSpec("cn.gov.pbc.dcep", "数字人民币", "支付平台"),

        // 主流银行
        MonitoredAppSpec("cmb.pb", "招商银行", "银行"),
        MonitoredAppSpec("com.cmbchina.ccd.pluto.cmbActivity", "掌上生活", "银行"),
        MonitoredAppSpec("com.icbc", "中国工商银行", "银行"),
        MonitoredAppSpec("com.chinamworld.main", "中国建设银行", "银行"),
        MonitoredAppSpec("com.android.bankabc", "中国农业银行", "银行"),
        MonitoredAppSpec("com.chinamworld.bocmbci", "中国银行", "银行"),
        MonitoredAppSpec("com.bankcomm.Bankcomm", "交通银行", "银行"),
        MonitoredAppSpec("com.yitong.mbank.psbc", "邮储银行", "银行"),
        MonitoredAppSpec("com.ecitic.bank.mobile", "中信银行", "银行"),
        MonitoredAppSpec("cn.com.spdb.mobilebank.per", "浦发银行", "银行"),
        MonitoredAppSpec("com.cebbank.mobile.cemb", "光大银行", "银行"),
        MonitoredAppSpec("cn.com.cmbc.newmbank", "民生银行", "银行"),
        MonitoredAppSpec("com.cib.cibmb", "兴业银行", "银行"),
        MonitoredAppSpec("com.pingan.paces.ccms", "平安口袋银行", "银行"),

        // 消费商家与电商外卖
        MonitoredAppSpec("com.lucky.luckyclient", "瑞幸咖啡", "商家与电商"),
        MonitoredAppSpec("com.sankuai.meituan", "美团", "商家与电商"),
        MonitoredAppSpec("me.ele", "饿了么", "商家与电商"),
        MonitoredAppSpec("com.taobao.taobao", "淘宝", "商家与电商"),
        MonitoredAppSpec("com.jingdong.app.mall", "京东", "商家与电商"),
        MonitoredAppSpec("com.xunmeng.pinduoduo", "拼多多", "商家与电商"),
        MonitoredAppSpec("com.sdu.didi.psnger", "滴滴出行", "商家与电商"),
        MonitoredAppSpec("com.starbucks.cn", "星巴克", "商家与电商"),
        MonitoredAppSpec("com.mcdonalds.gma.cn", "麦当劳", "商家与电商"),
        MonitoredAppSpec("com.yek.android.kfc.activitys", "肯德基", "商家与电商"),

        // 系统短信（银行卡短信扣款）
        MonitoredAppSpec("com.android.mms", "系统短信", "短信"),
        MonitoredAppSpec("com.google.android.apps.messaging", "Google 信息", "短信"),
        MonitoredAppSpec("com.samsung.android.messaging", "三星信息", "短信"),
        MonitoredAppSpec("com.hihonor.mms", "荣耀信息", "短信")
    )

    val defaultWhitelistPackages: Set<String> =
        presetApps.filter { it.defaultEnabled }.map { it.packageName }.toSet()

    fun displayNameFor(packageName: String, fallbackName: String): String {
        val known = presetApps.firstOrNull { it.packageName == packageName }?.displayName
        return known ?: fallbackName.ifBlank { packageName }
    }

    fun isBankOrSmsPackage(packageName: String): Boolean {
        val spec = presetApps.firstOrNull { it.packageName == packageName }
        return spec != null && (spec.group == "银行" || spec.group == "短信")
    }

    fun isPaymentPlatformPackage(packageName: String): Boolean {
        val spec = presetApps.firstOrNull { it.packageName == packageName }
        return spec != null && spec.group == "支付平台"
    }
}
