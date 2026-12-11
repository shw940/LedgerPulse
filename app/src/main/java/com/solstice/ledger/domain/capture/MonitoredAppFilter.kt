package com.solstice.ledger.domain.capture

import com.solstice.ledger.domain.model.AiSettings

/**
 * 通知监听应用白名单判定：仅允许用户勾选的包名进入预过滤与 AI 管线。
 */
object MonitoredAppFilter {
    fun isMonitored(packageName: String, settings: AiSettings): Boolean =
        packageName in settings.monitoredPackages
}
