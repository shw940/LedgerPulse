package com.solstice.ledger.domain.capture

/**
 * 监听应用选择页的推荐包名清单：按展示顺序排列，仅在本机已安装时出现，默认不勾选。
 */
object AppCatalog {
    val recommendedPackages: List<String> = listOf(
        "com.tencent.mm",              // 微信
        "com.eg.android.AlipayGphone", // 支付宝
        "com.sankuai.meituan",         // 美团
        "me.ele",                      // 饿了么
        "com.taobao.taobao",           // 淘宝
        "com.tmall.wireless",          // 天猫
        "com.jingdong.app.mall",       // 京东
        "com.xunmeng.pinduoduo"        // 拼多多
    )

    fun displayNameFor(packageName: String, fallbackName: String): String =
        fallbackName.ifBlank { packageName }
}
