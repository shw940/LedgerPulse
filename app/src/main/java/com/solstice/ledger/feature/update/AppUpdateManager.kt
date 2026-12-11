package com.solstice.ledger.feature.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.solstice.ledger.R
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.model.AppUpdateConfig
import com.solstice.ledger.core.model.AppUpdateUiState
import com.solstice.ledger.core.model.AppVersionComparator
import com.solstice.ledger.core.model.ReleaseInfo
import com.solstice.ledger.core.store.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用版本更新管理器（挂载于 LedgerApp，应用级生命周期）：
 * - 直连 GitHub Official Releases API（支持正式版 / Pre-release 双通道）
 * - 冷启动 24 小时冷却静默检查，发现未忽略的新版本自动弹出 MD3 更新抽屉
 * - 支持原地进度下载与「后台下载」；同版本完整 APK 本地缓存复用、旧包自动清理
 * - 下载完成后根据前后台状态分别执行：直接拉起安装 / 应用内提示安装 / 系统通知点击安装
 */
class AppUpdateManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val scope: CoroutineScope,
    private val openUpdateIntentFactory: (String?) -> Intent
) {
    private val appContext = context.applicationContext

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private val _sheetVisible = MutableStateFlow(false)
    val sheetVisible: StateFlow<Boolean> = _sheetVisible.asStateFlow()

    private val _badgeRelease = MutableStateFlow<ReleaseInfo?>(null)
    val badgeRelease: StateFlow<ReleaseInfo?> = _badgeRelease.asStateFlow()

    private val _readySnackbarEvents = MutableSharedFlow<ReleaseInfo>(extraBufferCapacity = 1)
    val readySnackbarEvents: SharedFlow<ReleaseInfo> = _readySnackbarEvents.asSharedFlow()

    @Volatile
    private var appInForeground: Boolean = false

    @Volatile
    private var awaitingInstallPermission: Boolean = false

    private val autoCheckStarted = AtomicBoolean(false)
    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    init {
        ensureNotificationChannel()
        scope.launch(Dispatchers.IO) {
            cleanupStaleFiles(keepFileName = null)
        }
    }

    fun currentVersionName(): String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.packageManager.getPackageInfo(
                appContext.packageName,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        }
        info.versionName.orEmpty()
    }.getOrDefault("")

    fun setAppInForeground(foreground: Boolean) {
        appInForeground = foreground
    }

    /**
     * 主页面恢复前台时调用：若刚从「安装未知应用」系统授权页返回且已获权，直接继续拉起安装器。
     */
    fun onActivityResumed(activityContext: Context) {
        if (!awaitingInstallPermission) return
        if (!AppUpdateInstaller.canInstallPackages(activityContext)) return
        awaitingInstallPermission = false
        val ready = _state.value as? AppUpdateUiState.ReadyToInstall ?: return
        val file = File(ready.apkFilePath)
        if (file.exists() && file.length() > 0L) {
            launchInstaller(activityContext, file)
        }
    }

    /**
     * 冷启动静默检查（24 小时冷却，不阻断首屏；整个进程生命周期只触发一次）
     */
    fun maybeAutoCheckOnLaunch() {
        if (!autoCheckStarted.compareAndSet(false, true)) return
        val settings = settingsRepository.current
        val now = System.currentTimeMillis()
        if (now - settings.lastUpdateCheckAt < AppUpdateConfig.AUTO_CHECK_INTERVAL_MILLIS) {
            return
        }
        checkForUpdate(manual = false)
    }

    fun checkForUpdate(manual: Boolean) {
        // 如果正在下载或已下载就绪，手动点击直接拉起更新弹窗即可，不打断下载
        val current = _state.value
        if (current is AppUpdateUiState.Downloading || current is AppUpdateUiState.ReadyToInstall) {
            if (manual) _sheetVisible.value = true
            return
        }
        if (checkJob?.isActive == true) return

        checkJob = scope.launch {
            _state.value = AppUpdateUiState.Checking(manual = manual)
            val currentVersion = currentVersionName()
            val includePreRelease = settingsRepository.current.includePreReleaseUpdates

            val result = withContext(Dispatchers.IO) {
                fetchLatestRelease(includePreRelease)
            }

            result.fold(
                onSuccess = { release ->
                    val now = System.currentTimeMillis()
                    settingsRepository.update { it.copy(lastUpdateCheckAt = now) }

                    if (release != null && AppVersionComparator.isNewer(release.tagName, currentVersion)) {
                        AppLogger.i("Update", "发现新版本 ${release.displayTag} 当前=$currentVersion 手动检查=$manual")
                        val cached = findValidCachedApk(release)
                        if (!manual && release.tagName.equals(settingsRepository.current.ignoredUpdateTag, ignoreCase = true)) {
                            // 已忽略此版本：冷启动不打扰、不挂红点
                            AppLogger.i("Update", "已按设置忽略该版本")
                            _badgeRelease.value = null
                            _state.value = AppUpdateUiState.Idle
                        } else {
                            _badgeRelease.value = release
                            _state.value = if (cached != null) {
                                AppUpdateUiState.ReadyToInstall(
                                    release = release,
                                    currentVersion = currentVersion,
                                    apkFilePath = cached.absolutePath
                                )
                            } else {
                                AppUpdateUiState.Available(
                                    release = release,
                                    currentVersion = currentVersion,
                                    cachedApkPath = null
                                )
                            }
                            _sheetVisible.value = true
                        }
                    } else {
                        AppLogger.i("Update", "检查完成，无可用更新 当前=$currentVersion 手动检查=$manual")
                        _badgeRelease.value = null
                        _state.value = if (manual) {
                            AppUpdateUiState.UpToDate(currentVersion = currentVersion, checkedAt = now)
                        } else {
                            AppUpdateUiState.Idle
                        }
                    }
                },
                onFailure = { error ->
                    AppLogger.w("Update", "检查更新失败：${error.javaClass.simpleName} 手动检查=$manual")
                    if (manual) {
                        _state.value = AppUpdateUiState.Error(
                            message = mapNetworkError(error),
                            release = null,
                            currentVersion = currentVersion,
                            fallbackUrl = AppUpdateConfig.RELEASES_WEB_URL
                        )
                        _sheetVisible.value = true
                    } else {
                        // 静默检查失败不打扰用户，也不刷新冷却时间
                        _state.value = AppUpdateUiState.Idle
                    }
                }
            )
        }
    }

    fun openUpdateSheet() {
        when (_state.value) {
            is AppUpdateUiState.Available,
            is AppUpdateUiState.Downloading,
            is AppUpdateUiState.ReadyToInstall,
            is AppUpdateUiState.Error -> _sheetVisible.value = true
            else -> checkForUpdate(manual = true)
        }
    }

    fun dismissSheet() {
        _sheetVisible.value = false
    }

    fun minimizeToBackground() {
        _sheetVisible.value = false
    }

    fun ignoreCurrentRelease() {
        val release = currentRelease() ?: return
        settingsRepository.update { it.copy(ignoredUpdateTag = release.tagName) }
        _badgeRelease.value = null
        _sheetVisible.value = false
        if (_state.value is AppUpdateUiState.Available) {
            _state.value = AppUpdateUiState.Idle
        }
    }

    fun startDownload() {
        val release = currentRelease() ?: return
        val downloadUrl = release.apkDownloadUrl
        if (downloadUrl.isNullOrBlank()) {
            if (AppUpdateInstaller.openInBrowser(appContext, release.htmlUrl)) {
                AppLogger.i("Update", "无 APK 附件，已打开下载页")
            } else {
                AppLogger.w("Update", "无 APK 附件，打开下载页失败")
            }
            return
        }
        if (downloadJob?.isActive == true) return

        val currentVersion = currentVersionName()
        // 若本地已有校验完整的同版本 APK，直接进入待安装态
        val existing = findValidCachedApk(release)
        if (existing != null) {
            AppLogger.i("Update", "已复用缓存安装包 版本=${release.displayTag}")
            _state.value = AppUpdateUiState.ReadyToInstall(
                release = release,
                currentVersion = currentVersion,
                apkFilePath = existing.absolutePath
            )
            return
        }

        downloadJob = scope.launch {
            AppLogger.i("Update", "开始下载 版本=${release.displayTag}")
            _state.value = AppUpdateUiState.Downloading(
                release = release,
                currentVersion = currentVersion,
                downloadedBytes = 0L,
                totalBytes = release.apkSizeBytes
            )

            val fileName = safeApkFileName(release)
            val dir = updatesDir()
            val targetFile = File(dir, fileName)
            val partFile = File(dir, "$fileName.part")

            try {
                withContext(Dispatchers.IO) {
                    cleanupStaleFiles(keepFileName = fileName)
                    if (partFile.exists()) partFile.delete()

                    val request = Request.Builder()
                        .url(downloadUrl)
                        .header("User-Agent", userAgent(currentVersion))
                        .get()
                        .build()

                    val call = downloadClient.newCall(request)
                    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                        if (cause is CancellationException) {
                            call.cancel()
                        }
                    }
                    try {
                        call.execute().use { response ->
                            if (!response.isSuccessful) {
                                throw IOException("下载服务器返回 HTTP ${response.code}")
                            }
                            val body = response.body ?: throw IOException("下载响应体为空")
                            val contentLength = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes

                            var downloaded = 0L
                            var lastEmitAt = 0L
                            val buffer = ByteArray(16 * 1024)

                            body.byteStream().use { input ->
                                FileOutputStream(partFile).use { output ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        output.write(buffer, 0, read)
                                        downloaded += read
                                        val now = System.currentTimeMillis()
                                        if (now - lastEmitAt >= 120L || (contentLength > 0L && downloaded >= contentLength)) {
                                            lastEmitAt = now
                                            _state.value = AppUpdateUiState.Downloading(
                                                release = release,
                                                currentVersion = currentVersion,
                                                downloadedBytes = downloaded,
                                                totalBytes = contentLength
                                            )
                                        }
                                    }
                                    output.flush()
                                }
                            }

                            if (downloaded <= 0L) {
                                throw IOException("下载的安装包为空，请重试")
                            }
                            if (release.apkSizeBytes > 0L && downloaded != release.apkSizeBytes) {
                                throw IOException("安装包校验不完整，请重新下载")
                            }
                            if (targetFile.exists()) targetFile.delete()
                            if (!partFile.renameTo(targetFile)) {
                                partFile.copyTo(targetFile, overwrite = true)
                                partFile.delete()
                            }
                        }
                    } finally {
                        cancelHandle?.dispose()
                    }
                }

                _state.value = AppUpdateUiState.ReadyToInstall(
                    release = release,
                    currentVersion = currentVersion,
                    apkFilePath = targetFile.absolutePath
                )
                AppLogger.i("Update", "下载完成 版本=${release.displayTag} 字节数=${targetFile.length()}")
                onDownloadCompleted(release, targetFile)
            } catch (e: Throwable) {
                runCatching { partFile.delete() }
                if (e is CancellationException || !currentCoroutineContext().isActive) {
                    AppLogger.i("Update", "下载已取消")
                    _state.value = AppUpdateUiState.Available(
                        release = release,
                        currentVersion = currentVersion,
                        cachedApkPath = null
                    )
                    return@launch
                }
                AppLogger.w("Update", "下载失败：${e.javaClass.simpleName}")
                _state.value = AppUpdateUiState.Error(
                    message = mapNetworkError(e),
                    release = release,
                    currentVersion = currentVersion,
                    fallbackUrl = release.htmlUrl
                )
                if (!appInForeground) {
                    postUpdateNotification(
                        title = "清记 ${release.displayTag} 下载失败",
                        content = "点击返回应用重试或通过浏览器下载",
                        apkPath = null
                    )
                }
            }
        }
    }

    fun onPreReleaseChannelChanged(includePreRelease: Boolean) {
        if (!includePreRelease) {
            val current = _state.value
            if (current is AppUpdateUiState.Available && current.release.isPreRelease) {
                _state.value = AppUpdateUiState.Idle
            }
            if (_badgeRelease.value?.isPreRelease == true) {
                _badgeRelease.value = null
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    /**
     * 触发安装：若尚未授权「安装未知应用」，打开系统授权页并记住待安装状态。
     */
    fun triggerInstall(activityContext: Context): InstallTriggerOutcome {
        val ready = _state.value as? AppUpdateUiState.ReadyToInstall
        if (ready == null) {
            AppLogger.w("Update", "触发安装失败，安装包尚未就绪")
            return InstallTriggerOutcome.FileMissing
        }
        val file = File(ready.apkFilePath)
        if (!file.exists() || file.length() <= 0L) {
            AppLogger.w("Update", "触发安装失败，缓存安装包缺失")
            _state.value = AppUpdateUiState.Available(
                release = ready.release,
                currentVersion = ready.currentVersion,
                cachedApkPath = null
            )
            return InstallTriggerOutcome.FileMissing
        }
        if (!AppUpdateInstaller.canInstallPackages(activityContext)) {
            awaitingInstallPermission = true
            if (AppUpdateInstaller.openUnknownSourcesSettings(activityContext)) {
                AppLogger.i("Update", "已打开安装授权页")
            } else {
                AppLogger.w("Update", "打开安装授权页失败")
            }
            return InstallTriggerOutcome.PermissionRequested
        }
        awaitingInstallPermission = false
        val launched = launchInstaller(activityContext, file)
        return if (launched.isSuccess) {
            NotificationManagerCompat.from(appContext).cancel(UPDATE_NOTIFICATION_ID)
            InstallTriggerOutcome.InstallerLaunched
        } else {
            InstallTriggerOutcome.Failed(launched.exceptionOrNull()?.message ?: "无法拉起系统安装器")
        }
    }

    private fun launchInstaller(context: Context, file: File): Result<Unit> =
        AppUpdateInstaller.launchApkInstaller(context, file)
            .onSuccess { AppLogger.i("Update", "已拉起系统安装器") }
            .onFailure { AppLogger.w("Update", "拉起系统安装器失败：${it.javaClass.simpleName}") }

    /**
     * 处理来自「下载完成」系统通知的点击事件（即使进程重建也能安全校验缓存路径并拉起安装）
     */
    fun handleNotificationTap(activityContext: Context, apkPathFromIntent: String?) {
        NotificationManagerCompat.from(appContext).cancel(UPDATE_NOTIFICATION_ID)
        val current = _state.value
        if (current is AppUpdateUiState.ReadyToInstall) {
            _sheetVisible.value = true
            if (AppUpdateInstaller.canInstallPackages(activityContext)) {
                triggerInstall(activityContext)
            }
            return
        }
        if (!apkPathFromIntent.isNullOrBlank()) {
            val candidate = File(apkPathFromIntent)
            val updatesRoot = updatesDir().canonicalPath
            val isInsideUpdatesDir = runCatching {
                candidate.canonicalPath.startsWith("$updatesRoot${File.separator}")
            }.getOrDefault(false)
            if (isInsideUpdatesDir && candidate.exists() && candidate.isFile && candidate.length() > 0L) {
                if (AppUpdateInstaller.canInstallPackages(activityContext)) {
                    launchInstaller(activityContext, candidate)
                } else {
                    openUpdateSheet()
                }
                return
            }
        }
        openUpdateSheet()
    }

    private fun onDownloadCompleted(release: ReleaseInfo, apkFile: File) {
        if (appInForeground) {
            if (_sheetVisible.value) {
                // 弹窗在前台：若已有安装权限直接拉起系统安装器；否则弹窗原地显示「前往授权并安装」
                if (AppUpdateInstaller.canInstallPackages(appContext)) {
                    launchInstaller(appContext, apkFile)
                }
            } else {
                // 后台下载且用户正在应用内记账：弹底部提示条一键安装
                _readySnackbarEvents.tryEmit(release)
            }
        } else {
            // 应用已退到后台：发通知栏提醒，点击直达安装
            postUpdateNotification(
                title = "清记 ${release.displayTag} 已下载完成",
                content = "点击立即安装新版本",
                apkPath = apkFile.absolutePath
            )
        }
    }

    private fun fetchLatestRelease(includePreRelease: Boolean): Result<ReleaseInfo?> = runCatching {
        val url = if (includePreRelease) {
            AppUpdateConfig.RELEASES_LIST_API_URL
        } else {
            AppUpdateConfig.LATEST_RELEASE_API_URL
        }
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", userAgent(currentVersionName()))
            .get()
            .build()

        apiClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (response.code == 404) {
                // 尚无正式 Release（例如只有 pre-release 时 /releases/latest 返回 404）
                return@runCatching null
            }
            if (response.code == 403 && response.header("X-RateLimit-Remaining") == "0") {
                throw IOException("GitHub API 请求达到频率上限，请稍后再试或通过浏览器查看")
            }
            if (!response.isSuccessful) {
                throw IOException("GitHub 返回异常状态码（HTTP ${response.code}）")
            }
            if (includePreRelease) {
                GitHubReleaseParser.parseLatestFromList(rawBody, includePreRelease = true)
            } else {
                GitHubReleaseParser.parseSingleRelease(rawBody)
            }
        }
    }

    private fun currentRelease(): ReleaseInfo? = when (val s = _state.value) {
        is AppUpdateUiState.Available -> s.release
        is AppUpdateUiState.Downloading -> s.release
        is AppUpdateUiState.ReadyToInstall -> s.release
        is AppUpdateUiState.Error -> s.release
        else -> null
    }

    private fun updatesDir(): File {
        val dir = File(appContext.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun safeApkFileName(release: ReleaseInfo): String {
        val raw = release.apkFileName?.takeIf { it.isNotBlank() }
            ?: "LedgerPulse-${release.displayTag}-release.apk"
        val sanitized = raw.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return if (sanitized.endsWith(".apk", ignoreCase = true)) sanitized else "$sanitized.apk"
    }

    private fun findValidCachedApk(release: ReleaseInfo): File? {
        val file = File(updatesDir(), safeApkFileName(release))
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        if (release.apkSizeBytes > 0L && file.length() != release.apkSizeBytes) return null
        return file
    }

    private fun cleanupStaleFiles(keepFileName: String?) {
        val dir = updatesDir()
        val files = dir.listFiles() ?: return
        val currentVersion = currentVersionName()
        for (file in files) {
            if (!file.isFile) continue
            if (keepFileName != null && file.name == keepFileName) continue
            if (file.name.endsWith(".part")) {
                file.delete()
                continue
            }
            // 删除不属于更新版本的旧包（例如已升级完成的当前版本 APK 或更早缓存）
            val ageMillis = System.currentTimeMillis() - file.lastModified()
            val matchesInstalled = currentVersion.isNotBlank() && file.name.contains(currentVersion, ignoreCase = true)
            if (matchesInstalled || ageMillis > 7L * 24L * 60L * 60L * 1000L || keepFileName != null) {
                file.delete()
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                UPDATE_CHANNEL_ID,
                "应用版本更新",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "后台下载新版本安装包完成后的安装提醒"
            }
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun postUpdateNotification(title: String, content: String, apkPath: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val intent = openUpdateIntentFactory(apkPath)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            UPDATE_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        NotificationManagerCompat.from(appContext).notify(UPDATE_NOTIFICATION_ID, notification)
    }

    private fun userAgent(version: String): String =
        "LedgerPulse-Android/${version.ifBlank { "1.0" }}"

    private fun mapNetworkError(error: Throwable): String = when (error) {
        is UnknownHostException -> "无法连接 GitHub，请检查网络或代理设置"
        is SocketTimeoutException -> "连接 GitHub 超时，请重试或通过浏览器下载"
        is IOException -> error.message?.takeIf { it.isNotBlank() } ?: "网络传输中断，请重试"
        else -> error.message?.takeIf { it.isNotBlank() } ?: "检查更新失败，请稍后重试"
    }

    sealed interface InstallTriggerOutcome {
        data object InstallerLaunched : InstallTriggerOutcome
        data object PermissionRequested : InstallTriggerOutcome
        data object FileMissing : InstallTriggerOutcome
        data class Failed(val reason: String) : InstallTriggerOutcome
    }

    companion object {
        private const val UPDATE_CHANNEL_ID = "ledger_app_update"
        private const val UPDATE_NOTIFICATION_ID = 50_001
    }
}
