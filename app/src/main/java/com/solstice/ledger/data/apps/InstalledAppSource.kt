package com.solstice.ledger.data.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.solstice.ledger.data.repository.SettingsRepository
import com.solstice.ledger.domain.capture.InstalledApp
import com.solstice.ledger.domain.capture.MonitoredAppArranger

/**
 * 本机可启动桌面应用查询与白名单卸载清理。
 * 通过 Manifest <queries> 查询 MAIN/LAUNCHER 入口，不申请 QUERY_ALL_PACKAGES；
 * 在 MIUI / 澎湃 OS 上检测自定义读取应用列表权限，未授予时跳过卸载清理防止误删。
 */
class InstalledAppSource(context: Context) {

    private val appContext = context.applicationContext

    /** 读取本机所有带桌面图标的应用（不含清记自身），应在 IO 线程调用 */
    fun loadLaunchableApps(): List<InstalledApp> {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolved
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != appContext.packageName }
            .map { info ->
                InstalledApp(
                    packageName = info.packageName,
                    label = pm.getApplicationLabel(info).toString()
                )
            }
    }

    /** 系统定义了 MIUI「获取应用列表」权限且尚未授予时返回 true */
    fun needsMiuiAppListPermission(): Boolean {
        val supported = try {
            val info = appContext.packageManager.getPermissionInfo(MIUI_GET_INSTALLED_APPS_PERMISSION, 0)
            info.packageName == MIUI_SECURITY_PACKAGE
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        if (!supported) return false
        return ContextCompat.checkSelfPermission(
            appContext,
            MIUI_GET_INSTALLED_APPS_PERMISSION
        ) != PackageManager.PERMISSION_GRANTED
    }

    /** 将白名单中已卸载的包名自动移除；权限缺失或未读取到任何应用时跳过，防止误清 */
    fun pruneUninstalled(
        settingsRepository: SettingsRepository,
        installedApps: List<InstalledApp>? = null
    ) {
        if (settingsRepository.current.monitoredPackages.isEmpty()) return
        if (needsMiuiAppListPermission()) return
        val apps = installedApps ?: loadLaunchableApps()
        if (apps.isEmpty()) return
        val installedPackages = apps.mapTo(HashSet(apps.size)) { it.packageName }
        val current = settingsRepository.current.monitoredPackages
        val pruned = MonitoredAppArranger.prune(current, installedPackages)
        if (pruned.size != current.size) {
            settingsRepository.update { cur ->
                cur.copy(monitoredPackages = MonitoredAppArranger.prune(cur.monitoredPackages, installedPackages))
            }
        }
    }

    companion object {
        const val MIUI_GET_INSTALLED_APPS_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"
        private const val MIUI_SECURITY_PACKAGE = "com.lbe.security.miui"
    }
}
