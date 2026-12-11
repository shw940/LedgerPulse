package com.solstice.ledger.service

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.solstice.ledger.LedgerApp
import com.solstice.ledger.domain.capture.MonitoredAppFilter
import com.solstice.ledger.domain.capture.NotificationPreFilter
import com.solstice.ledger.domain.model.RawNotificationInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 系统通知实时监听服务：
 * 仅在内存中提取标题与正文送入 TransactionPipeline（并行提取 + 串行关联落库），绝不直接落盘原文。
 * 命中预过滤后短暂持有 PARTIAL_WAKE_LOCK，防止息屏/Doze 中断远端 AI 识别请求。
 */
class LedgerNotificationListenerService : NotificationListenerService() {

    private val app by lazy { application as LedgerApp }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
    }

    override fun onDestroy() {
        super.onDestroy()
        _isConnected.value = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        if (!MonitoredAppFilter.isMonitored(sbn.packageName, app.settingsRepository.current)) return

        val notification = sbn.notification ?: return
        val extras = notification.extras

        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val latestInboxLine = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { line -> line.isNotBlank() } }
            ?.lastOrNull()
            .orEmpty()
        val body = when {
            bigText.isNotBlank() -> bigText
            latestInboxLine.isNotBlank() && (text.isBlank() || text.contains("条新消息") || text.contains("条消息")) -> latestInboxLine
            text.isNotBlank() -> text
            latestInboxLine.isNotBlank() -> latestInboxLine
            subText.isNotBlank() -> subText
            else -> notification.tickerText?.toString().orEmpty()
        }

        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 || sbn.isOngoing

        val appName = resolveAppLabel(sbn.packageName)

        val input = RawNotificationInput(
            packageName = sbn.packageName,
            appName = appName,
            notificationKey = sbn.key.orEmpty(),
            postTime = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis(),
            title = title,
            body = body,
            isGroupSummary = isGroupSummary,
            isOngoing = isOngoing
        )

        // 先做纯内存预过滤，无关通知直接返回，避免无意义申请唤醒锁
        if (!NotificationPreFilter.evaluate(input, app.settingsRepository.current).allowed) {
            return
        }

        val wakeLock = acquireRecognitionWakeLock()

        // 并发启动每条通知的提取，关联写库阶段由 TransactionPipeline 内部 Mutex 严格串行
        app.appScope.launch {
            try {
                app.pipeline.processNotification(input)
            } finally {
                releaseWakeLock(wakeLock)
            }
        }
    }

    private fun acquireRecognitionWakeLock(): PowerManager.WakeLock? {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
        return runCatching {
            powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
        }.getOrNull()
    }

    private fun releaseWakeLock(wakeLock: PowerManager.WakeLock?) {
        if (wakeLock != null && wakeLock.isHeld) {
            runCatching { wakeLock.release() }
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
    }

    companion object {
        private const val WAKELOCK_TAG = "SolsticeLedger:NotificationRecognition"
        private const val WAKELOCK_TIMEOUT_MS = 180_000L

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
