package com.solstice.ledger.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.log.AndroidLogSupport
import com.solstice.ledger.core.log.LogEntry
import com.solstice.ledger.core.log.LogFilter
import com.solstice.ledger.core.log.LogFormat
import com.solstice.ledger.core.log.LogLevel
import com.solstice.ledger.core.log.LogLevelFilter
import com.solstice.ledger.core.log.RollingLogStore
import com.solstice.ledger.core.model.AiSettings
import com.solstice.ledger.service.PermissionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuntimeLogsScreen(
    logStore: RollingLogStore,
    settings: AiSettings,
    permissionStatus: PermissionStatus,
    onShowNotice: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val listState = rememberLazyListState()

    val revision by logStore.revision.collectAsStateWithLifecycle()
    var reloadToken by remember { mutableIntStateOf(0) }
    var allEntries by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var totalBytes by remember { mutableLongStateOf(0L) }
    var hasLoaded by remember { mutableStateOf(false) }

    var levelFilter by remember { mutableStateOf(LogLevelFilter.INFO_AND_ABOVE) }
    var query by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var expandedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var didInitialScroll by remember { mutableStateOf(false) }

    var showExportMenu by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var isExporting by remember { mutableStateOf(false) }
    var lastReloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(revision, reloadToken) {
        val manualReload = reloadToken != lastReloadToken
        lastReloadToken = reloadToken
        if (hasLoaded && !manualReload) {
            delay(250L)
        }
        val snapshot = withContext(Dispatchers.IO) { logStore.readSnapshot() }
        allEntries = snapshot.entries
        totalBytes = snapshot.totalSizeBytes
        hasLoaded = true
    }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed != debouncedQuery) {
            delay(100L)
            debouncedQuery = trimmed
        }
    }

    val filteredEntries by produceState<List<LogEntry>>(emptyList(), allEntries, levelFilter, debouncedQuery) {
        value = withContext(Dispatchers.Default) {
            LogFilter.filter(allEntries, levelFilter, debouncedQuery)
        }
    }

    LaunchedEffect(hasLoaded, filteredEntries.size) {
        if (hasLoaded && !didInitialScroll && filteredEntries.isNotEmpty()) {
            didInitialScroll = true
            listState.scrollToItem(filteredEntries.lastIndex, Int.MAX_VALUE)
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) {
            isExporting = false
            return@rememberLauncherForActivityResult
        }
        isExporting = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val env = AndroidLogSupport.collectEnvironment(context, settings, permissionStatus)
                    AndroidLogSupport.writeExportToUri(context, uri, logStore, env)
                }
                result.fold(
                    onSuccess = { onShowNotice("日志已保存到本机") },
                    onFailure = { onShowNotice("保存失败：${it.message ?: "请重试"}") }
                )
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                isExporting = false
            }
        }
    }

    val isAtBottom by remember {
        derivedStateOf { !listState.canScrollForward }
    }

    val bottomInset = WindowInsets.navigationBars
        .exclude(WindowInsets.ime)
        .asPaddingValues()
        .calculateBottomPadding()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("运行日志") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { reloadToken++ }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新日志")
                    }
                    Box {
                        IconButton(
                            onClick = { showExportMenu = true },
                            enabled = !isExporting
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "导出日志")
                        }
                        DropdownMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("分享日志") },
                                leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                onClick = {
                                    showExportMenu = false
                                    if (isExporting) return@DropdownMenuItem
                                    isExporting = true
                                    scope.launch {
                                        try {
                                            val shareIntent = withContext(Dispatchers.IO) {
                                                val env = AndroidLogSupport.collectEnvironment(context, settings, permissionStatus)
                                                AndroidLogSupport.prepareShareIntent(context, logStore, env)
                                            }.getOrThrow()
                                            runCatching { context.startActivity(shareIntent) }.onFailure {
                                                onShowNotice("分享失败：${it.message ?: "未找到可用分享应用"}")
                                            }
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (e: Exception) {
                                            onShowNotice("导出失败：${e.message ?: "请重试"}")
                                        } finally {
                                            isExporting = false
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("保存到本机") },
                                leadingIcon = { Icon(Icons.Rounded.SaveAlt, contentDescription = null) },
                                onClick = {
                                    showExportMenu = false
                                    if (isExporting) return@DropdownMenuItem
                                    isExporting = true
                                    try {
                                        saveDocumentLauncher.launch(AndroidLogSupport.defaultExportFileName())
                                    } catch (e: Exception) {
                                        isExporting = false
                                        onShowNotice("无法打开文件选择器：${e.message ?: "请重试"}")
                                    }
                                }
                            )
                        }
                    }
                    IconButton(
                        onClick = { showClearDialog = true },
                        enabled = allEntries.isNotEmpty() || totalBytes > 0L
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "清空日志")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .imePadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 搜索条
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            decorationBox = { inner ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (query.isEmpty()) {
                                        Text(
                                            text = "搜索关键词或模块（如 AI、Pipeline）",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "清除搜索词",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                }

                // 级别筛选芯片
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LogLevelFilter.entries.forEach { option ->
                        val selected = levelFilter == option
                        FilterChip(
                            selected = selected,
                            onClick = { levelFilter = option },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                                    )
                                }
                            } else null,
                            label = { Text(option.label) }
                        )
                    }
                }

                // 汇总条
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val countText = if (filteredEntries.size == allEntries.size) {
                        "共 ${allEntries.size} 条"
                    } else {
                        "显示 ${filteredEntries.size} / ${allEntries.size} 条"
                    }
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = LogFormat.formatByteSize(totalBytes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (hasLoaded && filteredEntries.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = if (allEntries.isEmpty()) "暂无运行日志" else "当前筛选无匹配日志",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (allEntries.isEmpty()) {
                                "后台监听、AI 识别和异常信息会自动记录在这里"
                            } else {
                                "试试切换到「全部」或更换搜索词"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val lastIdx = filteredEntries.lastIndex
                    val sectionColor = MaterialTheme.colorScheme.surfaceContainer
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 84.dp + bottomInset
                        )
                    ) {
                        itemsIndexed(filteredEntries, key = { _, item -> item.id }) { idx, entry ->
                            val shape = when {
                                lastIdx == 0 -> RoundedCornerShape(16.dp)
                                idx == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                                idx == lastIdx -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
                                else -> RoundedCornerShape(0.dp)
                            }
                            val expandKey = "${entry.timestampText}|${entry.level.code}|${entry.tag}|${entry.message}"
                            val expanded = expandKey in expandedKeys
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(sectionColor)
                            ) {
                                RuntimeLogRow(
                                    entry = entry,
                                    expanded = expanded,
                                    onToggleExpand = {
                                        expandedKeys = if (expanded) expandedKeys - expandKey else expandedKeys + expandKey
                                    },
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(entry.toDisplayLine()))
                                        onShowNotice("已复制日志")
                                    }
                                )
                                if (idx < lastIdx) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 一键滚到底部按钮
            AnimatedVisibility(
                visible = filteredEntries.isNotEmpty() && !isAtBottom,
                enter = fadeIn(LedgerMotion.fadeSpec()) + scaleIn(LedgerMotion.enterSpec(), initialScale = 0.85f),
                exit = fadeOut(LedgerMotion.fadeSpec()) + scaleOut(LedgerMotion.exitSpec(), targetScale = 0.85f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp + bottomInset)
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        scope.launch {
                            val target = filteredEntries.lastIndex
                            if (target >= 0) listState.animateScrollToItem(target, Int.MAX_VALUE)
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "滚到最新"
                    )
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空运行日志？") },
            text = { Text("将删除本机保存的全部运行日志，不影响已记录的账单。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        scope.launch {
                            val cleared = runCatching {
                                withContext(Dispatchers.IO) { logStore.clear() }
                            }
                            cleared.fold(
                                onSuccess = {
                                    expandedKeys = emptySet()
                                    didInitialScroll = false
                                    onShowNotice("已清空运行日志")
                                },
                                onFailure = {
                                    reloadToken++
                                    onShowNotice("清空失败：${it.message ?: "请重试"}")
                                }
                            )
                        }
                    }
                ) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun RuntimeLogRow(
    entry: LogEntry,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit
) {
    val (badgeBg, badgeFg) = when (entry.level) {
        LogLevel.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        LogLevel.WARN -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        LogLevel.INFO -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        LogLevel.DEBUG -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val shortTime = if (entry.timestampText.length >= 19 && entry.timestampText[4] == '-') {
        entry.timestampText.substring(5)
    } else {
        entry.timestampText
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand)
            .animateContentSize(LedgerMotion.sizeChange)
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = badgeBg
            ) {
                Text(
                    text = entry.level.code.toString(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    color = badgeFg,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Text(
                text = entry.tag,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = shortTime,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "复制日志",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Text(
            text = entry.message,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = if (entry.level == LogLevel.ERROR) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 8.dp)
        )

        if (entry.details.isNotBlank()) {
            if (expanded) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = entry.details,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            } else {
                Text(
                    text = "点击展开详情 / 堆栈",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
