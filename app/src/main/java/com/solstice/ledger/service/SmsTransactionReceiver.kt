package com.solstice.ledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Telephony
import com.solstice.ledger.LedgerApp
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.RawNotificationInput
import com.solstice.ledger.feature.autocapture.NotificationPreFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 可选原生银行短信直收广播接收器：
 * - 补齐国产 ROM 静默折叠银行通知短信时的漏单问题；
 * - 仅在用户主动开启「银行短信直收」且已授予 RECEIVE_SMS 权限时生效；
 * - 100% 本地预过滤拦截验证码与噪音，正文仅在内存中流转，配合 NotificationDeduplicator 与通知栏双通道去重。
 */
class SmsTransactionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val app = context.applicationContext as? LedgerApp ?: return
        val settings = app.settingsRepository.current
        if (!settings.listenerEnabled || !settings.smsDirectListenEnabled) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val sender = messages.firstOrNull()?.displayOriginatingAddress?.trim().orEmpty()
        val body = buildString {
            messages.forEach { msg ->
                val part = msg.displayMessageBody ?: msg.messageBody
                if (!part.isNullOrEmpty()) append(part)
            }
        }.trim()
        if (body.isBlank()) {
            AppLogger.d("PreFilter", "短信正文为空 字数=0")
            return
        }

        val timestamp = messages.firstOrNull()?.timestampMillis
            ?.takeIf { it > 0L }
            ?: System.currentTimeMillis()

        val input = RawNotificationInput(
            packageName = SMS_VIRTUAL_PACKAGE,
            appName = "银行短信",
            notificationKey = "sms|$sender|$timestamp",
            postTime = timestamp,
            title = sender.ifBlank { "银行短信" },
            body = body,
            isGroupSummary = false,
            isOngoing = false,
            sourceType = EvidenceSourceType.SMS
        )

        // 先走纯内存预过滤（100% 本地拦截验证码、无金额短信与噪音），无关短信绝不申请唤醒锁
        val filter = NotificationPreFilter.evaluate(input, settings)
        if (!filter.allowed) {
            AppLogger.d("PreFilter", "短信跳过：${filter.reason} 字数=${body.length}")
            return
        }
        AppLogger.i("SmsReceiver", "命中候选短信 字数=${body.length}")

        val pendingResult = goAsync()
        val wakeLock = acquireWakeLock(context)
        app.appScope.launch {
            try {
                app.pipeline.processNotification(input)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val frames = e.stackTrace.take(8).joinToString("\n") { "at $it" }
                AppLogger.e("SmsReceiver", "处理短信异常：${e.javaClass.name}\n$frames")
            } finally {
                releaseWakeLock(wakeLock)
                runCatching { pendingResult.finish() }
            }
        }
    }

    private fun acquireWakeLock(context: Context): PowerManager.WakeLock? {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
        return runCatching {
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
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

    companion object {
        const val SMS_VIRTUAL_PACKAGE = "system.sms"
        private const val WAKELOCK_TAG = "SolsticeLedger:SmsRecognition"
        private const val WAKELOCK_TIMEOUT_MS = 180_000L
    }
}
