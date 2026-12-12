package com.solstice.ledger.feature.entry

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.solstice.ledger.core.design.*
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.feature.detail.CategoryPickerSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickEntrySheet(
    viewModel: CaptureDraftViewModel,
    expenses: List<Expense>,
    pinned: List<String>,
    onUpdatePins: (List<String>) -> Unit,
    autoLaunchPicker: Boolean,
    sharedImageUris: List<Uri>,
    onClearSharedImages: () -> Unit,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onFixed: (PendingExpenseDraft) -> Unit,
    onSave: suspend (PendingExpenseDraft) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val type = state.transactionType
    val categories = remember(type, expenses, pinned) { quickCategories(type, expenses, pinned) }
    val selected = QuickCategory(state.categoryPrimary, state.categorySecondary)
    val isPinned = selected.key(type) in pinned
    val colors = MaterialTheme.colorScheme
    val accent = if (type == TransactionType.EXPENSE) colors.primary else LedgerSemanticColors.income()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val navigate by rememberUpdatedState(onDetails)
    var showAll by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.expression, type) { error = null }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving })
    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_PICK_IMAGES),
        onResult = viewModel::recognizeUris
    )
    fun pickImages() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.events.collect {
                when (it) {
                    CaptureFlowEvent.NavigateToConfirm -> navigate()
                    is CaptureFlowEvent.ShowMessage -> error = it.message
                }
            }
        }
    }
    LaunchedEffect(sharedImageUris, autoLaunchPicker) {
        if (sharedImageUris.isNotEmpty()) {
            viewModel.recognizeUris(sharedImageUris)
            onClearSharedImages()
        } else if (autoLaunchPicker && !state.autoPickerConsumed) {
            viewModel.markAutoPickerConsumed()
            pickImages()
        }
    }

    fun submit(details: Boolean) {
        if (saving || state.isRecognizing) return
        if (state.expression.endsWith('+') || state.expression.endsWith('-')) {
            error = "请补全算式"
            return
        }
        val draft = viewModel.prepareManualOrEditedDraft(allowEmpty = details) ?: return
        if (details || draft.fromScreenshot) {
            onDetails()
            return
        }
        saving = true
        scope.launch {
            try {
                onSave(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                error = "保存失败，${e.message ?: "请重试"}"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = sheet,
        containerColor = colors.surfaceContainer,
        dragHandle = {
            Box(Modifier.padding(vertical = 10.dp).size(34.dp, 4.dp)
                .background(colors.outlineVariant, CircleShape))
        }
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 16.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LedgerSegments(TransactionType.entries.map { it.label }, type.ordinal, accent, Modifier.width(120.dp)) {
                    val next = TransactionType.entries[it]
                    if (type != next && !saving) {
                        viewModel.setTransactionType(next)
                        val first = quickCategories(next, expenses, pinned).first()
                        viewModel.selectCategory(first.primary, first.secondary)
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { scope.hideSheetThen(sheet, onDismiss) }, enabled = !saving) {
                    Icon(Icons.Rounded.Close, "关闭记一笔", Modifier.size(21.dp))
                }
            }
            EntryAmount(state, viewModel::setCurrency, viewModel::setOccurredAt)
            val banner = state.bannerState
            val notice = error ?: banner?.message
            if (notice != null) {
                Text(notice, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
                    color = if (error != null || banner?.tone == RecognizeBannerTone.ERROR) colors.error else accent)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("常用分类", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant)
                Text(listOf(selected.primary, selected.secondary).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                IconButton(onClick = { onUpdatePins(togglePin(type, selected, pinned)) }) {
                    Icon(
                        if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        if (isPinned) "取消固定分类" else "固定到常用分类",
                        Modifier.size(17.dp), tint = if (isPinned) accent else colors.onSurfaceVariant
                    )
                }
            }
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                categories.forEach { item ->
                    CategoryShortcut(item, type, selected == item, accent, Modifier.weight(1f)) {
                        viewModel.selectCategory(item.primary, item.secondary)
                    }
                }
                CategoryShortcut(null, type, selected !in categories, accent, Modifier.weight(1f)) { showAll = true }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { submit(details = true) }, enabled = !saving && !state.isRecognizing) {
                    Icon(Icons.Rounded.EditNote, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("补充信息")
                }
                Spacer(Modifier.weight(1f))
                if (type == TransactionType.EXPENSE) {
                    if (!state.recognizedFromPhotos) {
                        TextButton(onClick = {
                            if (state.expression.endsWith('+') || state.expression.endsWith('-')) {
                                error = "请补全算式"
                            } else {
                                viewModel.prepareManualOrEditedDraft(allowEmpty = true)?.let(onFixed)
                            }
                        }, enabled = !saving && !state.isRecognizing, contentPadding = PaddingValues(4.dp)) {
                            Icon(Icons.Rounded.Repeat, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("固定支出")
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = ::pickImages, enabled = !saving && !state.isRecognizing) {
                        Icon(Icons.Rounded.CropFree, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("识图")
                    }
                }
            }
            EntryKeypad(
                expression = state.expression, onChange = viewModel::updateExpression,
                submitLabel = if (state.recognizedFromPhotos) "核对" else "保存",
                enabled = !saving && !state.isRecognizing,
                onSubmit = { submit(details = false) }
            )
        }
    }

    if (showAll) {
        CategoryPickerSheet(
            type, selected.primary, selected.secondary,
            onCommit = viewModel::selectCategory, onDismiss = { showAll = false }
        )
    }
}

@Composable
private fun EntryAmount(state: CaptureEntryUiState, onCurrency: (String) -> Unit, onDate: (Long) -> Unit) {
    var currencyMenu by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(state.expression, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(Modifier.heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = "切换币种") { currencyMenu = true },
                verticalAlignment = Alignment.CenterVertically) {
                Text(MoneyFormatters.currencySymbol(state.currency), style = MaterialTheme.typography.headlineSmall)
                Icon(Icons.Rounded.ArrowDropDown, "切换币种", Modifier.size(18.dp))
            }
            CurrencyDropdownMenu(currencyMenu, state.currency, onCurrency) { currencyMenu = false }
        }
        Column(Modifier.weight(1f)) {
            Text(state.expression.ifEmpty { "0.00" }.replace('-', '−'),
                Modifier.horizontalScroll(scroll), style = MaterialTheme.typography.displaySmall,
                maxLines = 1, fontWeight = FontWeight.Bold,
                color = if (state.expression.isEmpty()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
            if (LedgerCalculator.hasPendingOperator(state.expression)) {
                LedgerCalculator.evaluateToMinor(state.expression)?.let {
                    Text("= ${MoneyFormatters.formatAmount(it, state.currency)}",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        EntryDateButton(state.occurredAt, onDate)
    }
}

@Composable
private fun CategoryShortcut(
    item: QuickCategory?, type: TransactionType, selected: Boolean, accent: Color, modifier: Modifier, onSelect: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = if (item == null) colors.surfaceContainerHigh to colors.primary
        else categoryAccentColors(item.primary, type)
    val highlight by animateColorAsState(
        if (selected) lerp(colors.surfaceContainer, accent, .12f) else Color.Transparent,
        LedgerMotion.fadeSpec(), label = "shortcut"
    )
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(highlight)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(Modifier.size(34.dp).background(if (selected) colors.primary else bg, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(
                if (item == null) Icons.Rounded.GridView else categoryIcon(item.primary, item.secondary, type),
                null, Modifier.size(18.dp), tint = if (selected) colors.onPrimary else fg
            )
        }
        Text(item?.label ?: "更多", style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center, color = if (selected) accent else colors.onSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun EntryKeypad(
    expression: String, onChange: (String) -> Unit, submitLabel: String, enabled: Boolean, onSubmit: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberLedgerHaptics()
    val spacing = 8.dp
    val height = 54.dp
    val rows = listOf("789", "456", "123", ".0-")
    fun input(key: Char) {
        val next = when (key) {
            '.' -> LedgerCalculator.appendDot(expression)
            '+', '-' -> LedgerCalculator.appendOperator(expression, key)
            '<' -> LedgerCalculator.backspace(expression)
            else -> LedgerCalculator.appendDigit(expression, key)
        }
        if (next == expression) haptics.reject()
        else {
            haptics.keyTap()
            onChange(next)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
        repeat(4) { col ->
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing)) {
                repeat(if (col == 3) 3 else 4) { row ->
                    val key = if (col < 3) rows[row][col] else "<+!"[row]
                    val submit = key == '!'
                    val tone = when {
                        submit && enabled -> colors.primary
                        key in "<+-" -> lerp(colors.surfaceContainer, colors.primary, .09f)
                        else -> colors.surface
                    }
                    val ink = when {
                        submit && enabled -> colors.onPrimary
                        key in "<+-" -> colors.primary
                        else -> colors.onSurface
                    }
                    val interaction = remember { MutableInteractionSource() }
                    Box(Modifier.fillMaxWidth().height(if (submit) height * 2 + spacing else height)
                        .pressScaleEffect(interaction).clip(RoundedCornerShape(15.dp)).background(tone)
                        .clickable(interaction, ripple(), enabled = enabled, role = Role.Button) {
                            if (submit) onSubmit() else input(key)
                        }, contentAlignment = Alignment.Center) {
                        when (key) {
                            '<' -> Icon(Icons.AutoMirrored.Rounded.Backspace, "退格", Modifier.size(20.dp), tint = ink)
                            '!' -> Text(submitLabel, style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold, color = ink)
                            else -> Text(if (key == '-') "−" else key.toString(),
                                style = MaterialTheme.typography.headlineSmall, color = ink)
                        }
                    }
                }
            }
        }
    }
}
