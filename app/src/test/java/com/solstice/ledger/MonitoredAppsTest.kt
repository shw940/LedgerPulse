package com.solstice.ledger

import com.solstice.ledger.domain.capture.AppCatalog
import com.solstice.ledger.domain.capture.InstalledApp
import com.solstice.ledger.domain.capture.MonitoredAppArranger
import com.solstice.ledger.domain.capture.MonitoredAppFilter
import com.solstice.ledger.domain.capture.NotificationPreFilter
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.EvidenceSourceType
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.service.SmsTransactionReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoredAppsTest {

    @Test
    fun `isMonitored allows whitelisted package and blocks non-whitelisted or empty whitelist`() {
        val emptySettings = AiSettings(listenerEnabled = true, monitoredPackages = emptySet())
        assertFalse(MonitoredAppFilter.isMonitored("com.tencent.mm", emptySettings))
        assertFalse(MonitoredAppFilter.isMonitored("com.eg.android.AlipayGphone", emptySettings))

        val configured = AiSettings(
            listenerEnabled = true,
            monitoredPackages = setOf("com.tencent.mm", "cmb.pb")
        )
        assertTrue(MonitoredAppFilter.isMonitored("com.tencent.mm", configured))
        assertTrue(MonitoredAppFilter.isMonitored("cmb.pb", configured))
        assertFalse(MonitoredAppFilter.isMonitored("com.eg.android.AlipayGphone", configured))
        assertFalse(MonitoredAppFilter.isMonitored("com.sankuai.meituan", configured))
    }

    @Test
    fun `arrange places installed recommended apps in catalog order and sorts others with selected first`() {
        val installed = listOf(
            InstalledApp("com.xunmeng.pinduoduo", "拼多多"),
            InstalledApp("com.bank.z", "Z Bank"),
            InstalledApp("com.tencent.mm", "微信"),
            InstalledApp("com.bank.a", "A Bank"),
            InstalledApp("com.tmall.wireless", "天猫"),
            InstalledApp("com.bank.m", "M Bank")
        )

        val sections = MonitoredAppArranger.arrange(
            installed = installed,
            selected = setOf("com.bank.z", "com.tencent.mm"),
            labelComparator = String.CASE_INSENSITIVE_ORDER
        )

        // 仅含已安装的推荐应用，且严格按 AppCatalog.recommendedPackages 顺序
        assertEquals(
            listOf("com.tencent.mm", "com.tmall.wireless", "com.xunmeng.pinduoduo"),
            sections.recommended.map { it.packageName }
        )
        // 其他应用不包含推荐项；已勾选排最前，其余按比较器排序
        assertEquals(
            listOf("com.bank.z", "com.bank.a", "com.bank.m"),
            sections.others.map { it.packageName }
        )
        assertTrue(sections.others.none { it.packageName in AppCatalog.recommendedPackages })
    }

    @Test
    fun `filter searches both sections case-insensitively and returns original on blank query`() {
        val installed = listOf(
            InstalledApp("com.tencent.mm", "WeChat 微信"),
            InstalledApp("com.eg.android.AlipayGphone", "支付宝"),
            InstalledApp("com.bank.wechatpay", "WeBank 微众银行"),
            InstalledApp("cmb.pb", "招商银行")
        )
        val sections = MonitoredAppArranger.arrange(
            installed = installed,
            selected = emptySet(),
            labelComparator = String.CASE_INSENSITIVE_ORDER
        )

        assertEquals(sections, MonitoredAppArranger.filter(sections, "   "))

        val filtered = MonitoredAppArranger.filter(sections, "we")
        assertEquals(listOf("com.tencent.mm"), filtered.recommended.map { it.packageName })
        assertEquals(listOf("com.bank.wechatpay"), filtered.others.map { it.packageName })
    }

    @Test
    fun `prune removes uninstalled packages while keeping installed ones`() {
        val selected = setOf("com.tencent.mm", "cmb.pb", "com.uninstalled.app")
        val installed = setOf("com.tencent.mm", "com.eg.android.AlipayGphone", "cmb.pb")
        assertEquals(setOf("com.tencent.mm", "cmb.pb"), MonitoredAppArranger.prune(selected, installed))
    }

    @Test
    fun `direct SMS reception stays unaffected when monitoredPackages is empty`() {
        val settings = AiSettings(
            listenerEnabled = true,
            monitoredPackages = emptySet(),
            smsDirectListenEnabled = true
        )
        val sms = RawNotificationInput(
            packageName = SmsTransactionReceiver.SMS_VIRTUAL_PACKAGE,
            appName = "银行短信",
            notificationKey = "sms|95555|1000",
            postTime = 1_000L,
            title = "95555",
            body = "您尾号1234储蓄卡于12月11日消费人民币28.50元",
            sourceType = EvidenceSourceType.SMS
        )
        assertTrue(NotificationPreFilter.evaluate(sms, settings).allowed)
    }
}
