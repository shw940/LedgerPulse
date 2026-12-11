package com.solstice.ledger.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.AiSettings
import com.solstice.ledger.domain.model.AppThemePalette
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.MemoryType
import com.solstice.ledger.domain.model.UserMemory
import com.solstice.ledger.domain.update.AppUpdateUiState
import com.solstice.ledger.domain.update.AppVersionComparator
import com.solstice.ledger.domain.update.ReleaseInfo
import com.solstice.ledger.service.KeepAliveService
import kotlin.math.roundToInt
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.service.PermissionStatus
import com.solstice.ledger.ui.components.PermissionChecklistGroup
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.previewSwatchFor
import kotlinx.coroutines.launch

/** 设置内部的二级页（状态导航，不进 NavHost） */
enum class SettingsPage(val title: String) {
    HOME("设置"),
    AUTO_CAPTURE("自动记账"),
    MONITORED_APPS("监听应用"),
    AI_MODEL("AI 模型"),
    MEMORY("记账记忆"),
    APPEARANCE("外观"),
    ABOUT("关于");

    val parent: SettingsPage
        get() = when (this) {
            MONITORED_APPS -> AUTO_CAPTURE
            else -> HOME
        }
}

/**
 * 设置：首页为入口列表（右侧摘要），点击进入各二级页。
 * 二级页前进/后退使用共享轴 X 转场，系统返回键回到入口列表。
 * SnackbarHost 挂在最外层 Scaffold，二级页滚动或切换都不会把提示带走。
 */
@Composable
fun SettingsScreen(
    settings: AiSettings,
    permissionStatus: PermissionStatus,
    memories: List<UserMemory>,
    onDeleteMemory: suspend (Long) -> Unit,
    onClearMemories: suspend () -> Unit,
    onRefreshPermissions: () -> Unit,
    onOpenPermissionSheet: () -> Unit,
    onUpdateSettings: ((AiSettings) -> AiSettings) -> Unit,
    onFetchModels: suspend (AiEndpointConfig) -> Result<List<String>>,
    onTestMultimodalConnection: suspend (AiEndpointConfig) -> Result<String>,
    modifier: Modifier = Modifier,
    expenses: List<Expense> = emptyList(),
    onOpenBatchImport: () -> Unit = {},
    updateState: AppUpdateUiState = AppUpdateUiState.Idle,
    badgeRelease: ReleaseInfo? = null,
    onCheckUpdate: () -> Unit = {},
    onOpenUpdateSheet: () -> Unit = {},
    onTogglePreRelease: (Boolean) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var page by rememberSaveable { mutableStateOf(SettingsPage.HOME) }
    val slideDistance = with(LocalDensity.current) { SharedAxisSlide.roundToPx() }

    val showNotice: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }
    val goBack = { page = page.parent }

    BackHandler(enabled = page != SettingsPage.HOME, onBack = goBack)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        AnimatedContent(
            targetState = page,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            transitionSpec = {
                sharedAxisX(forward = targetState.ordinal > initialState.ordinal, slideDistance = slideDistance)
            },
            label = "settings_page"
        ) { target ->
            when (target) {
                SettingsPage.HOME -> SettingsHome(
                    settings = settings,
                    permissionStatus = permissionStatus,
                    memoryCount = memories.size,
                    updateState = updateState,
                    badgeRelease = badgeRelease,
                    onOpenPermissionSheet = onOpenPermissionSheet,
                    onOpenBatchImport = onOpenBatchImport,
                    onNavigate = { page = it }
                )

                SettingsPage.AUTO_CAPTURE -> SettingsPageScaffold(title = target.title, onBack = goBack) {
                    autoCapturePageContent(
                        settings = settings,
                        permissionStatus = permissionStatus,
                        onRefreshPermissions = onRefreshPermissions,
                        onOpenPermissionSheet = onOpenPermissionSheet,
                        onOpenMonitoredApps = { page = SettingsPage.MONITORED_APPS },
                        onUpdateSettings = onUpdateSettings,
                        onNotice = showNotice
                    )
                }

                SettingsPage.MONITORED_APPS -> {
                    val appsState = rememberMonitoredAppsState()
                    SettingsPageScaffold(
                        title = target.title,
                        onBack = goBack,
                        itemSpacing = 0.dp
                    ) {
                        monitoredAppsContent(
                            state = appsState,
                            selected = settings.monitoredPackages,
                            onTogglePackage = { pkg, enabled ->
                                onUpdateSettings { cur ->
                                    val next = if (enabled) cur.monitoredPackages + pkg else cur.monitoredPackages - pkg
                                    cur.copy(monitoredPackages = next)
                                }
                            }
                        )
                    }
                }

                SettingsPage.AI_MODEL -> SettingsPageScaffold(title = target.title, onBack = goBack) {
                    item(key = "model_form") {
                        AiModelConfigForm(
                            settings = settings,
                            onUpdateSettings = onUpdateSettings,
                            onFetchModels = onFetchModels,
                            onTestMultimodalConnection = onTestMultimodalConnection,
                            onNotice = showNotice
                        )
                    }
                }

                SettingsPage.MEMORY -> MemoryPage(
                    memories = memories,
                    onBack = goBack,
                    onDeleteMemory = { id -> scope.launch { onDeleteMemory(id) } },
                    onClearMemories = {
                        scope.launch {
                            onClearMemories()
                            showNotice("已清空记账记忆")
                        }
                    }
                )

                SettingsPage.APPEARANCE -> SettingsPageScaffold(title = target.title, onBack = goBack) {
                    item(key = "palettes") {
                        ThemePaletteGroup(
                            selected = settings.themePalette,
                            onSelect = { palette -> onUpdateSettings { it.copy(themePalette = palette) } }
                        )
                    }
                }

                SettingsPage.ABOUT -> SettingsPageScaffold(title = target.title, onBack = goBack) {
                    aboutPageContent(
                        expenses = expenses,
                        includePreRelease = settings.includePreReleaseUpdates,
                        updateState = updateState,
                        badgeRelease = badgeRelease,
                        onCheckUpdate = onCheckUpdate,
                        onOpenUpdateSheet = onOpenUpdateSheet,
                        onTogglePreRelease = onTogglePreRelease
                    )
                }
            }
        }
    }
}

/** 共享轴 X：前进时新页从右侧滑入、旧页向左淡出；后退反之。设置二级页与首次引导共用。 */
internal fun sharedAxisX(forward: Boolean, slideDistance: Int): ContentTransform {
    val direction = if (forward) 1 else -1
    return (
        slideInHorizontally(LedgerMotion.enterSpec()) { slideDistance * direction } +
            fadeIn(LedgerMotion.enterSpec())
        ) togetherWith (
        slideOutHorizontally(LedgerMotion.enterSpec()) { -slideDistance * direction } +
            fadeOut(LedgerMotion.exitSpec())
        )
}

internal val SharedAxisSlide = 30.dp

// ---------------------------------------------------------------------------------------------
// 页面骨架
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScaffold(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    itemSpacing: Dp = 16.dp,
    content: LazyListScope.() -> Unit
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(itemSpacing),
            content = content
        )
    }
}

@Composable
internal fun SettingsSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun GroupDivider(startIndent: Dp = 16.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent, end = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
private fun SettingsGroup(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column { content() }
    }
}

// ---------------------------------------------------------------------------------------------
// 入口列表
// ---------------------------------------------------------------------------------------------

@Composable
private fun SettingsHome(
    settings: AiSettings,
    permissionStatus: PermissionStatus,
    memoryCount: Int,
    updateState: AppUpdateUiState,
    badgeRelease: ReleaseInfo?,
    onOpenPermissionSheet: () -> Unit,
    onOpenBatchImport: () -> Unit,
    onNavigate: (SettingsPage) -> Unit
) {
    val context = LocalContext.current
    val versionName = remember { readVersionName(context) }
    val needsCorePermission = settings.listenerEnabled && !permissionStatus.isCoreReady
    val needsMonitoredApps = settings.listenerEnabled && permissionStatus.isCoreReady && settings.monitoredPackages.isEmpty()
    val bannerKind = when {
        needsCorePermission -> SettingsHomeBanner.PERMISSION
        needsMonitoredApps -> SettingsHomeBanner.MONITORED_APPS
        else -> null
    }
    var lastBanner by remember { mutableStateOf(SettingsHomeBanner.PERMISSION) }
    SideEffect {
        if (bannerKind != null) lastBanner = bannerKind
    }

    val aboutSummary: String
    val aboutSummaryKey: String
    when {
        updateState is AppUpdateUiState.Downloading -> {
            val pct = updateState.progressFraction?.let { "${(it * 100f).roundToInt()}%" } ?: "…"
            aboutSummary = "下载中 $pct"
            aboutSummaryKey = "downloading"
        }
        updateState is AppUpdateUiState.ReadyToInstall -> {
            aboutSummary = "待安装 ${updateState.release.displayTag}"
            aboutSummaryKey = "ready"
        }
        badgeRelease != null -> {
            aboutSummary = "发现 ${badgeRelease.displayTag}"
            aboutSummaryKey = "available"
        }
        else -> {
            aboutSummary = versionName
            aboutSummaryKey = "version"
        }
    }

    val autoSummary = when {
        !settings.listenerEnabled -> "未开启"
        !permissionStatus.isCoreReady -> "缺 ${permissionStatus.missingCount} 项权限"
        settings.monitoredPackages.isEmpty() -> "未选应用"
        permissionStatus.missingCount > 0 -> "缺 ${permissionStatus.missingCount} 项权限"
        else -> "已开启 · ${settings.monitoredPackages.size} 个应用"
    }

    SettingsPageScaffold(title = SettingsPage.HOME.title, onBack = null, itemSpacing = 0.dp) {
        item(key = "permission_banner") {
            AnimatedVisibility(
                visible = bannerKind != null,
                enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.enterSpec()),
                exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.exitSpec())
            ) {
                AnimatedContent(
                    targetState = lastBanner,
                    transitionSpec = {
                        fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                            fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
                    },
                    label = "settings_home_banner",
                    modifier = Modifier.padding(bottom = 16.dp)
                ) { kind ->
                    when (kind) {
                        SettingsHomeBanner.PERMISSION -> AlertBanner(
                            message = "未开启通知使用权，无法自动记账",
                            actionLabel = "去开启",
                            onAction = onOpenPermissionSheet
                        )
                        SettingsHomeBanner.MONITORED_APPS -> AlertBanner(
                            message = "还没选择要监听的应用，无法自动记账",
                            actionLabel = "去选择",
                            onAction = { onNavigate(SettingsPage.MONITORED_APPS) }
                        )
                    }
                }
            }
        }

        item(key = "group_capture") {
            SettingsGroup {
                SettingsEntry(
                    icon = Icons.Rounded.NotificationsActive,
                    title = SettingsPage.AUTO_CAPTURE.title,
                    summary = autoSummary,
                    isAlert = needsCorePermission || needsMonitoredApps,
                    onClick = { onNavigate(SettingsPage.AUTO_CAPTURE) }
                )
                GroupDivider(startIndent = EntryDividerIndent)
                SettingsEntry(
                    icon = Icons.Rounded.AutoAwesome,
                    title = SettingsPage.AI_MODEL.title,
                    summary = aiModelSummary(settings),
                    onClick = { onNavigate(SettingsPage.AI_MODEL) }
                )
                GroupDivider(startIndent = EntryDividerIndent)
                SettingsEntry(
                    icon = Icons.Rounded.AutoStories,
                    title = SettingsPage.MEMORY.title,
                    summary = if (memoryCount == 0) "暂无" else "$memoryCount 条",
                    onClick = { onNavigate(SettingsPage.MEMORY) }
                )
                GroupDivider(startIndent = EntryDividerIndent)
                SettingsEntry(
                    icon = Icons.Rounded.UploadFile,
                    title = "批量导入",
                    summary = "图片 · CSV · Excel · PDF",
                    onClick = onOpenBatchImport
                )
            }
        }

        item(key = "group_app") {
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                SettingsEntry(
                    icon = Icons.Rounded.Palette,
                    title = SettingsPage.APPEARANCE.title,
                    summary = settings.themePalette.label,
                    onClick = { onNavigate(SettingsPage.APPEARANCE) }
                )
                GroupDivider(startIndent = EntryDividerIndent)
                SettingsEntry(
                    icon = Icons.Rounded.Info,
                    title = SettingsPage.ABOUT.title,
                    summary = aboutSummary,
                    summaryKey = aboutSummaryKey,
                    isHighlight = aboutSummaryKey != "version",
                    onClick = { onNavigate(SettingsPage.ABOUT) }
                )
            }
        }
    }
}

private val EntryDividerIndent = 56.dp

private enum class SettingsHomeBanner {
    PERMISSION,
    MONITORED_APPS
}

@Composable
private fun AlertBanner(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onAction,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer)
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun SettingsEntry(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
    isAlert: Boolean = false,
    isHighlight: Boolean = false,
    summaryKey: Any = summary
) {
    val summaryColor by animateColorAsState(
        targetValue = when {
            isAlert -> MaterialTheme.colorScheme.error
            isHighlight -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
        label = "entry_summary_color"
    )
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        headlineContent = { Text(title) },
        trailingContent = {
            AnimatedContent(
                targetState = summaryKey to summary,
                contentKey = { it.first },
                transitionSpec = {
                    fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                        fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
                },
                contentAlignment = Alignment.CenterEnd,
                label = "entry_summary"
            ) { (_, text) ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = summaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp)
                )
            }
        }
    )
}

private fun readVersionName(context: Context): String = runCatching {
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    info.versionName
}.getOrNull().orEmpty()

// ---------------------------------------------------------------------------------------------
// 自动记账
// ---------------------------------------------------------------------------------------------

private fun LazyListScope.autoCapturePageContent(
    settings: AiSettings,
    permissionStatus: PermissionStatus,
    onRefreshPermissions: () -> Unit,
    onOpenPermissionSheet: () -> Unit,
    onOpenMonitoredApps: () -> Unit,
    onUpdateSettings: ((AiSettings) -> AiSettings) -> Unit,
    onNotice: (String) -> Unit
) {
    item(key = "permissions") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("系统权限")
            AutoCapturePermissionGroup(
                permissionStatus = permissionStatus,
                onRefreshPermissions = onRefreshPermissions,
                onOpenPermissionSheet = onOpenPermissionSheet
            )
        }
    }
    item(key = "switches") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsSectionLabel("监听")
            AutoCaptureSwitches(
                settings = settings,
                permissionStatus = permissionStatus,
                onOpenPermissionSheet = onOpenPermissionSheet,
                onOpenMonitoredApps = onOpenMonitoredApps,
                onUpdateSettings = onUpdateSettings,
                onNotice = onNotice
            )
        }
    }
}

/**
 * 自动记账权限清单（设置页与首次引导共用）：
 * 通知使用权未开启时打开权限抽屉（含 Android 13+ 受限设置说明），已开启时直达系统页。
 */
@Composable
internal fun AutoCapturePermissionGroup(
    permissionStatus: PermissionStatus,
    onRefreshPermissions: () -> Unit,
    onOpenPermissionSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    PermissionChecklistGroup(
        status = permissionStatus,
        onRefreshPermissions = onRefreshPermissions,
        modifier = modifier,
        onListenerAction = {
            if (permissionStatus.notificationListenerGranted) {
                NotificationPermissionHelper.openListenerSettings(context)
            } else {
                onOpenPermissionSheet()
            }
        }
    )
}

@Composable
private fun AutoCaptureSwitches(
    settings: AiSettings,
    permissionStatus: PermissionStatus,
    onOpenPermissionSheet: () -> Unit,
    onOpenMonitoredApps: () -> Unit,
    onUpdateSettings: ((AiSettings) -> AiSettings) -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val smsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onUpdateSettings { it.copy(smsDirectListenEnabled = granted) }
        if (!granted) onNotice("未授予短信权限，可在系统应用信息中开启")
    }

    SettingsGroup {
        SwitchRow(
            title = "自动监听记账",
            supporting = "收到支付通知时自动记一笔",
            checked = settings.listenerEnabled,
            onCheckedChange = { enabled ->
                onUpdateSettings { it.copy(listenerEnabled = enabled) }
                if (enabled && !permissionStatus.notificationListenerGranted) onOpenPermissionSheet()
            }
        )
        GroupDivider()
        val monitoredCount = settings.monitoredPackages.size
        val emptyAlert = settings.listenerEnabled && monitoredCount == 0
        ListItem(
            modifier = Modifier.clickable(onClick = onOpenMonitoredApps),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text("监听应用") },
            supportingContent = { Text("仅处理勾选应用发来的付款通知") },
            trailingContent = {
                Text(
                    text = if (monitoredCount == 0) "未选应用" else "已选 $monitoredCount 个",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (emptyAlert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        )
        GroupDivider()
        SwitchRow(
            title = "前台保活",
            supporting = "常驻一条静音通知，减少漏记",
            checked = settings.keepAliveEnabled,
            onCheckedChange = { enabled ->
                onUpdateSettings { it.copy(keepAliveEnabled = enabled) }
                if (enabled) KeepAliveService.start(context) else KeepAliveService.stop(context)
            }
        )
        GroupDivider()
        SwitchRow(
            title = "银行短信直收",
            supporting = "补收被系统折叠的银行短信，验证码在本机过滤",
            checked = settings.smsDirectListenEnabled,
            onCheckedChange = { enabled ->
                when {
                    !enabled -> onUpdateSettings { it.copy(smsDirectListenEnabled = false) }
                    NotificationPermissionHelper.isReceiveSmsGranted(context) ->
                        onUpdateSettings { it.copy(smsDirectListenEnabled = true) }
                    else -> smsPermLauncher.launch(Manifest.permission.RECEIVE_SMS)
                }
            }
        )
    }
}

/** 整行可点的开关行（toggleable + Role.Switch，Switch 本身不再单独接收点击） */
@Composable
private fun SwitchRow(
    title: String,
    supporting: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ListItem(
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = onCheckedChange
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) }
    )
}

// ---------------------------------------------------------------------------------------------
// 记账记忆
// ---------------------------------------------------------------------------------------------

@Composable
private fun MemoryPage(
    memories: List<UserMemory>,
    onBack: () -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onClearMemories: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    val grouped = remember(memories) {
        MemoryType.entries.mapNotNull { type ->
            val list = memories.filter { it.type == type }
            if (list.isEmpty()) null else type to list
        }
    }
    val large = MaterialTheme.shapes.large
    val zero = CornerSize(0.dp)

    SettingsPageScaffold(
        title = SettingsPage.MEMORY.title,
        onBack = onBack,
        itemSpacing = 0.dp,
        actions = {
            AnimatedVisibility(
                visible = memories.isNotEmpty(),
                enter = fadeIn(LedgerMotion.fadeSpec()),
                exit = fadeOut(LedgerMotion.fadeSpec())
            ) {
                TextButton(onClick = { confirmClear = true }) { Text("清空") }
            }
        }
    ) {
        if (memories.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = "修改分类、合并账单或填写银行卡尾号时会自动记住，下次识别更准。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .animateItem()
                        .padding(horizontal = 4.dp, vertical = 24.dp)
                )
            }
        }
        grouped.forEachIndexed { groupIndex, (type, list) ->
            item(key = "header_${type.name}") {
                SettingsSectionLabel(
                    text = type.label,
                    modifier = Modifier
                        .animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(),
                            placementSpec = LedgerMotion.itemPlacement,
                            fadeOutSpec = LedgerMotion.fadeSpec()
                        )
                        .padding(top = if (groupIndex == 0) 0.dp else 16.dp, bottom = 8.dp)
                )
            }
            itemsIndexed(list, key = { _, mem -> mem.id }) { index, mem ->
                val shape = when {
                    list.size == 1 -> large
                    index == 0 -> large.copy(bottomStart = zero, bottomEnd = zero)
                    index == list.lastIndex -> large.copy(topStart = zero, topEnd = zero)
                    else -> RectangleShape
                }
                Surface(
                    shape = shape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(),
                            placementSpec = LedgerMotion.itemPlacement,
                            fadeOutSpec = LedgerMotion.fadeSpec()
                        )
                ) {
                    Column {
                        MemoryRow(memory = mem, onDelete = { onDeleteMemory(mem.id) })
                        if (index < list.lastIndex) GroupDivider()
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部记账记忆？") },
            text = { Text("清空后识别会回到默认规则，无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearMemories()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MemoryRow(memory: UserMemory, onDelete: () -> Unit) {
    val target = when (memory.type) {
        MemoryType.MERCHANT_CATEGORY ->
            if (memory.valueSecondary.isNotBlank()) "${memory.valuePrimary} / ${memory.valueSecondary}" else memory.valuePrimary
        MemoryType.MERCHANT_ALIAS -> "→ ${memory.valuePrimary}"
        MemoryType.OWN_CARD_LAST4 -> memory.valuePrimary
    }
    val title = if (memory.type == MemoryType.OWN_CARD_LAST4) "尾号 ${memory.matchKey}" else memory.matchKey
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                text = "$target · 用过 ${memory.hitCount} 次",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}

// ---------------------------------------------------------------------------------------------
// 外观
// ---------------------------------------------------------------------------------------------

@Composable
private fun ThemePaletteGroup(
    selected: AppThemePalette,
    onSelect: (AppThemePalette) -> Unit
) {
    val palettes = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AppThemePalette.entries
        } else {
            AppThemePalette.entries.filter { it != AppThemePalette.DYNAMIC }
        }
    }
    SettingsGroup {
        palettes.forEachIndexed { idx, palette ->
            ThemePaletteRow(
                palette = palette,
                selected = selected == palette,
                onClick = { onSelect(palette) }
            )
            if (idx < palettes.lastIndex) GroupDivider(startIndent = 66.dp)
        }
    }
}

@Composable
private fun ThemePaletteRow(
    palette: AppThemePalette,
    selected: Boolean,
    onClick: () -> Unit
) {
    val swatch = previewSwatchFor(palette)
    val ringColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "palette_ring"
    )
    val headlineColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "palette_headline"
    )
    ListItem(
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .border(width = 2.dp, color = ringColor, shape = CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                ) {
                    // 上半圆：主色；左下：画布底色；右下：点缀色
                    drawArc(swatch.primary, 180f, 180f, useCenter = true, topLeft = Offset.Zero, size = Size(size.width, size.height))
                    drawArc(swatch.surface, 90f, 90f, useCenter = true, topLeft = Offset.Zero, size = Size(size.width, size.height))
                    drawArc(swatch.tertiary, 0f, 90f, useCenter = true, topLeft = Offset.Zero, size = Size(size.width, size.height))
                }
            }
        },
        headlineContent = { Text(palette.label, color = headlineColor) },
        supportingContent = { Text(palette.subtitle) },
        trailingContent = {
            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                AnimatedVisibility(
                    visible = selected,
                    enter = fadeIn(LedgerMotion.fadeSpec()) + scaleIn(LedgerMotion.enterSpec(LedgerMotion.SHORT), initialScale = 0.6f),
                    exit = fadeOut(LedgerMotion.fadeSpec()) + scaleOut(LedgerMotion.exitSpec(), targetScale = 0.6f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "已选中",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    )
}

// ---------------------------------------------------------------------------------------------
// 关于
// ---------------------------------------------------------------------------------------------

private fun LazyListScope.aboutPageContent(
    expenses: List<Expense>,
    includePreRelease: Boolean,
    updateState: AppUpdateUiState,
    badgeRelease: ReleaseInfo?,
    onCheckUpdate: () -> Unit,
    onOpenUpdateSheet: () -> Unit,
    onTogglePreRelease: (Boolean) -> Unit
) {
    item(key = "about_header") {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("清记", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "账单只存在本机，无需账号。识别时仅把相关通知或图片发给你配置的模型。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    item(key = "about_update") {
        val context = LocalContext.current
        val versionName = remember { readVersionName(context) }
        val displayVersion = remember(versionName) {
            AppVersionComparator.normalizeTag(versionName).ifBlank { versionName }
        }
        val isChecking = updateState is AppUpdateUiState.Checking && updateState.manual

        SettingsGroup {
            AboutRow(title = "当前版本", value = displayVersion)
            GroupDivider()
            ListItem(
                modifier = Modifier.clickable(enabled = !isChecking) {
                    when (updateState) {
                        is AppUpdateUiState.Available,
                        is AppUpdateUiState.Downloading,
                        is AppUpdateUiState.ReadyToInstall -> onOpenUpdateSheet()
                        is AppUpdateUiState.Error -> {
                            if (updateState.release != null) onOpenUpdateSheet() else onCheckUpdate()
                        }
                        else -> onCheckUpdate()
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text("检查更新") },
                trailingContent = {
                    when {
                        isChecking -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "检查中…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        updateState is AppUpdateUiState.Downloading -> {
                            val pct = updateState.progressFraction?.let { "${(it * 100f).roundToInt()}%" } ?: "…"
                            Text(
                                text = "下载中 $pct",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        updateState is AppUpdateUiState.ReadyToInstall -> {
                            Text(
                                text = "安装 ${updateState.release.displayTag}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        updateState is AppUpdateUiState.Available -> {
                            Text(
                                text = "发现 ${updateState.release.displayTag}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        badgeRelease != null -> {
                            Text(
                                text = "发现 ${badgeRelease.displayTag}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        updateState is AppUpdateUiState.UpToDate -> {
                            Text(
                                text = "已是最新版本",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        updateState is AppUpdateUiState.Error -> {
                            Text(
                                text = "检查失败，点击重试",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        else -> {
                            Text(
                                text = "GitHub Releases",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
            GroupDivider()
            ListItem(
                modifier = Modifier.toggleable(
                    value = includePreRelease,
                    role = Role.Switch,
                    onValueChange = onTogglePreRelease
                ),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text("接收测试版") },
                supportingContent = { Text("包含 GitHub Pre-release 尝鲜版本") },
                trailingContent = {
                    Switch(
                        checked = includePreRelease,
                        onCheckedChange = null
                    )
                }
            )
        }
    }
    item(key = "about_stats") {
        val recordedDays = remember(expenses) {
            expenses.map { LedgerTimeFormatters.toLocalDate(it.occurredAt) }.distinct().size
        }
        SettingsGroup {
            AboutRow(title = "记账天数", value = "$recordedDays 天")
            GroupDivider()
            AboutRow(title = "累计笔数", value = "${expenses.size} 笔")
        }
    }
}

@Composable
private fun AboutRow(title: String, value: String) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        trailingContent = {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}
