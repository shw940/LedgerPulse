package com.solstice.ledger.ui.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.analytics.ExpenseSearchEngine
import com.solstice.ledger.domain.analytics.ExpenseSearchFilter
import com.solstice.ledger.domain.analytics.ExpenseSearchResult
import com.solstice.ledger.domain.analytics.ExpenseSortOrder
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.ui.components.CategoryIconBadge
import com.solstice.ledger.ui.components.MultiEvidenceBadge
import com.solstice.ledger.ui.components.hideSheetThen
import com.solstice.ledger.ui.home.expenseRowSubtitle
import com.solstice.ledger.ui.home.expenseRowTitle
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class FilterPickerType { CATEGORY, PLATFORM, PAYMENT_METHOD, SORT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    expenses: List<Expense>,
    onBack: () -> Unit,
    onExpenseClick: (Long) -> Unit,
    initialFilter: ExpenseSearchFilter = ExpenseSearchFilter()
) {
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var activePicker by remember { mutableStateOf<FilterPickerType?>(null) }
    val focusRequester = remember { FocusRequester() }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    if (!initialFilter.hasActiveFilters) {
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }

    val availablePlatforms = remember(expenses) {
        expenses.map { it.purchasePlatform.trim() }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val availablePaymentMethods = remember(expenses) {
        expenses.map { it.paymentMethodDisplay().trim() }.filter { it.isNotBlank() }.distinct().sorted()
    }

    val query = filter.query.trim()
    var debouncedQuery by remember(initialFilter) { mutableStateOf(initialFilter.query.trim()) }
    LaunchedEffect(query) {
        if (query != debouncedQuery) {
            delay(100L)
            debouncedQuery = query
        }
    }
    val searchFilter = filter.copy(query = debouncedQuery)
    val result by produceState<ExpenseSearchResult?>(null, expenses, searchFilter) {
        value = withContext(Dispatchers.Default) {
            ExpenseSearchEngine.search(expenses, searchFilter)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text("搜索账单") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    AnimatedVisibility(
                        visible = filter.hasActiveFilters,
                        enter = fadeIn(LedgerMotion.fadeSpec()),
                        exit = fadeOut(LedgerMotion.fadeSpec())
                    ) {
                        TextButton(onClick = { filter = ExpenseSearchFilter() }) {
                            Text("重置")
                        }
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            // MD3 无边框胶囊搜索条（Google 官方 SearchBar 样式）
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .heightIn(min = 52.dp)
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
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    BasicTextField(
                        value = filter.query,
                        onValueChange = { q -> filter = filter.copy(query = q) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (filter.query.isEmpty()) {
                                    Text(
                                        text = "搜索商户、商品或备注",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f).focusRequester(focusRequester)
                    )
                    if (filter.query.isNotEmpty()) {
                        IconButton(onClick = { filter = filter.copy(query = "") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除搜索词",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Spacer(Modifier.width(10.dp))
                    }
                }
            }

            // 筛选与排序 Chip 栏（选中态含勾选图标作为非颜色区分）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SearchFilterChip(
                    selected = filter.transactionType != null,
                    label = filter.transactionType?.label ?: "全部收支",
                    onClick = {
                        val next = when (filter.transactionType) {
                            null -> TransactionType.EXPENSE
                            TransactionType.EXPENSE -> TransactionType.INCOME
                            TransactionType.INCOME -> null
                        }
                        filter = filter.copy(transactionType = next, categoryPrimary = null)
                    }
                )

                SearchFilterChip(
                    selected = filter.onlyCurrentMonth,
                    label = if (filter.onlyCurrentMonth) "仅本月" else "全部时间",
                    onClick = { filter = filter.copy(onlyCurrentMonth = !filter.onlyCurrentMonth) }
                )

                SearchFilterChip(
                    selected = filter.categoryPrimary != null,
                    label = filter.categoryPrimary ?: "分类",
                    onClick = { activePicker = FilterPickerType.CATEGORY }
                )

                if (availablePlatforms.isNotEmpty()) {
                    SearchFilterChip(
                        selected = filter.purchasePlatform != null,
                        label = filter.purchasePlatform ?: "购买平台",
                        onClick = { activePicker = FilterPickerType.PLATFORM }
                    )
                }

                if (availablePaymentMethods.isNotEmpty()) {
                    SearchFilterChip(
                        selected = filter.paymentMethod != null,
                        label = filter.paymentMethod ?: "支付方式",
                        onClick = { activePicker = FilterPickerType.PAYMENT_METHOD }
                    )
                }

                SearchFilterChip(
                    selected = filter.sortOrder != ExpenseSortOrder.TIME_DESC,
                    label = filter.sortOrder.label,
                    onClick = { activePicker = FilterPickerType.SORT }
                )
            }

            // 结果汇总条
            val currentResult = result ?: return@Column
            val expenseTotals = currentResult.expenseTotalByCurrency
            val incomeTotals = currentResult.incomeTotalByCurrency
            val incomeColor = LedgerSemanticColors.income()
            val totalText = remember(expenseTotals, incomeTotals, incomeColor) {
                buildAnnotatedString {
                    if (expenseTotals.isNotEmpty()) {
                        append("支出 ")
                        append(formatSearchTotals(expenseTotals, TransactionType.EXPENSE))
                    }
                    if (incomeTotals.isNotEmpty()) {
                        if (expenseTotals.isNotEmpty()) append(" · ")
                        withStyle(SpanStyle(color = incomeColor)) {
                            append("收入 ")
                            append(formatSearchTotals(incomeTotals, TransactionType.INCOME))
                        }
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "共 ${currentResult.expenses.size} 笔",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp)
                )
                if (totalText.isNotBlank()) {
                    Text(
                        text = totalText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }

            if (currentResult.expenses.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = "未找到匹配账单",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (filter.hasActiveFilters) {
                        Text(
                            text = "试试更换关键词或点击右上角重置筛选",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                // 连续分组表面容器 + 原生 MD3 ListItem（保持 LazyColumn 虚拟化性能）
                val lastIdx = currentResult.expenses.lastIndex
                val sectionColor = MaterialTheme.colorScheme.surfaceContainer
                LazyColumn(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)
                ) {
                    itemsIndexed(currentResult.expenses, key = { _, item -> item.id }) { idx, expense ->
                        val shape = when {
                            lastIdx == 0 -> RoundedCornerShape(16.dp)
                            idx == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                            idx == lastIdx -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
                            else -> RoundedCornerShape(0.dp)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateItem(
                                    fadeInSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                                    placementSpec = LedgerMotion.itemPlacement,
                                    fadeOutSpec = LedgerMotion.fadeSpec()
                                )
                                .clip(shape)
                                .background(sectionColor)
                        ) {
                            SearchExpenseListItem(
                                expense = expense,
                                onClick = { onExpenseClick(expense.id) }
                            )
                            if (idx < lastIdx) {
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
        }
    }

    val picker = activePicker
    if (picker != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()

        fun select(update: (ExpenseSearchFilter) -> ExpenseSearchFilter) {
            filter = update(filter)
            scope.hideSheetThen(sheetState) { activePicker = null }
        }

        ModalBottomSheet(
            sheetState = sheetState,
            onDismissRequest = { activePicker = null }
        ) {
            when (picker) {
                FilterPickerType.CATEGORY -> OptionPickerSheet(
                    title = "筛选分类",
                    options = listOf("全部分类") + when (filter.transactionType) {
                        TransactionType.EXPENSE -> CategoryTaxonomy.expenseCategories
                        TransactionType.INCOME -> CategoryTaxonomy.incomeCategories
                        null -> (CategoryTaxonomy.expenseCategories + CategoryTaxonomy.incomeCategories).distinct()
                    },
                    selected = filter.categoryPrimary ?: "全部分类",
                    onSelect = { chosen ->
                        select { it.copy(categoryPrimary = if (chosen == "全部分类") null else chosen) }
                    }
                )
                FilterPickerType.PLATFORM -> OptionPickerSheet(
                    title = "筛选购买平台",
                    options = listOf("全部平台") + availablePlatforms,
                    selected = filter.purchasePlatform ?: "全部平台",
                    onSelect = { chosen ->
                        select { it.copy(purchasePlatform = if (chosen == "全部平台") null else chosen) }
                    }
                )
                FilterPickerType.PAYMENT_METHOD -> OptionPickerSheet(
                    title = "筛选支付方式",
                    options = listOf("全部方式") + availablePaymentMethods,
                    selected = filter.paymentMethod ?: "全部方式",
                    onSelect = { chosen ->
                        select { it.copy(paymentMethod = if (chosen == "全部方式") null else chosen) }
                    }
                )
                FilterPickerType.SORT -> OptionPickerSheet(
                    title = "排序方式",
                    options = ExpenseSortOrder.entries.map { it.label },
                    selected = filter.sortOrder.label,
                    onSelect = { chosen ->
                        val nextOrder = ExpenseSortOrder.entries.first { it.label == chosen }
                        select { it.copy(sortOrder = nextOrder) }
                    }
                )
            }
        }
    }
}

private fun formatSearchTotals(totals: Map<String, Long>, type: TransactionType): String =
    totals.entries.sortedBy { if (it.key == "CNY") "" else it.key }
        .joinToString(" · ") { (currency, sum) ->
            if (type == TransactionType.INCOME) {
                MoneyFormatters.formatSignedAmount(sum, currency, type)
            } else {
                MoneyFormatters.formatAmount(sum, currency)
            }
        }

@Composable
private fun SearchFilterChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                )
            }
        } else null,
        label = { Text(label) }
    )
}

@Composable
private fun OptionPickerSheet(
    title: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            contentPadding = PaddingValues(bottom = 28.dp),
            modifier = Modifier.height((options.size * 56).coerceIn(140, 360).dp)
        ) {
            itemsIndexed(options, key = { _, opt -> opt }) { idx, opt ->
                val isSelected = opt == selected
                ListItem(
                    headlineContent = {
                        Text(
                            text = opt,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal
                        )
                    },
                    trailingContent = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选中",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else null,
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { onSelect(opt) }
                )
                if (idx < options.lastIndex) {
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

@Composable
private fun SearchExpenseListItem(
    expense: Expense,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = expenseRowTitle(expense),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                MultiEvidenceBadge(count = expense.evidenceCount)
            }
        },
        supportingContent = {
            Text(
                text = expenseRowSubtitle(expense, withDate = true),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            CategoryIconBadge(
                primary = expense.categoryPrimary,
                secondary = expense.categorySecondary,
                type = expense.transactionType,
                size = 40.dp
            )
        },
        trailingContent = {
            Text(
                text = MoneyFormatters.formatSignedAmount(
                    amountMinor = expense.amountMinor,
                    currency = expense.currency,
                    type = expense.transactionType
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (expense.transactionType == TransactionType.INCOME) {
                    LedgerSemanticColors.income()
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}
