package com.solstice.ledger.core.log

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.service.LedgerNotificationListenerService
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.service.PermissionStatus
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class DiagnosticEnvironment(
    val exportedAtText: String,
    val appVersionName: String,
    val appVersionCode: Long,
    val androidRelease: String,
    val sdkInt: Int,
    val deviceModel: String,
    val listenerEnabled: Boolean,
    val listenerConnected: Boolean,
    val monitoredAppCount: Int,
    val notificationListenerGranted: Boolean,
    val postNotificationsGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val smsPermissionGranted: Boolean,
    val smsDirectListenEnabled: Boolean,
    val keepAliveEnabled: Boolean,
    val includePreReleaseUpdates: Boolean,
    val aiConfigured: Boolean,
    val aiProtocolName: String,
    val aiModelId: String,
    val aiEndpointHost: String
)

object AndroidLogSupport {
    private val installed = AtomicReference<RollingLogStore?>()
    private val fileDate = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    private val exportSeq = AtomicInteger(0)
    private const val EXPORT_CACHE_TTL_MILLIS = 60 * 60_000L

    @Synchronized
    fun initialize(context: Context): RollingLogStore {
        installed.get()?.let { return it }
        val store = RollingLogStore(File(context.applicationContext.filesDir, "logs"))
        AppLogger.install(store) { level, tag, text, _ ->
            val priority = when (level) {
                LogLevel.DEBUG -> Log.DEBUG
                LogLevel.INFO -> Log.INFO
                LogLevel.WARN -> Log.WARN
                LogLevel.ERROR -> Log.ERROR
            }
            Log.println(priority, "LedgerPulse/$tag", text)
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                AppLogger.logCrashSync(thread.name, throwable)
            } catch (_: Throwable) {
                // 隔离崩溃日志自身故障，确保原未捕获异常处理器仍正常接管。
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
        installed.set(store)
        return store
    }

    fun collectEnvironment(
        context: Context,
        settings: AiSettings,
        permissionStatus: PermissionStatus
    ): DiagnosticEnvironment {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val ai = settings.modelConfig
        return DiagnosticEnvironment(
            exportedAtText = LedgerTimeFormatters.formatFullDateTime(System.currentTimeMillis()),
            appVersionName = info.versionName.orEmpty(),
            appVersionCode = PackageInfoCompat.getLongVersionCode(info),
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            listenerEnabled = settings.listenerEnabled,
            listenerConnected = LedgerNotificationListenerService.isConnected.value,
            monitoredAppCount = settings.monitoredPackages.size,
            notificationListenerGranted = permissionStatus.notificationListenerGranted,
            postNotificationsGranted = permissionStatus.postNotificationsGranted,
            batteryOptimizationIgnored = permissionStatus.batteryOptimizationIgnored,
            smsPermissionGranted = NotificationPermissionHelper.isReceiveSmsGranted(context),
            smsDirectListenEnabled = settings.smsDirectListenEnabled,
            keepAliveEnabled = settings.keepAliveEnabled,
            includePreReleaseUpdates = settings.includePreReleaseUpdates,
            aiConfigured = ai.isConfigured,
            aiProtocolName = ai.protocol.name,
            aiModelId = LogSanitizer.withoutSecret(ai.modelId, ai.apiKey),
            aiEndpointHost = LogSanitizer.withoutSecret(LogSanitizer.safeHost(ai.baseUrl), ai.apiKey)
        )
    }

    fun buildDiagnosticHeader(env: DiagnosticEnvironment): String {
        fun Boolean.label() = if (this) "是" else "否"
        return LogSanitizer.sanitize(buildString {
            appendLine("清记运行日志")
            appendLine("导出时间：${env.exportedAtText}")
            appendLine("应用版本：${env.appVersionName} (${env.appVersionCode})")
            appendLine("设备：${env.deviceModel} · Android ${env.androidRelease} (SDK ${env.sdkInt})")
            appendLine("监听开启：${env.listenerEnabled.label()} · 服务已连接：${env.listenerConnected.label()} · 监听应用数：${env.monitoredAppCount}")
            appendLine("通知使用权：${env.notificationListenerGranted.label()} · 通知权限：${env.postNotificationsGranted.label()} · 忽略电池优化：${env.batteryOptimizationIgnored.label()}")
            appendLine("短信权限：${env.smsPermissionGranted.label()} · 短信直收：${env.smsDirectListenEnabled.label()}")
            appendLine("后台保活：${env.keepAliveEnabled.label()} · 接收预发布更新：${env.includePreReleaseUpdates.label()}")
            appendLine("AI 已配置：${env.aiConfigured.label()} · 协议：${env.aiProtocolName}")
            appendLine("AI 模型：${env.aiModelId.ifBlank { "未配置" }} · 接口域名：${env.aiEndpointHost}")
        })
    }

    fun defaultExportFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val time = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
        return "LedgerPulse-log-${fileDate.format(time)}.log"
    }

    private fun exportText(store: RollingLogStore, env: DiagnosticEnvironment): String =
        buildDiagnosticHeader(env) + "\n" + store.readRawText().ifEmpty { "（当前无运行日志）\n" }

    @Synchronized
    fun createExportFile(context: Context, store: RollingLogStore, env: DiagnosticEnvironment): File {
        val text = exportText(store, env)
        val dir = File(context.cacheDir, "log_exports")
        Files.createDirectories(dir.toPath())
        val cutoff = System.currentTimeMillis() - EXPORT_CACHE_TTL_MILLIS
        dir.listFiles()
            ?.filter { it.isFile && it.extension == "log" && it.lastModified() < cutoff }
            ?.forEach { Files.deleteIfExists(it.toPath()) }
        val base = defaultExportFileName().removeSuffix(".log")
        val uniqueName = "${base}-${exportSeq.incrementAndGet()}.log"
        return File(dir, uniqueName).apply { writeText(text, Charsets.UTF_8) }
    }

    fun writeExportToUri(context: Context, uri: Uri, store: RollingLogStore, env: DiagnosticEnvironment): Result<Unit> = runCatching {
        val text = exportText(store, env)
        val stream = try {
            context.contentResolver.openOutputStream(uri, "wt")
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: FileNotFoundException) {
            null
        } ?: context.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("无法打开日志导出文件")
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
    }

    fun prepareShareIntent(context: Context, store: RollingLogStore, env: DiagnosticEnvironment): Result<Intent> = runCatching {
        val file = createExportFile(context, store, env)
        buildShareIntent(context, file)
    }

    fun shareExportFile(context: Context, file: File): Result<Unit> = runCatching {
        context.startActivity(buildShareIntent(context, file))
    }

    private fun buildShareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("清记运行日志", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(share, "分享运行日志").apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
