package com.solstice.ledger.feature.importing

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.solstice.ledger.core.design.AnimatedMoneyText
import com.solstice.ledger.core.design.CategoryIconBadge
import com.solstice.ledger.core.design.pressScaleEffect
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import kotlinx.coroutines.launch

private const val MAX_PICK_BATCH_IMAGES = 15

/**
 * AI 批量导入页面：
 * - 选源阶段：多选图片/长图 或 CSV / XLSX / PDF / TXT 文件；
 * - 识别阶段：实时分批进度，支持随时中断保留已识别记录；
 * - 审核阶段：汇总收支、全选/反选、疑似重复默认不勾、内部转账折叠可勾回、失败批次重试、单条抽屉微调、原子入库。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchImportScreen(
    modelConfigured: Boolean,
    incomingFileUris: List<Uri>,
    onClearIncomingFiles: () -> Unit,
    engine: BatchImportEngine,
    onOpenModelConfig: () -> Unit,
    onBack: () -> Unit,
    onImportCommitted: (BatchCommitResult) -> Unit
) {
    val context = LocalContext.current
    val vm: BatchImportViewModel = viewModel(
        factory = BatchImportViewModel.factory(context.applicationContext, engine)
    )
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val currentOnImportCommitted by rememberUpdatedState(onImportCommitted)

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is BatchImportUiEvent.Notice -> launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(event.message)
                }
                is BatchImportUiEvent.Committed -> currentOnImportCommitted(event.result)
            }
        }
    }

    // 接收来自微信 / 文件管理器「分享 / 打开方式 → 清记」传入的文件 URI，直达识别
    LaunchedEffect(incomingFileUris) {
        if (incomingFileUris.isNotEmpty()) {
            val copy = incomingFileUris.toList()
            onClearIncomingFiles()
            vm.handleIncomingFiles(copy, modelConfigured)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_PICK_BATCH_IMAGES)
    ) { uris ->
        vm.appendUris(uris)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        vm.appendUris(uris)
    }

    BackHandler(enabled = uiState.stage == BatchImportStage.PROCESSING) {
        vm.requestStop()
    }

    val stage = uiState.stage
    val selectedSources = uiState.selectedSources
    val items = uiState.items
    val isCommitting = uiState.isCommitting
    val isStopping = uiState.isStopping
    val selectedCount = remember(items) { items.count { it.selected } }
    val showStartBar = stage == BatchImportStage.SELECT_SOURCE && selectedSources.isNotEmpty()
    val showStopBar = stage == BatchImportStage.PROCESSING
    val showCommitBar = stage == BatchImportStage.REVIEW && items.isNotEmpty()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("批量导入") },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            vm.cancelActiveWork()
                            onBack()
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (stage == BatchImportStage.REVIEW) {
                        TextButton(onClick = vm::resetToSelectSource) {
                            Text("重选")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            Box(contentAlignment = Alignment.BottomCenter) {
                StickyImportBottomBar(visible = showStartBar) {
                    Button(
                        onClick = { vm.startExtraction(modelConfigured) },
                        enabled = showStartBar && modelConfigured,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        val sourceCount = selectedSources.size
                        Text(if (sourceCount > 0) "开始识别（$sourceCount 项）" else "开始识别")
                    }
                }

                StickyImportBottomBar(visible = showStopBar) {
                    OutlinedButton(
                        onClick = vm::requestStop,
                        enabled = showStopBar && !isStopping,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text(if (isStopping) "正在停止并整理已识别记录…" else "停止并查看已识别")
                    }
                }

                StickyImportBottomBar(visible = showCommitBar) {
                    Button(
                        onClick = vm::commitSelected,
                        enabled = showCommitBar && selectedCount > 0 && !isCommitting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        if (isCommitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("正在导入...")
                        } else {
                            Text("导入 $selectedCount 笔")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = stage,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            transitionSpec = {
                fadeIn(LedgerMotion.enterSpec()) togetherWith
                    fadeOut(LedgerMotion.fadeSpec()) using SizeTransform { _, _ -> LedgerMotion.sizeChange }
            },
            label = "batchImportStage"
        ) { currentStage ->
            when (currentStage) {
                BatchImportStage.SELECT_SOURCE -> SelectSourceContent(
                    modelConfigured = modelConfigured,
                    sources = selectedSources,
                    onOpenModelConfig = onOpenModelConfig,
                    onPickImages = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onPickFiles = {
                        documentPickerLauncher.launch(
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "text/plain",
                                "application/pdf",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "application/vnd.ms-excel",
                                "*/*"
                            )
                        )
                    },
                    onRemoveSource = vm::removeSource,
                    onClearSources = vm::clearSources
                )

                BatchImportStage.PROCESSING -> ProcessingContent(progress = uiState.progress)

                BatchImportStage.REVIEW -> ReviewContent(
                    items = items,
                    failedChunks = uiState.failedChunks,
                    expandSkipped = uiState.expandSkipped,
                    onToggleExpandSkipped = vm::toggleExpandSkipped,
                    onToggleSelectAll = vm::toggleSelectAll,
                    onToggleItem = vm::toggleItem,
                    onEditItem = vm::openEditItem,
                    onRetryFailed = vm::retryFailed,
                    onResetSources = vm::resetToSelectSource
                )
            }
        }
    }

    val activeEdit = uiState.editingItem
    if (activeEdit != null) {
        BatchItemEditSheet(
            item = activeEdit,
            onSave = vm::saveEditedItem,
            onDismiss = vm::dismissEditItem
        )
    }
}

@Composable
private fun StickyImportBottomBar(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(LedgerMotion.enterSpec()) + expandVertically(LedgerMotion.enterSpec()),
        exit = fadeOut(LedgerMotion.exitSpec()) + shrinkVertically(LedgerMotion.exitSpec())
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                content()
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 阶段 1：选择图片 / 文件来源
// ---------------------------------------------------------------------------------------------

@Composable
private fun SelectSourceContent(
    modelConfigured: Boolean,
    sources: List<SelectedImportSource>,
    onOpenModelConfig: () -> Unit,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    onRemoveSource: (Uri) -> Unit,
    onClearSources: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
    ) {
        if (!modelConfigured) {
            item(key = "model_missing_banner") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(),
                            placementSpec = LedgerMotion.itemPlacement,
                            fadeOutSpec = LedgerMotion.fadeSpec()
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "尚未配置多模态 AI 模型，请先完成配置",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenModelConfig) {
                            Text("去配置")
                        }
                    }
                }
            }
        }

        item(key = "pick_cards") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateItem(placementSpec = LedgerMotion.itemPlacement)
                    .padding(top = if (modelConfigured) 0.dp else 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SourcePickerCard(
                    icon = Icons.Rounded.PhotoLibrary,
                    title = "选择图片",
                    subtitle = "截图 / 长账单图",
                    onClick = onPickImages,
                    modifier = Modifier.weight(1f)
                )
                SourcePickerCard(
                    icon = Icons.Rounded.UploadFile,
                    title = "选择文件",
                    subtitle = "CSV · XLSX · PDF",
                    onClick = onPickFiles,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (sources.isEmpty()) {
            item(key = "hint_card") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(),
                            placementSpec = LedgerMotion.itemPlacement,
                            fadeOutSpec = LedgerMotion.fadeSpec()
                        )
                        .padding(top = 16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "支持格式与隐私说明",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "支持微信/支付宝导出的 CSV、Excel（.xlsx）、银行 PDF 流水、纯文本以及多张消费截图（超长图自动切片）。识别后先预览审核，确认后再写入本地账本。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            item(key = "selected_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(),
                            placementSpec = LedgerMotion.itemPlacement,
                            fadeOutSpec = LedgerMotion.fadeSpec()
                        )
                        .padding(start = 4.dp, end = 4.dp, top = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "已选来源（${sources.size}）",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = onClearSources) {
                        Text("清空")
                    }
                }
            }

            itemsIndexed(sources, key = { _, source -> source.uri }) { index, source ->
                Surface(
                    shape = groupedItemShape(index, sources.size),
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
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 56.dp, end = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            leadingContent = {
                                Icon(
                                    imageVector = iconForSourceKind(source.kind),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            headlineContent = {
                                Text(
                                    text = source.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = {
                                val kindLabel = source.kind.label
                                val sizeText = formatFileSize(source.sizeBytes)
                                Text(
                                    text = if (sizeText.isNotEmpty()) "$kindLabel · $sizeText" else kindLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            trailingContent = {
                                IconButton(onClick = { onRemoveSource(source.uri) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "移除"
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcePickerCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .pressScaleEffect(interactionSource)
            .clip(MaterialTheme.shapes.large)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 阶段 2：分批识别进度
// ---------------------------------------------------------------------------------------------

@Composable
private fun ProcessingContent(progress: BatchImportProgress) {
    val rawFraction = if (progress.totalChunks > 0) {
        progress.completedChunks.toFloat() / progress.totalChunks.toFloat()
    } else 0f
    val animatedFraction by animateFloatAsState(
        targetValue = rawFraction.coerceIn(0f, 1f),
        animationSpec = LedgerMotion.enterSpec(),
        label = "batchProgress"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp
                    )
                    Text(
                        text = if (progress.totalChunks > 0) {
                            val currentStep = (progress.completedChunks + 1).coerceAtMost(progress.totalChunks)
                            "正在识别第 $currentStep / ${progress.totalChunks} 批"
                        } else {
                            "正在本地解析文件"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (progress.totalChunks > 0) {
                    LinearProgressIndicator(
                        progress = { animatedFraction },
                        strokeCap = StrokeCap.Round,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        drawStopIndicator = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                } else {
                    LinearProgressIndicator(
                        strokeCap = StrokeCap.Round,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                }

                Text(
                    text = progress.currentLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val summaryParts = buildList {
                    add("已识别 ${progress.validCount} 条")
                    if (progress.skippedCount > 0) add("已跳过 ${progress.skippedCount} 条")
                    if (progress.failedCount > 0) add("失败 ${progress.failedCount} 批")
                }
                Text(
                    text = summaryParts.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 阶段 3：预览审核与微调
// ---------------------------------------------------------------------------------------------

@Composable
private fun ReviewContent(
    items: List<BatchImportItem>,
    failedChunks: List<FailedBatchChunk>,
    expandSkipped: Boolean,
    onToggleExpandSkipped: () -> Unit,
    onToggleSelectAll: (Boolean) -> Unit,
    onToggleItem: (String) -> Unit,
    onEditItem: (BatchImportItem) -> Unit,
    onRetryFailed: () -> Unit,
    onResetSources: () -> Unit
) {
    val validItems = remember(items) {
        items.filter { it.status == BatchCandidateStatus.VALID }
            .sortedByDescending { it.occurredAt }
    }
    val skippedItems = remember(items) {
        items.filter { it.status == BatchCandidateStatus.SKIPPED }
            .sortedByDescending { it.occurredAt }
    }
    val selectedItems = remember(items) { items.filter { it.selected } }
    val primaryCurrency = remember(selectedItems, items) {
        val pool = selectedItems.ifEmpty { items }
        if (pool.any { it.currency == "CNY" }) "CNY" else pool.firstOrNull()?.currency ?: "CNY"
    }
    val expenseTotal = remember(selectedItems, primaryCurrency) {
        selectedItems
            .filter { it.transactionType == TransactionType.EXPENSE && it.currency == primaryCurrency }
            .sumOf { it.amountMinor }
    }
    val incomeTotal = remember(selectedItems, primaryCurrency) {
        selectedItems
            .filter { it.transactionType == TransactionType.INCOME && it.currency == primaryCurrency }
            .sumOf { it.amountMinor }
    }
    val allValidSelected = validItems.isNotEmpty() && validItems.all { it.selected }
    val duplicateCount = remember(validItems) { validItems.count { it.isPossibleDuplicate } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (failedChunks.isNotEmpty()) {
            item(key = "failed_banner") {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "有 ${failedChunks.size} 批识别失败",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = failedChunks.first().errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onRetryFailed,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("重试")
                        }
                    }
                }
            }
        }

        if (validItems.isEmpty() && skippedItems.isEmpty()) {
            item(key = "empty_review") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 64.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "未识别到可导入的收支记录",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = onResetSources) {
                            Text("重新选择文件或图片")
                        }
                    }
                }
            }
            return@LazyColumn
        }

        // 单层汇总头卡
        item(key = "review_summary") {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "已选 ${selectedItems.size} / 识别 ${validItems.size} 笔",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (duplicateCount > 0) {
                                Text(
                                    text = "其中 $duplicateCount 笔疑似与已有账单重复，已默认取消勾选",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (validItems.isNotEmpty()) {
                            TextButton(onClick = { onToggleSelectAll(!allValidSelected) }) {
                                Text(if (allValidSelected) "取消全选" else "全选")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "待导入支出",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            AnimatedMoneyText(
                                amountMinor = expenseTotal,
                                currency = primaryCurrency,
                                style = MaterialTheme.typography.titleLarge,
                                color = if (expenseTotal == 0L) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    LedgerSemanticColors.expense()
                                }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(30.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "待导入收入",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            AnimatedMoneyText(
                                amountMinor = incomeTotal,
                                currency = primaryCurrency,
                                style = MaterialTheme.typography.titleLarge,
                                color = if (incomeTotal == 0L) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    LedgerSemanticColors.income()
                                }
                            )
                        }
                    }
                }
            }
        }

        // 有效待导入列表（分组圆角 + animateItem）
        if (validItems.isNotEmpty()) {
            item(key = "valid_hint") {
                Text(
                    text = "点击单条可微调分类、金额或时间",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            itemsIndexed(validItems, key = { _, it -> it.uid }) { idx, item ->
                val shape = groupedItemShape(index = idx, size = validItems.size)
                Surface(
                    shape = shape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(placementSpec = LedgerMotion.itemPlacement)
                ) {
                    Column {
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        BatchReviewRow(
                            item = item,
                            onToggle = { onToggleItem(item.uid) },
                            onClick = { onEditItem(item) }
                        )
                    }
                }
            }
        }

        // 底部可折叠「已跳过 N 条」区（内部转账/提现/还款/关闭订单）
        if (skippedItems.isNotEmpty()) {
            item(key = "skipped_section") {
                val arrowRotation by animateFloatAsState(
                    targetValue = if (expandSkipped) 180f else 0f,
                    animationSpec = LedgerMotion.fadeSpec(),
                    label = "skippedArrow"
                )
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onToggleExpandSkipped)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "已跳过 ${skippedItems.size} 条",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "内部转账、提现、还款或已关闭订单，展开可手动勾回",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (expandSkipped) "收起" else "展开",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.graphicsLayer { rotationZ = arrowRotation }
                            )
                        }

                        AnimatedVisibility(
                            visible = expandSkipped,
                            enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.fadeSpec()),
                            exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.fadeSpec())
                        ) {
                            Column {
                                skippedItems.forEach { skipped ->
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant
                                    )
                                    BatchReviewRow(
                                        item = skipped,
                                        onToggle = { onToggleItem(skipped.uid) },
                                        onClick = { onEditItem(skipped) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchReviewRow(
    item: BatchImportItem,
    onToggle: () -> Unit,
    onClick: () -> Unit
) {
    val title = remember(item.merchant, item.categoryPrimary, item.categorySecondary) {
        val m = item.merchant.trim()
        when {
            m.isNotEmpty() && m != item.categoryPrimary -> m
            item.categorySecondary.isNotBlank() -> item.categorySecondary
            else -> item.categoryPrimary
        }
    }
    val subtitle = remember(item.occurredAt, item.fundingAccount, item.skipReason, item.status, item.categorySecondary, title) {
        val timeText = LedgerTimeFormatters.formatDateTime(item.occurredAt)
        val extra = when {
            item.status == BatchCandidateStatus.SKIPPED && item.skipReason.isNotBlank() -> item.skipReason
            item.fundingAccount.isNotBlank() -> item.fundingAccount
            item.categorySecondary.isNotBlank() && title != item.categorySecondary -> item.categorySecondary
            else -> ""
        }
        if (extra.isNotBlank()) "$timeText · $extra" else timeText
    }
    val dimmed = !item.selected
    val amountColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurfaceVariant
        item.transactionType == TransactionType.INCOME -> LedgerSemanticColors.income()
        else -> LedgerSemanticColors.expense()
    }

    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Checkbox(
                    checked = item.selected,
                    onCheckedChange = { onToggle() }
                )
                CategoryIconBadge(
                    primary = item.categoryPrimary,
                    secondary = item.categorySecondary,
                    type = item.transactionType,
                    size = 38.dp
                )
            }
        },
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (item.isPossibleDuplicate) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "疑似重复",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        },
        supportingContent = {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Text(
                text = MoneyFormatters.formatSignedAmount(
                    amountMinor = item.amountMinor,
                    currency = item.currency,
                    type = item.transactionType
                ),
                style = MaterialTheme.typography.titleMedium,
                color = amountColor
            )
        }
    )
}

private fun groupedItemShape(index: Int, size: Int): RoundedCornerShape {
    val r = 16.dp
    return when {
        size <= 1 -> RoundedCornerShape(r)
        index == 0 -> RoundedCornerShape(topStart = r, topEnd = r)
        index == size - 1 -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
        else -> RoundedCornerShape(0.dp)
    }
}

private fun iconForSourceKind(kind: ImportSourceKind): ImageVector = when (kind) {
    ImportSourceKind.IMAGE -> Icons.Rounded.Image
    ImportSourceKind.PDF -> Icons.Rounded.PictureAsPdf
    ImportSourceKind.EXCEL -> Icons.Rounded.TableChart
    ImportSourceKind.CSV -> Icons.Rounded.TableChart
    ImportSourceKind.TEXT -> Icons.Rounded.Description
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    return when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> "${bytes / 1024L}KB"
        else -> String.format(java.util.Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
    }
}
