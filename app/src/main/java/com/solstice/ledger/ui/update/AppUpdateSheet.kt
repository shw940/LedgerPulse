package com.solstice.ledger.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.solstice.ledger.data.update.AppUpdateInstaller
import com.solstice.ledger.domain.update.AppUpdateConfig
import com.solstice.ledger.domain.update.AppUpdateUiState
import com.solstice.ledger.domain.update.AppVersionComparator
import com.solstice.ledger.domain.update.ChangelogLine
import com.solstice.ledger.domain.update.ReleaseInfo
import com.solstice.ledger.domain.update.ReleaseNotesFormatter
import com.solstice.ledger.domain.update.formatByteSize
import com.solstice.ledger.ui.theme.LedgerMotion
import kotlin.math.roundToInt

/**
 * 正统 MD3 版本更新底部抽屉：
 * - 展示版本跃迁、测试版标记、安装包体积与清洗排版后的更新日志
 * - 原地切换待下载 / 下载进度 / 待安装 / 错误回退状态
 * - 支持后台下载、忽略此版本、重试及浏览器兜底打开
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    state: AppUpdateUiState,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onMinimizeToBackground: () -> Unit,
    onInstallNow: () -> Unit,
    onRetryCheck: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var canInstallPackages by remember { mutableStateOf(AppUpdateInstaller.canInstallPackages(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canInstallPackages = AppUpdateInstaller.canInstallPackages(context)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val release = when (state) {
        is AppUpdateUiState.Available -> state.release
        is AppUpdateUiState.Downloading -> state.release
        is AppUpdateUiState.ReadyToInstall -> state.release
        is AppUpdateUiState.Error -> state.release
        else -> null
    }
    val currentVersion = when (state) {
        is AppUpdateUiState.Available -> state.currentVersion
        is AppUpdateUiState.Downloading -> state.currentVersion
        is AppUpdateUiState.ReadyToInstall -> state.currentVersion
        is AppUpdateUiState.Error -> state.currentVersion
        else -> ""
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (state is AppUpdateUiState.Downloading) {
                onMinimizeToBackground()
            } else {
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            UpdateSheetHeader(
                state = state,
                release = release,
                currentVersion = currentVersion
            )

            if (release != null) {
                ReleaseNotesCard(releaseNotes = release.releaseNotes)
            }

            AnimatedContent(
                targetState = state,
                contentKey = { it::class },
                transitionSpec = {
                    fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) togetherWith
                        fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
                },
                label = "update_sheet_actions"
            ) { target ->
                when (target) {
                    is AppUpdateUiState.Available -> AvailableActions(
                        release = target.release,
                        onStartDownload = onStartDownload,
                        onIgnoreVersion = onIgnoreVersion,
                        onOpenInBrowser = { onOpenInBrowser(target.release.htmlUrl) },
                        onDismiss = onDismiss
                    )

                    is AppUpdateUiState.Downloading -> DownloadingActions(
                        state = target,
                        onMinimizeToBackground = onMinimizeToBackground,
                        onCancelDownload = onCancelDownload
                    )

                    is AppUpdateUiState.ReadyToInstall -> ReadyToInstallActions(
                        canInstallPackages = canInstallPackages,
                        onInstallNow = onInstallNow,
                        onOpenInBrowser = { onOpenInBrowser(target.release.htmlUrl) },
                        onDismiss = onDismiss
                    )

                    is AppUpdateUiState.Error -> ErrorActions(
                        state = target,
                        onRetry = {
                            if (target.release != null) onStartDownload() else onRetryCheck()
                        },
                        onOpenInBrowser = { onOpenInBrowser(target.fallbackUrl.ifBlank { AppUpdateConfig.RELEASES_WEB_URL }) },
                        onDismiss = onDismiss
                    )

                    else -> {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("关闭")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateSheetHeader(
    state: AppUpdateUiState,
    release: ReleaseInfo?,
    currentVersion: String
) {
    val isError = state is AppUpdateUiState.Error
    val isReady = state is AppUpdateUiState.ReadyToInstall
    val iconContainer = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val iconTint = when {
        isError -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val icon = when {
        isError -> Icons.Rounded.ErrorOutline
        isReady -> Icons.Rounded.DownloadDone
        else -> Icons.Rounded.SystemUpdate
    }
    val title = when (state) {
        is AppUpdateUiState.Downloading -> "正在下载新版本"
        is AppUpdateUiState.ReadyToInstall -> "安装包已就绪"
        is AppUpdateUiState.Error -> if (release != null) "下载失败" else "检查更新失败"
        else -> "发现新版本"
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = iconContainer,
            contentColor = iconTint,
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (release?.isPreRelease == true) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    ) {
                        Text(
                            text = "测试版",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (release != null) {
                val fromTag = AppVersionComparator.normalizeTag(currentVersion)
                val versionLine = buildString {
                    if (fromTag.isNotBlank()) {
                        append(fromTag)
                        append(" → ")
                    }
                    append(release.displayTag)
                    if (release.apkSizeBytes > 0L) {
                        append("  ·  ")
                        append(formatByteSize(release.apkSizeBytes))
                    }
                }
                Text(
                    text = versionLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ReleaseNotesCard(releaseNotes: String) {
    val lines = remember(releaseNotes) { ReleaseNotesFormatter.parse(releaseNotes) }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (lines.isEmpty()) {
                Text(
                    text = "优化日常记账体验并修复已知问题。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                lines.forEachIndexed { index, line ->
                    when (line) {
                        is ChangelogLine.Heading -> {
                            if (index > 0) Spacer(Modifier.height(4.dp))
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        is ChangelogLine.Bullet -> {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        is ChangelogLine.Paragraph -> {
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AvailableActions(
    release: ReleaseInfo,
    onStartDownload: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!release.apkDownloadUrl.isNullOrBlank()) {
            Button(
                onClick = onStartDownload,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("立即更新")
            }
        } else {
            Button(
                onClick = onOpenInBrowser,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("前往浏览器查看")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onIgnoreVersion) {
                Text("忽略此版本")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!release.apkDownloadUrl.isNullOrBlank()) {
                    TextButton(onClick = onOpenInBrowser) {
                        Text("浏览器打开")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("稍后再说")
                }
            }
        }
    }
}

@Composable
private fun DownloadingActions(
    state: AppUpdateUiState.Downloading,
    onMinimizeToBackground: () -> Unit,
    onCancelDownload: () -> Unit
) {
    val fraction = state.progressFraction
    val progressLabel = if (fraction != null) {
        "${formatByteSize(state.downloadedBytes)} / ${formatByteSize(state.totalBytes)} · ${(fraction * 100f).roundToInt()}%"
    } else if (state.downloadedBytes > 0L) {
        "已下载 ${formatByteSize(state.downloadedBytes)}"
    } else {
        "正在连接 GitHub…"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "正在下载安装包",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = progressLabel,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (fraction != null) {
            val animatedProgress by animateFloatAsState(
                targetValue = fraction,
                animationSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                label = "update_download_progress"
            )
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                strokeCap = StrokeCap.Round
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                strokeCap = StrokeCap.Round
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onMinimizeToBackground,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {
                Text("后台下载")
            }
            TextButton(
                onClick = onCancelDownload,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("取消")
            }
        }
    }
}

@Composable
private fun ReadyToInstallActions(
    canInstallPackages: Boolean,
    onInstallNow: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!canInstallPackages) {
            Text(
                text = "首次应用内更新需开启「安装未知应用」权限，授权后返回将自动拉起安装。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Button(
            onClick = onInstallNow,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
        ) {
            Icon(Icons.Rounded.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (canInstallPackages) "立即安装" else "前往授权并安装")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onOpenInBrowser) {
                Text("浏览器打开")
            }
            TextButton(onClick = onDismiss) {
                Text("稍后")
            }
        }
    }
}

@Composable
private fun ErrorActions(
    state: AppUpdateUiState.Error,
    onRetry: () -> Unit,
    onOpenInBrowser: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onRetry,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("重试")
            }
            OutlinedButton(
                onClick = onOpenInBrowser,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("浏览器打开")
            }
        }

        TextButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.End)
        ) {
            Text("关闭")
        }
    }
}
