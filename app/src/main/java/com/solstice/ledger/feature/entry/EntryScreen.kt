package com.solstice.ledger.feature.entry

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.solstice.ledger.core.design.*
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.PaymentOptionDefaults
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.FixedPlan
import com.solstice.ledger.core.store.RepeatPeriod
import com.solstice.ledger.feature.detail.CategoryPickerSheet
import com.solstice.ledger.feature.detail.DateTimeEditDialogs
import com.solstice.ledger.feature.detail.OptionLibraryBottomSheet
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryScreen(
    viewModel: CaptureDraftViewModel,
    expenses: List<Expense>,
    pinned: List<String>,
    onUpdatePins: (List<String>) -> Unit,
    customPaymentMethods: List<String>,
    onAddCustomPaymentMethod: (String) -> Unit,
    onRemoveCustomPaymentMethod: (String) -> Unit,
    autoLaunchPicker: Boolean,
    sharedImageUris: List<Uri>,
    onClearSharedImages: () -> Unit,
    onBack: () -> Unit,
    onSave: suspend (PendingExpenseDraft) -> Unit,
    onSavePlan: suspend (FixedPlan) -> Unit,
    onRemovePlan: suspend (FixedPlan) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val draft = state.draft
    val type = draft.transactionType
    val fixed = state.period != null
    val original = state.editingPlan
    val categories = remember(type, expenses, pinned) { quickCategories(type, expenses, pinned) }
    val selected = QuickCategory(draft.categoryPrimary, draft.categorySecondary)
    val isPinned = selected.key(type) in pinned
    val colors = MaterialTheme.colorScheme
    val accent = if (type == TransactionType.EXPENSE) colors.primary else LedgerSemanticColors.income()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showCategories by rememberSaveable { mutableStateOf(false) }
    var showDate by rememberSaveable { mutableStateOf(false) }
    var showMethod by rememberSaveable { mutableStateOf(false) }
    var showExtra by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_PICK_IMAGES),
        onResult = viewModel::recognizeUris
    )
    fun pickImages() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    LaunchedEffect(sharedImageUris, autoLaunchPicker) {
        if (sharedImageUris.isNotEmpty()) {
            viewModel.recognizeUris(sharedImageUris)
            onClearSharedImages()
        } else if (autoLaunchPicker && !state.autoPickerConsumed) {
            viewModel.markAutoPickerConsumed()
            pickImages()
        }
    }

    fun update(next: PendingExpenseDraft) = viewModel.update(state.copy(draft = next))
    fun selectCategory(primary: String, secondary: String) =
        update(draft.copy(categoryPrimary = primary, categorySecondary = secondary))

    fun submit(action: suspend () -> Unit) {
        if (saving || state.isRecognizing) return
        focus.clearFocus()
        saving = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                saving = false
                error = "操作未完成，请重试"
            }
        }
    }
    BackHandler(enabled = saving) {}
    val amount = state.amount
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(when {
                    original != null -> "编辑固定支出"
                    draft.fromScreenshot -> "确认账单"
                    else -> "记一笔"
                }) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !saving) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                    }
                },
                actions = {
                    if (type == TransactionType.EXPENSE && !fixed) {
                        TextButton(onClick = ::pickImages, enabled = !saving && !state.isRecognizing) {
                            Icon(Icons.Rounded.CropFree, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("识图")
                        }
                    }
                }
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp)) {
                val warning = error ?: if (amount == null && state.expression.isNotEmpty()) "请输入大于 0 的金额" else null
                if (warning != null) {
                    Text(warning, Modifier.padding(bottom = 6.dp), color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        if (amount != null) submit {
                            if (fixed) onSavePlan(state.toPlan(LocalDate.now()))
                            else onSave(draft.copy(amountMinor = amount))
                        }
                    },
                    enabled = !saving && !state.isRecognizing && amount != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                ) { Text(if (saving) "正在保存…" else "保存", style = MaterialTheme.typography.titleMedium) }
            }
        }
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
                .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (original == null && !draft.fromScreenshot) {
                LedgerSegments(TransactionType.entries.map { it.label }, type.ordinal, accent, Modifier.fillMaxWidth()) {
                    val next = TransactionType.entries[it]
                    viewModel.update(state.switchType(next, quickCategories(next, expenses, pinned).first()))
                }
            }
            state.bannerState?.let { banner ->
                Text(banner.message, style = MaterialTheme.typography.bodyMedium,
                    color = if (banner.tone == RecognizeBannerTone.ERROR) colors.error else accent)
            }
            EntryAmount(state.expression, draft.currency,
                onCurrency = { update(draft.copy(currency = it)) },
                onChange = { viewModel.update(state.copy(expression = it)) })
            if (type == TransactionType.EXPENSE && !draft.fromScreenshot && original == null) {
                LedgerSegments(listOf("普通支出", "固定支出"), if (fixed) 1 else 0, accent, Modifier.fillMaxWidth()) {
                    viewModel.update(state.copy(period = if (it == 1) state.period ?: RepeatPeriod.MONTHLY else null))
                }
            }
            Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth()) {
                    if (fixed) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("重复频率", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.width(18.dp))
                            LedgerSegments(RepeatPeriod.entries.map { it.label }, requireNotNull(state.period).ordinal,
                                accent, Modifier.weight(1f)) {
                                viewModel.update(state.copy(period = RepeatPeriod.entries[it]))
                            }
                        }
                    }
                    EntryRow(if (fixed) "起始时间" else "记录时间",
                        LedgerTimeFormatters.formatFullDateTime(draft.occurredAt).dropLast(3),
                        onClick = { focus.clearFocus(); showDate = true })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant.copy(alpha = .5f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EntryRow("分类", listOf(selected.primary, selected.secondary).filter(String::isNotBlank).joinToString(" · "),
                            modifier = Modifier.weight(1f),
                            badge = { CategoryIconBadge(selected.primary, selected.secondary, type, 30.dp) },
                            onClick = { focus.clearFocus(); showCategories = true })
                        IconButton(onClick = { onUpdatePins(togglePin(type, selected, pinned)) }) {
                            Icon(if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                                if (isPinned) "取消固定分类" else "固定到常用分类",
                                Modifier.size(19.dp), tint = if (isPinned) accent else colors.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { item ->
                            FilterChip(selected == item, onClick = { selectCategory(item.primary, item.secondary) },
                                label = { Text(item.label) })
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            OutlinedTextField(draft.merchant, { update(draft.copy(merchant = it)) },
                label = { Text("商户") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Rounded.Storefront, null) }, shape = MaterialTheme.shapes.large)
            OutlinedTextField(draft.note, { update(draft.copy(note = it)) },
                label = { Text("备注") }, maxLines = 4, modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Rounded.EditNote, null) }, shape = MaterialTheme.shapes.large)
            if (fixed) {
                Text(when {
                    original != null -> "修改从今天生效，已入账的账单不变。"
                    LedgerTimeFormatters.toLocalDate(draft.occurredAt) < LocalDate.now() ->
                        "起始时间已过，历史各期也会列为待确认。确认后才计入支出。"
                    else -> "保存后加入固定支出清单，到期确认后才计入支出。"
                }, Modifier.padding(vertical = 6.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (original != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { submit {
                            onSavePlan(original.copy(paused = !original.paused, activeFrom = LocalDate.now().toEpochDay()))
                        } }, enabled = !saving) { Text(if (original.paused) "恢复计划" else "暂停计划") }
                        TextButton(onClick = { deleting = true }, enabled = !saving) {
                            Text("删除计划", color = colors.error)
                        }
                    }
                }
            } else {
                if (!draft.fromScreenshot) {
                    TextButton(onClick = { showExtra = !showExtra }) {
                        Text("摘要与支付方式")
                        Icon(if (showExtra) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                    }
                }
                AnimatedVisibility(showExtra || draft.fromScreenshot) {
                    Column {
                        OutlinedTextField(draft.itemSummary, { update(draft.copy(itemSummary = it)) },
                            label = { Text("摘要") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large)
                        EntryRow("支付方式", draft.fundingAccount.ifBlank { "可选" },
                            onClick = { focus.clearFocus(); showMethod = true })
                    }
                }
            }
        }
    }
    if (showCategories) CategoryPickerSheet(type, selected.primary, selected.secondary,
        onCommit = ::selectCategory, onDismiss = { showCategories = false })
    if (showDate) DateTimeEditDialogs(draft.occurredAt,
        onConfirm = { update(draft.copy(occurredAt = it)) }, onDismiss = { showDate = false })
    if (showMethod) OptionLibraryBottomSheet(
        title = "支付方式", subtitle = null, defaultOptions = PaymentOptionDefaults.defaultPaymentMethods,
        customOptions = customPaymentMethods, selectedValue = draft.fundingAccount,
        inputPlaceholder = "添加方式，如招行尾号 1234", onSelect = { update(draft.copy(fundingAccount = it)) },
        onAddCustom = onAddCustomPaymentMethod, onRemoveCustom = onRemoveCustomPaymentMethod,
        onDismiss = { showMethod = false }
    )
    if (deleting && original != null) AlertDialog(onDismissRequest = { deleting = false },
        title = { Text("删除固定支出计划？") },
        text = { Text("删除「${original.title()}」的重复安排，保留已入账的账单。") },
        confirmButton = { TextButton(onClick = { deleting = false; submit { onRemovePlan(original) } }) { Text("删除计划") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } })
}

@Composable
private fun EntryRow(
    label: String, value: String, modifier: Modifier = Modifier,
    badge: @Composable () -> Unit = {}, onClick: () -> Unit
) {
    Row(modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp)
        .padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically) {
            badge()
            Text(value, style = MaterialTheme.typography.titleSmall)
        }
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryAmount(expression: String, currency: String, onCurrency: (String) -> Unit, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var currencyMenu by remember { mutableStateOf(false) }
    var calculation by rememberSaveable { mutableStateOf<String?>(null) }
    val style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold, color = colors.onSurface)
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            FilledTonalButton(onClick = { currencyMenu = true }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(MoneyFormatters.currencyChipLabel(currency))
                Icon(Icons.Rounded.ArrowDropDown, "切换币种", Modifier.size(18.dp))
            }
            CurrencyDropdownMenu(currencyMenu, currency, onCurrency) { currencyMenu = false }
        }
        BasicTextField(
            value = expression, onValueChange = { value ->
                val number = value.replace(',', '.')
                if (number.matches(Regex("[0-9]{0,17}([.][0-9]{0,2})?"))) onChange(number)
            },
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp).semantics { contentDescription = "金额" },
            singleLine = true, textStyle = style, cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            decorationBox = { input ->
                Box(Modifier.heightIn(min = 52.dp), contentAlignment = Alignment.CenterStart) {
                    if (expression.isEmpty()) Text("0.00", style = style, color = colors.outline)
                    input()
                }
            }
        )
        IconButton(onClick = { focus.clearFocus(); calculation = expression }) {
            Icon(Icons.Rounded.Calculate, "计算器", tint = colors.primary)
        }
    }
    calculation?.let { expr ->
        ModalBottomSheet(onDismissRequest = { calculation = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
                val scroll = rememberScrollState()
                LaunchedEffect(expr, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                Text(expr.ifEmpty { "0" }.replace('-', '−'), Modifier.horizontalScroll(scroll), style = style)
                val result = LedgerCalculator.evaluateToMinor(expr)
                Text(result?.let { "= ${MoneyFormatters.formatAmount(it, currency)}" } ?: "请输入大于 0 的金额",
                    Modifier.padding(vertical = 8.dp), color = colors.primary)
                EntryKeypad(expr, { calculation = it }, "完成", true) {
                    if (result != null && !expr.endsWith('+') && !expr.endsWith('-')) {
                        onChange(LedgerCalculator.formatMinor(result, currency))
                        calculation = null
                    }
                }
            }
        }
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
