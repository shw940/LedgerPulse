package com.solstice.ledger.feature.detail

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.CurrencyDropdownMenu
import com.solstice.ledger.core.design.EditableItemRow
import com.solstice.ledger.core.design.ExpenseItemsEditor
import com.solstice.ledger.core.design.categoryAccentColors
import com.solstice.ledger.core.design.categoryIcon
import com.solstice.ledger.core.design.hideSheetThen
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 单字段编辑共用确认动作。校验成功后收起抽屉，再提交按下「完成」时的值。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Any> DetailEditSheet(
    title: String?,
    onDismiss: () -> Unit,
    prepareValue: () -> T?,
    onConfirm: (T) -> Unit,
    content: @Composable ColumnScope.(done: () -> Unit) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var pendingValue by remember { mutableStateOf<T?>(null) }
    var dismissed by remember { mutableStateOf(false) }

    fun finishDismiss() {
        if (dismissed) return
        dismissed = true
        val confirmed = pendingValue
        pendingValue = null
        if (confirmed != null) onConfirm(confirmed)
        onDismiss()
    }

    fun done() {
        val value = prepareValue() ?: return
        pendingValue = value
        scope.hideSheetThen(sheetState, ::finishDismiss)
    }

    ModalBottomSheet(onDismissRequest = ::finishDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (title != null) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
            }
            content(::done)
            Button(
                onClick = ::done,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("完成")
            }
        }
    }
}

/** 金额 + 币种编辑抽屉（点击收据头金额进入）。 */
@Composable
internal fun AmountEditSheet(
    initialAmountMinor: Long,
    initialCurrency: String,
    onConfirm: (amountMinor: Long, currency: String) -> Unit,
    onDismiss: () -> Unit
) {
    val initialText = MoneyFormatters.formatPlainNumber(initialAmountMinor, initialCurrency)
    var amountValue by remember {
        mutableStateOf(TextFieldValue(initialText, selection = TextRange(0, initialText.length)))
    }
    var currency by remember { mutableStateOf(initialCurrency) }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showError by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }

    DetailEditSheet(
        title = "金额",
        onDismiss = onDismiss,
        prepareValue = {
            val minor = MoneyFormatters.parseMajorToMinor(amountValue.text)?.takeIf { it > 0L }
            showError = minor == null
            minor?.let { it to currency }
        },
        onConfirm = { (minor, code) -> onConfirm(minor, code) }
    ) { done ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(modifier = Modifier.padding(top = 8.dp)) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .height(56.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(onClickLabel = "选择币种") { showCurrencyMenu = true }
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = MoneyFormatters.currencyChipLabel(currency),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                CurrencyDropdownMenu(
                    expanded = showCurrencyMenu,
                    selectedCode = currency,
                    onSelect = { currency = it },
                    onDismissRequest = { showCurrencyMenu = false }
                )
            }
            OutlinedTextField(
                value = amountValue,
                onValueChange = {
                    amountValue = it
                    showError = false
                },
                label = { Text("金额") },
                isError = showError,
                supportingText = if (showError) {
                    { Text("请输入大于 0 的金额") }
                } else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { done() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
            )
        }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
}

/** 通用单字段文本编辑抽屉（商户、备注）。 */
@Composable
internal fun TextEditSheet(
    title: String,
    initialValue: String,
    placeholder: String,
    singleLine: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var value by remember {
        mutableStateOf(TextFieldValue(initialValue, selection = TextRange(initialValue.length)))
    }
    val focusRequester = remember { FocusRequester() }

    DetailEditSheet(
        title = title,
        onDismiss = onDismiss,
        prepareValue = { value.text.trim() },
        onConfirm = onConfirm
    ) { done ->
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            placeholder = { Text(placeholder) },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 3,
            maxLines = if (singleLine) 1 else 6,
            keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
            keyboardActions = if (singleLine) KeyboardActions(onDone = { done() }) else KeyboardActions.Default,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
}

/** 商品明细编辑抽屉：复用 ExpenseItemsEditor，空行在提交时自动过滤。 */
@Composable
internal fun ItemsEditSheet(
    initialItems: List<ExpenseItem>,
    appendEmptyRow: Boolean,
    currency: String,
    onConfirm: (List<ExpenseItem>) -> Unit,
    onDismiss: () -> Unit
) {
    var rows by remember {
        val existing = initialItems.map { EditableItemRow.fromExpenseItem(it) }
        mutableStateOf(if (appendEmptyRow || existing.isEmpty()) existing + EditableItemRow() else existing)
    }

    val initialFocusRowId = remember { if (appendEmptyRow) rows.last().id else null }

    DetailEditSheet(
        title = null,
        onDismiss = onDismiss,
        prepareValue = { rows.mapNotNull { it.toExpenseItemOrNull() } },
        onConfirm = onConfirm
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
        ) {
            ExpenseItemsEditor(
                rows = rows,
                onRowsChange = { update -> rows = update(rows) },
                currency = currency,
                initialFocusRowId = initialFocusRowId
            )
        }
    }
}

/** 点选即完成的单选抽屉（收支类型）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SingleChoiceSheet(
    title: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var pendingOption by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(false) }

    fun finishDismiss() {
        if (dismissed) return
        dismissed = true
        val chosen = pendingOption
        pendingOption = null
        if (chosen != null) onSelect(chosen)
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = ::finishDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
            )
            options.forEach { option ->
                val isSelected = option == selected
                ListItem(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .clip(MaterialTheme.shapes.large)
                        .clickable {
                            pendingOption = option
                            scope.hideSheetThen(sheetState, ::finishDismiss)
                        },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(option) },
                    trailingContent = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选择",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else null
                )
            }
        }
    }
}

/** 日期选定后在时间抽屉确认，同其他字段一样在收起后提交。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateTimeEditDialogs(
    epochMillis: Long,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val zone = ZoneId.systemDefault()
    val current = remember(epochMillis) { Instant.ofEpochMilli(epochMillis).atZone(zone) }
    var pendingDate by remember { mutableStateOf<LocalDate?>(null) }

    val chosenDate = pendingDate
    if (chosenDate == null) {
        val initialUtcMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtcMillis)
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedUtc = datePickerState.selectedDateMillis
                        pendingDate = if (selectedUtc != null) {
                            Instant.ofEpochMilli(selectedUtc).atZone(ZoneOffset.UTC).toLocalDate()
                        } else {
                            current.toLocalDate()
                        }
                    }
                ) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
        ) {
            DatePicker(state = datePickerState)
        }
    } else {
        val timePickerState = rememberTimePickerState(
            initialHour = current.hour,
            initialMinute = current.minute,
            is24Hour = true
        )
        DetailEditSheet(
            title = "选择时间",
            onDismiss = onDismiss,
            prepareValue = {
                chosenDate
                    .atTime(LocalTime.of(timePickerState.hour, timePickerState.minute))
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()
            },
            onConfirm = onConfirm
        ) {
            TimePicker(
                state = timePickerState,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            )
        }
    }
}

/**
 * 一/二级分类选择抽屉：点一级展开二级托盘；点二级即提交并收起；
 * 只选一级时点右上「完成」或下滑关闭都会提交当前选择。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CategoryPickerSheet(
    type: TransactionType,
    initialPrimary: String,
    initialSecondary: String,
    onCommit: (primary: String, secondary: String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val primaries = remember(type) { CategoryTaxonomy.categoriesFor(type) }
    val rows = remember(primaries) { primaries.chunked(4) }
    var selectedPrimary by remember { mutableStateOf(initialPrimary) }
    var selectedSecondary by remember { mutableStateOf(initialSecondary) }
    var expandedPrimary by remember { mutableStateOf<String?>(initialPrimary) }
    var committed by remember { mutableStateOf(false) }

    fun finish(primary: String, secondary: String) {
        if (!committed) {
            committed = true
            onCommit(primary, secondary)
            onDismiss()
        }
    }

    fun confirmSelection() {
        val primary = selectedPrimary
        val secondary = selectedSecondary
        scope.hideSheetThen(sheetState) { finish(primary, secondary) }
    }

    ModalBottomSheet(
        onDismissRequest = { finish(selectedPrimary, selectedSecondary) },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${type.label}分类",
                    style = MaterialTheme.typography.titleMedium
                )
                TextButton(onClick = ::confirmSelection) { Text("完成") }
            }

            rows.forEach { rowItems ->
                val expandedInRow = expandedPrimary?.takeIf {
                    it in rowItems && CategoryTaxonomy.subcategoriesFor(it, type).isNotEmpty()
                }
                var lastExpanded by remember(rowItems) { mutableStateOf<String?>(null) }
                if (expandedInRow != null) SideEffect { lastExpanded = expandedInRow }
                val renderedPrimary = expandedInRow ?: lastExpanded

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { cat ->
                        val isSelected = selectedPrimary == cat
                        val (pastelBg, pastelFg) = categoryAccentColors(cat, type)
                        val selectedBg = if (type == TransactionType.INCOME) {
                            LedgerSemanticColors.income()
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                        val selectedFg = if (type == TransactionType.INCOME) {
                            MaterialTheme.colorScheme.surface
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    if (selectedPrimary != cat) {
                                        selectedPrimary = cat
                                        selectedSecondary = ""
                                        expandedPrimary = cat
                                    } else {
                                        expandedPrimary = if (expandedPrimary == cat) null else cat
                                    }
                                }
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) selectedBg else pastelBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = categoryIcon(cat, if (isSelected) selectedSecondary else "", type),
                                    contentDescription = cat,
                                    tint = if (isSelected) selectedFg else pastelFg,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Text(
                                text = cat,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1
                            )
                        }
                    }
                    repeat(4 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }

                AnimatedVisibility(
                    visible = expandedInRow != null,
                    enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.fadeSpec()),
                    exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.fadeSpec())
                ) {
                    val primary = renderedPrimary ?: return@AnimatedVisibility
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    ) {
                        AnimatedContent(
                            targetState = primary,
                            transitionSpec = {
                                fadeIn(LedgerMotion.fadeSpec()) togetherWith fadeOut(LedgerMotion.fadeSpec()) using
                                    SizeTransform { _, _ -> LedgerMotion.sizeChange }
                            },
                            label = "detailSubcategories"
                        ) { activeP ->
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CategoryTaxonomy.subcategoriesFor(activeP, type).forEach { sub ->
                                    val subSelected = selectedPrimary == activeP && selectedSecondary == sub
                                    FilterChip(
                                        selected = subSelected,
                                        enabled = activeP == expandedInRow,
                                        onClick = {
                                            selectedPrimary = activeP
                                            if (subSelected) {
                                                selectedSecondary = ""
                                            } else {
                                                selectedSecondary = sub
                                                confirmSelection()
                                            }
                                        },
                                        leadingIcon = if (subSelected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                                                )
                                            }
                                        } else null,
                                        label = { Text(sub) }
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

/**
 * 标准 MD3 底部抽屉选择器（购买平台 & 支付方式）：点选即提交并收起；
 * 支持新增 / 删除自定义项（永久保存到本地）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun OptionLibraryBottomSheet(
    title: String,
    subtitle: String?,
    defaultOptions: List<String>,
    customOptions: List<String>,
    selectedValue: String,
    inputPlaceholder: String,
    onSelect: (String) -> Unit,
    onAddCustom: (String) -> Unit,
    onRemoveCustom: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var newOptionText by remember { mutableStateOf("") }
    val customOnly = remember(defaultOptions, customOptions) {
        customOptions.filter { it !in defaultOptions }
    }
    var pendingChoice by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var dismissed by remember { mutableStateOf(false) }

    fun finishDismiss() {
        if (dismissed) return
        dismissed = true
        val chosen = pendingChoice
        pendingChoice = null
        if (chosen != null) {
            if (chosen.second) onAddCustom(chosen.first)
            onSelect(chosen.first)
        }
        onDismiss()
    }

    fun choose(value: String, addToLibrary: Boolean = false) {
        pendingChoice = value to addToLibrary
        scope.hideSheetThen(sheetState, ::finishDismiss)
    }

    fun commitNew() {
        val clean = newOptionText.trim()
        if (clean.isNotBlank()) {
            choose(clean, addToLibrary = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = ::finishDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (selectedValue.isNotBlank()) {
                    TextButton(onClick = { choose("") }) {
                        Text("清空")
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                defaultOptions.forEach { opt ->
                    val isSelected = selectedValue == opt
                    FilterChip(
                        selected = isSelected,
                        onClick = { choose(opt) },
                        leadingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                                )
                            }
                        } else null,
                        label = { Text(opt) }
                    )
                }
            }

            if (customOnly.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "我的自定义",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(LedgerMotion.sizeChange)
                    ) {
                        customOnly.forEach { opt ->
                            val isSelected = selectedValue == opt
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                InputChip(
                                    selected = isSelected,
                                    modifier = Modifier.weight(1f, fill = false),
                                    onClick = { choose(opt) },
                                    label = { Text(opt) },
                                    leadingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(FilterChipDefaults.IconSize)
                                            )
                                        }
                                    } else null
                                )
                                IconButton(
                                    onClick = { onRemoveCustom(opt) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "删除 $opt",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newOptionText,
                    onValueChange = { newOptionText = it },
                    placeholder = { Text(inputPlaceholder) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { commitNew() }),
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = { commitNew() },
                    enabled = newOptionText.isNotBlank(),
                    modifier = Modifier.height(52.dp)
                ) {
                    Text("添加")
                }
            }
        }
    }
}
