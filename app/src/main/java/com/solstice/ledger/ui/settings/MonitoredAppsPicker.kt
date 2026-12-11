package com.solstice.ledger.ui.settings

import android.graphics.drawable.Drawable
import android.icu.text.Collator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.solstice.ledger.LedgerApp
import com.solstice.ledger.data.apps.InstalledAppSource
import com.solstice.ledger.data.repository.SettingsRepository
import com.solstice.ledger.domain.capture.InstalledApp
import com.solstice.ledger.domain.capture.MonitoredAppArranger
import com.solstice.ledger.domain.capture.MonitoredAppSections
import com.solstice.ledger.service.NotificationPermissionHelper
import com.solstice.ledger.ui.theme.LedgerMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Stable
class MonitoredAppsState internal constructor(
    initialQuery: String,
    private val onRequestPermission: () -> Unit
) {
    var sections by mutableStateOf(MonitoredAppSections())
        internal set
    var isLoading by mutableStateOf(true)
        internal set
    var needsMiuiPermission by mutableStateOf(false)
        internal set
    var query by mutableStateOf(initialQuery)
        internal set

    val filteredSections: MonitoredAppSections
        get() = MonitoredAppArranger.filter(sections, query)

    fun updateQuery(newQuery: String) {
        query = newQuery
    }

    fun requestMiuiPermission() {
        onRequestPermission()
    }
}

/**
 * 在 IO 线程加载本机可启动应用、执行卸载清理并固定本次打开的排序顺序；
 * 勾选时不会重排列表，MIUI 未授权读应用列表时请求一次权限并保留提示条。
 */
@Composable
fun rememberMonitoredAppsState(
    installedAppSource: InstalledAppSource? = null,
    settingsRepository: SettingsRepository? = null
): MonitoredAppsState {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as LedgerApp }
    val source = installedAppSource ?: app.installedAppSource
    val repo = settingsRepository ?: app.settingsRepository

    var reloadNonce by remember { mutableIntStateOf(0) }
    var autoPromptedMiui by rememberSaveable { mutableStateOf(false) }
    var userClickedMiuiRequest by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val wasManual = userClickedMiuiRequest
        userClickedMiuiRequest = false
        if (granted) {
            reloadNonce += 1
        } else if (wasManual) {
            NotificationPermissionHelper.openAppDetailsSettings(context)
        }
    }

    val state = remember {
        MonitoredAppsState(
            initialQuery = "",
            onRequestPermission = {
                userClickedMiuiRequest = true
                permissionLauncher.launch(InstalledAppSource.MIUI_GET_INSTALLED_APPS_PERMISSION)
            }
        )
    }

    LaunchedEffect(reloadNonce) {
        state.isLoading = true
        val (needsPerm, arranged) = withContext(Dispatchers.IO) {
            val missingMiui = source.needsMiuiAppListPermission()
            val installed = source.loadLaunchableApps()
            if (!missingMiui) {
                source.pruneUninstalled(repo, installed)
            }
            val currentSelected = repo.current.monitoredPackages
            val collator = Collator.getInstance(Locale.CHINA)
            val sections = MonitoredAppArranger.arrange(
                installed = installed,
                selected = currentSelected,
                labelComparator = Comparator { a, b -> collator.compare(a, b) }
            )
            missingMiui to sections
        }
        state.needsMiuiPermission = needsPerm
        state.sections = arranged
        state.isLoading = false

        if (needsPerm && !autoPromptedMiui) {
            autoPromptedMiui = true
            permissionLauncher.launch(InstalledAppSource.MIUI_GET_INSTALLED_APPS_PERMISSION)
        }
    }

    LifecycleResumeEffect(Unit) {
        if (state.needsMiuiPermission && !source.needsMiuiAppListPermission()) {
            reloadNonce += 1
        }
        onPauseOrDispose { }
    }

    return state
}

fun LazyListScope.monitoredAppsContent(
    state: MonitoredAppsState,
    selected: Set<String>,
    onTogglePackage: (packageName: String, enabled: Boolean) -> Unit
) {
    item(key = "miui_permission_banner") {
        AnimatedVisibility(
            visible = state.needsMiuiPermission,
            enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.enterSpec()),
            exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.exitSpec())
        ) {
            MiuiAppListBanner(
                onAllow = state::requestMiuiPermission,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }
    }

    item(key = "monitored_apps_search") {
        OutlinedTextField(
            value = state.query,
            onValueChange = state::updateQuery,
            placeholder = { Text("搜索应用") },
            singleLine = true,
            shape = CircleShape,
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null)
            },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { state.updateQuery("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "清除搜索")
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        )
    }

    if (state.isLoading) {
        item(key = "monitored_apps_loading") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            }
        }
        return
    }

    val filtered = state.filteredSections
    if (filtered.isEmpty) {
        item(key = "monitored_apps_empty") {
            Text(
                text = if (state.query.isNotBlank()) "没有匹配的应用" else "未读取到本机应用列表",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .animateItem(
                        fadeInSpec = LedgerMotion.fadeSpec(),
                        placementSpec = LedgerMotion.itemPlacement,
                        fadeOutSpec = LedgerMotion.fadeSpec()
                    )
                    .padding(horizontal = 4.dp, vertical = 24.dp)
            )
        }
        return
    }

    if (filtered.recommended.isNotEmpty()) {
        monitoredAppSection(
            sectionKey = "rec",
            title = "推荐",
            topPadding = 4.dp,
            apps = filtered.recommended,
            selected = selected,
            onTogglePackage = onTogglePackage
        )
    }

    if (filtered.others.isNotEmpty()) {
        monitoredAppSection(
            sectionKey = "other",
            title = "其他应用",
            topPadding = if (filtered.recommended.isNotEmpty()) 16.dp else 4.dp,
            apps = filtered.others,
            selected = selected,
            onTogglePackage = onTogglePackage
        )
    }
}

private fun LazyListScope.monitoredAppSection(
    sectionKey: String,
    title: String,
    topPadding: androidx.compose.ui.unit.Dp,
    apps: List<InstalledApp>,
    selected: Set<String>,
    onTogglePackage: (packageName: String, enabled: Boolean) -> Unit
) {
    item(key = "header_$sectionKey") {
        SettingsSectionLabel(
            text = title,
            modifier = Modifier
                .animateItem(
                    fadeInSpec = LedgerMotion.fadeSpec(),
                    placementSpec = LedgerMotion.itemPlacement,
                    fadeOutSpec = LedgerMotion.fadeSpec()
                )
                .padding(top = topPadding, bottom = 8.dp)
        )
    }

    itemsIndexed(
        items = apps,
        key = { _, app -> "${sectionKey}_${app.packageName}" }
    ) { index, app ->
        val large = MaterialTheme.shapes.large
        val zero = CornerSize(0.dp)
        val shape = when {
            apps.size == 1 -> large
            index == 0 -> large.copy(bottomStart = zero, bottomEnd = zero)
            index == apps.lastIndex -> large.copy(topStart = zero, topEnd = zero)
            else -> RectangleShape
        }
        val checked = app.packageName in selected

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
                MonitoredAppRow(
                    app = app,
                    checked = checked,
                    onCheckedChange = { isChecked ->
                        onTogglePackage(app.packageName, isChecked)
                    }
                )
                if (index < apps.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MonitoredAppRow(
    app: InstalledApp,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val labelColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "monitored_app_label_color"
    )
    ListItem(
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Checkbox,
            onValueChange = onCheckedChange
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { AppPackageIcon(packageName = app.packageName) },
        headlineContent = {
            Text(
                text = app.label,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Checkbox(checked = checked, onCheckedChange = null)
        }
    )
}

@Composable
private fun AppPackageIcon(packageName: String) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, packageName, iconPx) {
        value = withContext(Dispatchers.IO) {
            try {
                val drawable: Drawable = context.packageManager.getApplicationIcon(packageName)
                drawable.toBitmap(iconPx, iconPx).asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }

    val iconShape = RoundedCornerShape(10.dp)
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(iconShape)
        )
    } else {
        Surface(
            shape = iconShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun MiuiAppListBanner(
    onAllow: () -> Unit,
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
                text = "需要允许读取应用列表，否则只能看到部分应用",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onAllow,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer)
            ) {
                Text("去允许")
            }
        }
    }
}
