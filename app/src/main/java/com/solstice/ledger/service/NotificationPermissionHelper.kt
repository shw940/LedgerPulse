package com.solstice.ledger.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

@Immutable
data class PermissionStatus(
    val notificationListenerGranted: Boolean = false,
    val postNotificationsGranted: Boolean = true,
    val batteryOptimizationIgnored: Boolean = false
) {
    /** 自动记账核心权限是否已就绪（通知使用权为必需项） */
    val isCoreReady: Boolean
        get() = notificationListenerGranted

    /** 全部推荐权限是否均已开启 */
    val allGranted: Boolean
        get() = notificationListenerGranted && postNotificationsGranted && batteryOptimizationIgnored

    /** 未开启的权限数量（用于设置页分区状态摘要） */
    val missingCount: Int
        get() = listOf(
            notificationListenerGranted,
            postNotificationsGranted,
            batteryOptimizationIgnored
        ).count { !it }
}

/**
 * 通知使用权、提醒通知权限与忽略电池优化的真实状态检测及系统设置直达工具：
 * 1. 使用系统真实授权列表（NotificationManagerCompat.getEnabledListenerPackages），
 *    避免覆盖安装/冷启动时因 onListenerConnected 尚未回调导致的误报；
 * 2. 若已获系统授权但服务尚未连接，自动调用 requestRebind() 请求系统立即重新绑定；
 * 3. 提供忽略电池优化与应用信息页（用于 Android 13+ 允许受限设置）的一键直达。
 */
object NotificationPermissionHelper {

    fun isListenerPermissionGranted(context: Context): Boolean {
        val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
        return enabledPackages.contains(context.packageName)
    }

    fun isPostNotificationsGranted(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
    }

    fun isReceiveSmsGranted(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECEIVE_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun readStatus(context: Context): PermissionStatus {
        return PermissionStatus(
            notificationListenerGranted = isListenerPermissionGranted(context),
            postNotificationsGranted = isPostNotificationsGranted(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context)
        )
    }

    fun requestRebindIfPermitted(context: Context) {
        if (!isListenerPermissionGranted(context)) return
        if (LedgerNotificationListenerService.isConnected.value) return
        runCatching {
            val component = ComponentName(context, LedgerNotificationListenerService::class.java)
            NotificationListenerService.requestRebind(component)
        }
    }

    fun openListenerSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { openAppDetailsSettings(context) }
    }

    @SuppressLint("BatteryLife")
    fun openBatteryOptimizationSettings(context: Context) {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedDirect = runCatching { context.startActivity(directIntent) }.isSuccess
        if (openedDirect) return

        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(listIntent) }
            .onFailure { openAppDetailsSettings(context) }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
