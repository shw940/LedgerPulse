package com.solstice.ledger.core.design

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.service.PermissionStatus

/**
 * 标准 MD3 自动记账权限清单引导抽屉：
 * 1. 先说明本地隐私边界，再由用户按需前往系统开启；
 * 2. 集中展示通知使用权（必需）、提醒通知（建议）、后台无限制（建议），切回前台自动打勾；
 * 3. Android 13+ 缺少通知使用权时提示「允许受限设置」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionChecklistSheet(
    status: PermissionStatus,
    onRefreshPermissions: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "自动记账权限",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "只读取支付类通知，账单只存在本机。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            PermissionChecklistGroup(
                status = status,
                onRefreshPermissions = onRefreshPermissions
            )

            // Android 13+ 侧载受限设置提示（仅缺少通知使用权时显示）
            AnimatedVisibility(
                visible = !status.notificationListenerGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.enterSpec()),
                exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.exitSpec())
            ) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "开关是灰色的？",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "在「应用信息 → 右上角 ⋮ → 允许受限设置」解锁后再开启。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = { NotificationPermissionHelper.openAppDetailsSettings(context) }) {
                                Text("打开应用信息")
                            }
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = status.isCoreReady,
                modifier = Modifier.padding(top = 16.dp),
                transitionSpec = {
                    fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                        fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
                },
                label = "permission_sheet_actions"
            ) { isCoreReady ->
                val buttonModifier = Modifier.fillMaxWidth().height(48.dp)
                if (isCoreReady) {
                    Button(onClick = onDismiss, modifier = buttonModifier) {
                        Text("完成")
                    }
                } else {
                    TextButton(onClick = onDismiss, modifier = buttonModifier) {
                        Text("稍后开启")
                    }
                }
            }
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

/**
 * 权限清单分组（抽屉、设置「自动记账」页、首次引导共用同一份实现）。
 * @param onListenerAction 通知使用权行的点击行为；默认直达系统通知使用权设置。
 */
@Composable
fun PermissionChecklistGroup(
    status: PermissionStatus,
    onRefreshPermissions: () -> Unit,
    modifier: Modifier = Modifier,
    onListenerAction: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var askedPostNotifOnce by rememberSaveable { mutableStateOf(false) }
    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // 连续拒绝后系统不再弹窗，下一次点击直达应用信息页
        askedPostNotifOnce = true
        onRefreshPermissions()
    }
    val showPostNotifRow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU || !status.postNotificationsGranted

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.animateContentSize(LedgerMotion.sizeChange)) {
            PermissionChecklistRow(
                icon = Icons.Rounded.NotificationsOff,
                title = "通知使用权",
                supporting = "必需 · 读取支付通知自动记账",
                granted = status.notificationListenerGranted,
                required = true,
                onAction = onListenerAction ?: { NotificationPermissionHelper.openListenerSettings(context) }
            )

            if (showPostNotifRow) {
                PermissionGroupDivider()
                PermissionChecklistRow(
                    icon = Icons.Rounded.NotificationsNone,
                    title = "提醒通知",
                    supporting = "建议 · 识别失败时提醒你",
                    granted = status.postNotificationsGranted,
                    required = false,
                    onAction = {
                        if (!status.postNotificationsGranted &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !askedPostNotifOnce
                        ) {
                            postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            NotificationPermissionHelper.openAppDetailsSettings(context)
                        }
                    }
                )
            }

            PermissionGroupDivider()
            PermissionChecklistRow(
                icon = Icons.Rounded.BatteryChargingFull,
                title = "后台无限制",
                supporting = "建议 · 减少后台被系统清理",
                granted = status.batteryOptimizationIgnored,
                required = false,
                onAction = { NotificationPermissionHelper.openBatteryOptimizationSettings(context) }
            )
        }
    }
}

@Composable
private fun PermissionGroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

/**
 * 单条权限行：
 * - 已开启：图标 Crossfade 为勾选，标题与说明收轻，右侧仅低调「已开启」；
 * - 未开启：必需项用主按钮、建议项用色调按钮「去开启」，整行可点。
 */
@Composable
fun PermissionChecklistRow(
    icon: ImageVector,
    title: String,
    supporting: String?,
    granted: Boolean,
    required: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val headlineColor by animateColorAsState(
        targetValue = if (granted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        animationSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
        label = "permission_headline"
    )
    ListItem(
        modifier = modifier.clickable(onClick = onAction),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Crossfade(
                targetState = granted,
                animationSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                label = "permission_icon"
            ) { isGranted ->
                Icon(
                    imageVector = if (isGranted) Icons.Rounded.CheckCircle else icon,
                    contentDescription = null,
                    tint = when {
                        isGranted -> MaterialTheme.colorScheme.primary
                        required -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        },
        headlineContent = { Text(title, color = headlineColor) },
        supportingContent = if (!granted && supporting != null) {
            {
                Text(
                    text = supporting,
                    color = if (required) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else null,
        trailingContent = {
            PermissionStateTrailing(
                granted = granted,
                onAction = onAction,
                emphasized = required
            )
        }
    )
}

/**
 * 统一的权限行右侧状态控件（状态切换时淡入淡出）：
 * - 已开启：低调的「已开启」文字；
 * - 未开启：「去开启」按钮（emphasized = 主按钮，否则色调按钮）。
 */
@Composable
fun PermissionStateTrailing(
    granted: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    AnimatedContent(
        targetState = granted,
        transitionSpec = {
            fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
        },
        contentAlignment = Alignment.CenterEnd,
        modifier = modifier,
        label = "permission_trailing"
    ) { isGranted ->
        if (isGranted) {
            Text(
                text = "已开启",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else if (emphasized) {
            Button(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text("去开启")
            }
        } else {
            FilledTonalButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text("去开启")
            }
        }
    }
}
