package com.solstice.ledger.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextAlign
import com.solstice.ledger.core.design.LedgerTotal
import com.solstice.ledger.core.design.SettingsButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.core.design.AnimatedMoneyText
import com.solstice.ledger.core.design.CategoryIconBadge
import com.solstice.ledger.core.design.DirectionalSlideContent
import com.solstice.ledger.core.design.MonthPickerSheet
import com.solstice.ledger.core.design.MultiEvidenceBadge
import com.solstice.ledger.core.design.expenseRowSubtitle
import com.solstice.ledger.core.design.expenseRowTitle
import com.solstice.ledger.core.design.rememberLedgerHaptics
import com.solstice.ledger.core.design.theme.LedgerMotion
import com.solstice.ledger.core.design.theme.LedgerSemanticColors
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.FailedNotificationItem
import com.solstice.ledger.core.model.LedgerTimeFormatters
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.PipelineOutcome
import com.solstice.ledger.core.model.TransactionEvidence
import com.solstice.ledger.core.model.TransactionType
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** 手动记一笔保存成功后回流到明细首页的事件。 */
data class RecordedExpenseEvent(
    val expenseId: Long,
    /** Snackbar 文案中的金额，如「−¥18.90」/「+¥200.00」 */
    val amountText: String,
    /** 账单发生时间：首页据此切到该月份，确保新账单可见 */
    val occurredAt: Long
)

private sealed class InlineInboxItem {
    abstract val sortTime: Long
    abstract val itemKey: String

    data class Failed(val item: FailedNotificationItem) : InlineInboxItem() {
        override val sortTime: Long = item.failedAt
        override val itemKey: String = "failed_${item.id}"
    }

    data class Pending(val evidence: TransactionEvidence) : InlineInboxItem() {
        override val sortTime: Long = evidence.receivedAt
        override val itemKey: String = "pending_${evidence.id}"
    }
}

/** 流水区扁平条目：日分组头 + 逐行账单（每行独立 Lazy item，增删可单独做位移动画）。 */
private sealed class DayEntry {
    abstract val key: String

    data class Header(
        val date: LocalDate,
        val expenseMinor: Long,
        val incomeMinor: Long
    ) : DayEntry() {
        override val key: String = "day_$date"
    }

    data class Row(
        val expense: Expense,
        val isLast: Boolean
    ) : DayEntry() {
        override val key: String = "exp_${expense.id}"
    }
}

private data class MonthSummary(
    val currency: String,
    val expenseMinor: Long,
    val incomeMinor: Long
) {
    val balanceMinor: Long get() = incomeMinor - expenseMinor
}

private fun filterMonth(expenses: List<Expense>, month: YearMonth): List<Expense> {
    val (start, end) = LedgerTimeFormatters.monthRangeMillis(month)
    return expenses.filter { it.occurredAt in start until end }
}

private fun summarize(monthExpenses: List<Expense>): MonthSummary {
    val currencies = monthExpenses.map { it.currency }.distinct()
    val currency = if (currencies.isEmpty() || "CNY" in currencies) "CNY" else currencies.first()
    var expense = 0L
    var income = 0L
    monthExpenses.forEach {
        if (it.currency != currency) return@forEach
        if (it.transactionType == TransactionType.INCOME) income += it.amountMinor else expense += it.amountMinor
    }
    return MonthSummary(currency, expense, income)
}

private val dayHeaderFormatter = DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)

private fun dayHeaderText(date: LocalDate, today: LocalDate): String {
    val base = date.format(dayHeaderFormatter)
    return when (date) {
        today -> "今天 · $base"
        today.minusDays(1) -> "昨天 · $base"
        else -> base
    }
}

private const val DELETE_THRESHOLD_FRACTION = 0.35f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    selectedMonth: YearMonth,
    onSelectMonth: (YearMonth) -> Unit,
    recordedEvents: Flow<RecordedExpenseEvent>,
    expenses: List<Expense>,
    pendingEvidences: List<TransactionEvidence>,
    failedItems: List<FailedNotificationItem>,
    onOpenSettings: () -> Unit,
    settingsBadge: Boolean,
    monthlyBudgetMinor: Long,
    onExpenseClick: (Long) -> Unit,
    onOpenSearch: () -> Unit,
    onReadSources: suspend (Long) -> List<String>,
    onMergePending: suspend (evidenceId: Long, target: Expense, amount: Long?) -> Expense?,
    onCreateNewFromPending: suspend (evidenceId: Long) -> Long?,
    onIgnorePending: suspend (evidenceId: Long) -> Unit,
    onRetryFailed: suspend (failedId: Long) -> PipelineOutcome,
    onDeleteFailed: suspend (failedId: Long) -> Unit,
    onUpdateMonthlyBudget: (Long) -> Unit,
    onDeleteExpense: suspend (expenseId: Long) -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false
) {
    val latestMonth by rememberUpdatedState(selectedMonth)
    val latestOnSelectMonth by rememberUpdatedState(onSelectMonth)
    val currentMonth = YearMonth.now()
    val today = LocalDate.now()

    var showInbox by rememberSaveable { mutableStateOf(false) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var pickCandidateForEvidence by remember { mutableStateOf<TransactionEvidence?>(null) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var showMonthPicker by remember { mutableStateOf(false) }

    // 左滑删除后先在 UI 中乐观隐藏，Snackbar 结束（未撤销）后才真正删除
    var pendingDeleteIds by remember { mutableStateOf(emptySet<Long>()) }
    var highlightId by remember { mutableStateOf<Long?>(null) }
    var scrollToId by remember { mutableStateOf<Long?>(null) }

    val latestOnDeleteExpense by rememberUpdatedState(onDeleteExpense)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }

    val visibleExpenses = remember(expenses, pendingDeleteIds) {
        if (pendingDeleteIds.isEmpty()) expenses else expenses.filter { it.id !in pendingDeleteIds }
    }
    // 已真正删除（数据源中已不存在）的 id 从隐藏集合中清理
    LaunchedEffect(expenses) {
        if (pendingDeleteIds.isNotEmpty()) {
            val ids = expenses.mapTo(HashSet()) { it.id }
            val pruned = pendingDeleteIds.filterTo(HashSet()) { it in ids }
            if (pruned.size != pendingDeleteIds.size) pendingDeleteIds = pruned
        }
    }

    val monthExpenses = remember(visibleExpenses, selectedMonth) { filterMonth(visibleExpenses, selectedMonth) }
    val summary = remember(monthExpenses) { summarize(monthExpenses) }
    val primaryCurrency = summary.currency
    val expenseById = remember(expenses) { expenses.associateBy { it.id } }

    // 置顶队列：失败账单与待确认账单按时间倒序混合排列，不受月份筛选影响
    val inboxItems = remember(failedItems, pendingEvidences) {
        (failedItems.map { InlineInboxItem.Failed(it) } + pendingEvidences.map { InlineInboxItem.Pending(it) })
            .sortedByDescending { it.sortTime }
    }
    LaunchedEffect(inboxItems.isEmpty()) {
        if (inboxItems.isEmpty()) showInbox = false
    }
    val dayEntries = remember(monthExpenses, primaryCurrency) {
        buildList {
            monthExpenses
                .groupBy { LedgerTimeFormatters.toLocalDate(it.occurredAt) }
                .entries
                .sortedByDescending { it.key }
                .forEach { (date, dayList) ->
                    var dayExpense = 0L
                    var dayIncome = 0L
                    for (item in dayList) {
                        if (item.currency != primaryCurrency) continue
                        if (item.transactionType == TransactionType.INCOME) dayIncome += item.amountMinor else dayExpense += item.amountMinor
                    }
                    add(DayEntry.Header(date, dayExpense, dayIncome))
                    dayList.forEachIndexed { idx, e ->
                        add(DayEntry.Row(e, isLast = idx == dayList.lastIndex))
                    }
                }
        }
    }
    val leadingItemCount = if (inboxItems.isEmpty()) 1 else 2

    // 切换月份时列表回到顶部（返回本页恢复的滚动位置不受影响）
    var lastMonthKey by rememberSaveable { mutableStateOf(selectedMonth.toString()) }
    LaunchedEffect(selectedMonth) {
        val key = selectedMonth.toString()
        if (key != lastMonthKey) {
            lastMonthKey = key
            listState.scrollToItem(0)
        }
    }

    // 记一笔回流：切到该账单所在月份 + 高亮 + Snackbar「已记录 −¥xx · 撤销」
    LaunchedEffect(recordedEvents) {
        recordedEvents.collect { event ->
            val month = YearMonth.from(LedgerTimeFormatters.toLocalDate(event.occurredAt))
            if (latestMonth != month) {
                latestOnSelectMonth(month)
            }
            highlightId = event.expenseId
            scrollToId = event.expenseId
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = "已记录 ${event.amountText}",
                actionLabel = "撤销",
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) {
                if (highlightId == event.expenseId) highlightId = null
                withContext(NonCancellable) {
                    runCatching { latestOnDeleteExpense(event.expenseId) }
                }
            }
        }
    }

    LaunchedEffect(scrollToId, dayEntries, leadingItemCount) {
        val id = scrollToId ?: return@LaunchedEffect
        val idx = dayEntries.indexOfFirst { it is DayEntry.Row && it.expense.id == id }
        if (idx < 0) return@LaunchedEffect
        val key = "exp_$id"
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.key == key }
        if (!visible) {
            listState.animateScrollToItem(leadingItemCount + idx)
        }
        scrollToId = null
    }

    fun highlightExpense(id: Long, occurredAt: Long) {
        val month = YearMonth.from(LedgerTimeFormatters.toLocalDate(occurredAt))
        if (month == latestMonth && id !in pendingDeleteIds) {
            highlightId = id
            scrollToId = id
        }
    }

    fun resolveReview(ev: TransactionEvidence, target: Expense?, amount: Long?, separate: Boolean = false) {
        pickCandidateForEvidence = null
        showInbox = false
        scope.launch {
            busyKey = "pending_${ev.id}"
            try {
                when {
                    target != null -> {
                        val updated = onMergePending(ev.id, target, amount)
                        if (updated == null) snackbarHostState.showSnackbar("原账单已变化，请重新核对")
                        else {
                            highlightExpense(target.id, updated.occurredAt)
                            snackbarHostState.showSnackbar(if (ev.isRefund) "已抵扣原支出" else "已合并到账单")
                        }
                    }
                    separate -> onCreateNewFromPending(ev.id)?.let {
                        highlightExpense(it, ev.occurredAt)
                        snackbarHostState.showSnackbar("已另记一笔")
                    }
                    else -> onIgnorePending(ev.id)
                }
            } finally {
                busyKey = null
            }
        }
    }

    fun requestDelete(expense: Expense) {
        if (expense.id in pendingDeleteIds) return
        if (highlightId == expense.id) highlightId = null
        snackbarHostState.currentSnackbarData?.dismiss()
        pendingDeleteIds = pendingDeleteIds + expense.id
        scope.launch {
            var result = SnackbarResult.Dismissed
            try {
                result = snackbarHostState.showSnackbar(
                    message = "已删除",
                    actionLabel = "撤销",
                    duration = SnackbarDuration.Long
                )
            } finally {
                if (result == SnackbarResult.ActionPerformed) {
                    pendingDeleteIds = pendingDeleteIds - expense.id
                    highlightExpense(expense.id, expense.occurredAt)
                } else {
                    // 即使页面已离开（协程被取消）也要完成删除
                    withContext(NonCancellable) {
                        runCatching { latestOnDeleteExpense(expense.id) }
                    }
                }
            }
        }
    }

    val swipeThresholdPx = with(density) { 72.dp.toPx() }

    val colors = MaterialTheme.colorScheme
    val tint = lerp(colors.surfaceContainer, colors.primary, .085f)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.surfaceContainer,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().background(tint)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BoxWithConstraints(Modifier.weight(1f)) {
                    val small = maxWidth < 170.dp * density.fontScale
                    Column(
                        Modifier.clip(MaterialTheme.shapes.medium).clickable { showMonthPicker = true }
                            .heightIn(min = 48.dp).padding(start = 8.dp, end = 4.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DirectionalSlideContent(target = selectedMonth, modifier = Modifier.weight(1f, fill = false)) { m ->
                                Text(
                                    LedgerTimeFormatters.formatMonth(m),
                                    style = if (small || collapsed) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Icon(Icons.Rounded.ArrowDropDown, "选择月份", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                        }
                        AnimatedVisibility(visible = collapsed, enter = fadeIn(), exit = fadeOut()) {
                            Text("支出 ${MoneyFormatters.formatAmount(summary.expenseMinor, primaryCurrency)}",
                                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (selectedMonth != currentMonth) {
                    IconButton(onClick = { onSelectMonth(currentMonth) }) {
                        Icon(Icons.Rounded.Today, "回本月", tint = colors.primary)
                    }
                }
                IconButton(onClick = onOpenSearch) { Icon(Icons.Rounded.Search, "搜索账单", Modifier.size(22.dp)) }
                SettingsButton(settingsBadge, onOpenSettings)
            }
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                // 左右滑动翻月：横向滑过 72dp 才生效，纵向滚动与行内左滑删除优先
                .pointerInput(Unit) {
                    var dragX = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dragX = 0f },
                        onDragCancel = { dragX = 0f },
                        onDragEnd = {
                            val month = latestMonth
                            when {
                                dragX <= -swipeThresholdPx -> latestOnSelectMonth(month.plusMonths(1))
                                dragX >= swipeThresholdPx -> latestOnSelectMonth(month.minusMonths(1))
                            }
                            dragX = 0f
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            dragX += amount
                        }
                    )
                },
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            // 1. 月度头卡：本月支出 → 收入 │ 结余 → 预算
            item(key = "hero") {
                MonthSummaryHeader(
                    tint = tint,
                    month = selectedMonth,
                    expenses = visibleExpenses,
                    budgetMinor = monthlyBudgetMinor,
                    isLoading = isLoading,
                    onEditBudget = { showBudgetDialog = true }
                )
            }

            if (inboxItems.isNotEmpty()) {
                item(key = "inbox") {
                    val labels = remember(pendingEvidences, failedItems, expenseById) {
                        buildList {
                            if (pendingEvidences.isNotEmpty()) add(when {
                                pendingEvidences.any { ev -> !ev.isRefund && ev.candidateExpenseIds.any { id ->
                                    expenseById[id]?.let { it.amountMinor != ev.amountMinor } == true
                                } } -> "金额待确认"
                                pendingEvidences.all { it.isRefund } -> "退款待核对"
                                else -> "账单待确认"
                            })
                            if (failedItems.isNotEmpty()) add("识别失败")
                        }.joinToString(" · ")
                    }
                    InboxSummary(inboxItems.size, labels) { showInbox = true }
                }
            }

            if (!isLoading && dayEntries.isEmpty()) {
                item(key = "empty") {
                    HomeEmptyState(
                        text = if (selectedMonth == currentMonth) "本月还没有记录" else "${selectedMonth.monthValue}月没有记录",
                        modifier = Modifier.animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                            placementSpec = null,
                            fadeOutSpec = null
                        )
                    )
                }
            } else {
                items(
                    items = dayEntries,
                    key = { it.key },
                    contentType = { if (it is DayEntry.Header) "header" else "row" }
                ) { entry ->
                    val animModifier = Modifier.animateItem(
                        fadeInSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                        placementSpec = LedgerMotion.itemPlacement,
                        fadeOutSpec = LedgerMotion.fadeSpec()
                    )
                    when (entry) {
                        is DayEntry.Header -> DayGroupHeader(
                            text = dayHeaderText(entry.date, today),
                            isToday = entry.date == today,
                            expenseMinor = entry.expenseMinor,
                            incomeMinor = entry.incomeMinor,
                            currency = primaryCurrency,
                            modifier = animModifier
                        )

                        is DayEntry.Row -> {
                            SwipeableExpenseRow(
                                expense = entry.expense,
                                showDivider = !entry.isLast,
                                highlighted = highlightId == entry.expense.id,
                                onClick = { onExpenseClick(entry.expense.id) },
                                onDelete = { requestDelete(entry.expense) },
                                onHighlightShown = {
                                    if (highlightId == entry.expense.id) highlightId = null
                                },
                                modifier = animModifier
                            )
                        }
                    }
                }
            }
        }
    }

    if (showInbox && pickCandidateForEvidence == null && inboxItems.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { showInbox = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceContainer
        ) {
            Text("待处理 ${inboxItems.size} 笔", Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                items(inboxItems, key = { it.itemKey }) { entry ->
                    val itemModifier = Modifier
                        .padding(top = 12.dp)
                        .animateItem(
                            fadeInSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                            placementSpec = LedgerMotion.itemPlacement,
                            fadeOutSpec = LedgerMotion.fadeSpec()
                        )
                    when (entry) {
                        is InlineInboxItem.Failed -> {
                            val item = entry.item
                            InlineFailedBanner(
                                item = item,
                                isBusy = busyKey == entry.itemKey,
                                modifier = itemModifier,
                                onRetry = {
                                    showInbox = false
                                    scope.launch {
                                        busyKey = entry.itemKey
                                        try {
                                            val res = onRetryFailed(item.id)
                                            val msg = when (res) {
                                                is PipelineOutcome.CreatedNew -> "已入账"
                                                is PipelineOutcome.MatchedExisting -> "已自动合并"
                                                is PipelineOutcome.PendingReview -> "需确认归属"
                                                is PipelineOutcome.IgnoredNonExpense -> "无需自动记账，已移除"
                                                is PipelineOutcome.FailedQueued -> "重试失败：${res.errorMessage}"
                                                else -> "已处理"
                                            }
                                            snackbarHostState.showSnackbar(msg)
                                        } finally {
                                            busyKey = null
                                        }
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        busyKey = entry.itemKey
                                        try {
                                            onDeleteFailed(item.id)
                                        } finally {
                                            busyKey = null
                                        }
                                    }
                                }
                            )
                        }

                        is InlineInboxItem.Pending -> {
                            val ev = entry.evidence
                            val candidates = ev.candidateExpenseIds.mapNotNull { expenseById[it] }
                            InlinePendingBanner(
                                evidence = ev,
                                candidates = candidates,
                                isBusy = busyKey == entry.itemKey,
                                modifier = itemModifier,
                                onMergeClick = { pickCandidateForEvidence = ev },
                                onCreateNew = { resolveReview(ev, null, null, separate = true) },
                                onIgnore = { resolveReview(ev, null, null) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showMonthPicker) {
        val maxPickerMonth = if (selectedMonth > currentMonth) selectedMonth else currentMonth
        MonthPickerSheet(
            selected = selectedMonth,
            maxMonth = maxPickerMonth,
            onSelect = onSelectMonth,
            onDismiss = { showMonthPicker = false }
        )
    }

    if (showBudgetDialog) {
        BudgetEditDialog(
            initialMinor = monthlyBudgetMinor,
            onDismiss = { showBudgetDialog = false },
            onSave = { newMinor ->
                onUpdateMonthlyBudget(newMinor)
                showBudgetDialog = false
            }
        )
    }

    pickCandidateForEvidence?.let { evidence ->
        PendingReviewSheet(
            evidence = evidence,
            expenses = remember(expenses, pendingDeleteIds) { expenses.filterNot { it.id in pendingDeleteIds } },
            readSources = onReadSources,
            onDismiss = { pickCandidateForEvidence = null },
            onMerge = { target, amount -> resolveReview(evidence, target, amount) },
            onSeparate = { resolveReview(evidence, null, null, separate = true) },
            onIgnore = { resolveReview(evidence, null, null) }
        )
    }
}

@Composable
private fun InboxSummary(count: Int, labels: String, onClick: () -> Unit) {
    val base = MaterialTheme.colorScheme.surfaceContainer
    val dark = base.luminance() < .5f
    val ink = if (dark) Color(0xFFFFCF8B) else Color(0xFF984600)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp),
        color = lerp(base, Color(0xFFFFA324), if (dark) .15f else .12f), contentColor = ink,
        shape = RoundedCornerShape(14.dp), onClick = onClick
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Rounded.Inbox, null, Modifier.size(18.dp))
            Text("待处理 $count 笔", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(labels, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MonthSummaryHeader(
    tint: Color,
    month: YearMonth,
    expenses: List<Expense>,
    budgetMinor: Long,
    isLoading: Boolean,
    onEditBudget: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp))
            .background(Brush.verticalGradient(listOf(tint, MaterialTheme.colorScheme.surface)))
    ) {
        DirectionalSlideContent(target = month) { m ->
            val summary = remember(expenses, m) { summarize(filterMonth(expenses, m)) }
            val isCurrent = m == YearMonth.now()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(LedgerMotion.sizeChange)
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 10.dp)
            ) {
                Text(
                    text = if (isCurrent) "本月支出" else "${m.monthValue}月支出",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                if (isLoading) {
                    Text("", style = MaterialTheme.typography.displaySmall)
                    Spacer(Modifier.height(8.dp))
                    Text("", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LedgerTotal(summary.expenseMinor, summary.currency)
                    Spacer(Modifier.height(8.dp))
                    IncomeBalanceLine(summary)

                    val ratio = if (budgetMinor > 0L && summary.currency == "CNY") {
                        (summary.expenseMinor.toFloat() / budgetMinor).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val budgetProgress = remember { Animatable(ratio) }
                    var previousBudget by remember { mutableLongStateOf(budgetMinor) }
                    LaunchedEffect(month, budgetMinor, ratio) {
                        val budgetJustSet = previousBudget <= 0L && budgetMinor > 0L
                        previousBudget = budgetMinor
                        if (m != month || budgetMinor <= 0L) {
                            budgetProgress.snapTo(ratio)
                        } else {
                            if (budgetJustSet) budgetProgress.snapTo(0f)
                            budgetProgress.animateTo(ratio, LedgerMotion.enterSpec(LedgerMotion.LONG))
                        }
                    }

                    if (budgetMinor <= 0L) {
                        TextButton(
                            onClick = onEditBudget,
                            modifier = Modifier.offset(x = (-12).dp)
                        ) {
                            Text("设置月预算")
                        }
                    } else if (summary.currency == "CNY") {
                        Spacer(Modifier.height(8.dp))
                        BudgetProgressBlock(
                            spentMinor = summary.expenseMinor,
                            budgetMinor = budgetMinor,
                            progress = { budgetProgress.value },
                            onClick = onEditBudget
                        )
                    } else {
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IncomeBalanceLine(summary: MonthSummary) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val valueStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("收入  ", style = MaterialTheme.typography.bodyMedium, color = muted)
            AnimatedMoneyText(
                amountMinor = summary.incomeMinor,
                currency = summary.currency,
                style = valueStyle,
                color = if (summary.incomeMinor == 0L) muted else LedgerSemanticColors.income()
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("结余  ", style = MaterialTheme.typography.bodyMedium, color = muted)
            AnimatedMoneyText(
                amountMinor = summary.balanceMinor,
                currency = summary.currency,
                style = valueStyle,
                color = LedgerSemanticColors.balance(summary.balanceMinor),
                format = { MoneyFormatters.formatSignedBalance(it, summary.currency) }
            )
        }
    }
}

@Composable
private fun BudgetProgressBlock(
    spentMinor: Long,
    budgetMinor: Long,
    progress: () -> Float,
    onClick: () -> Unit
) {
    val remaining = budgetMinor - spentMinor
    val overBudget = remaining < 0L
    val accent by animateColorAsState(
        targetValue = if (overBudget) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "budgetAccent"
    )
    val text = if (overBudget) "已超支 ${MoneyFormatters.formatAmount(-remaining)}"
        else "预算剩余 ${MoneyFormatters.formatAmount(remaining)}"
    val percent = (spentMinor.toDouble() / budgetMinor * 100).toLong()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = "修改预算", onClick = onClick)
            .padding(top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (overBudget) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "已用 $percent%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = progress,
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape),
            color = accent,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
            drawStopIndicator = {}
        )
    }
}

@Composable
private fun DayGroupHeader(
    text: String,
    isToday: Boolean,
    expenseMinor: Long,
    incomeMinor: Long,
    currency: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        val summary = buildList {
            if (expenseMinor > 0L) add("支 ${MoneyFormatters.formatAmount(expenseMinor, currency)}")
            if (incomeMinor > 0L) add("收 ${MoneyFormatters.formatAmount(incomeMinor, currency)}")
        }.joinToString("  ")
        if (summary.isNotEmpty()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 可左滑删除的账单行：背景 errorContainer + 删除图标（随滑动进度轻微放大），
 * 账单操作后的高亮从 primaryContainer 淡出一次。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableExpenseRow(
    expense: Expense,
    showDivider: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onHighlightShown: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptics = rememberLedgerHaptics()
    val latestOnDelete by rememberUpdatedState(onDelete)
    val latestOnHighlightShown by rememberUpdatedState(onHighlightShown)

    // 不用 rememberSaveable：撤销后同 key 行重新出现时必须回到未滑动状态
    val dismissState = remember(expense.id, density) {
        SwipeToDismissBoxState(
            initialValue = SwipeToDismissBoxValue.Settled,
            density = density,
            confirmValueChange = { value ->
                if (value == SwipeToDismissBoxValue.EndToStart) {
                    latestOnDelete()
                    true
                } else {
                    false
                }
            },
            positionalThreshold = { total -> total * DELETE_THRESHOLD_FRACTION }
        )
    }
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val errorContainer = MaterialTheme.colorScheme.errorContainer
    val highlightColor = MaterialTheme.colorScheme.primaryContainer
    val flash = remember { Animatable(0f) }

    LaunchedEffect(highlighted) {
        if (highlighted) {
            flash.snapTo(1f)
            flash.animateTo(0f, LedgerMotion.highlightFadeSpec())
            latestOnHighlightShown()
        }
    }

    fun currentOffset(): Float =
        if (dismissState.dismissDirection == SwipeToDismissBoxValue.Settled) 0f else dismissState.requireOffset()

    LaunchedEffect(dismissState, haptics) {
        snapshotFlow { rowWidthPx > 0 && currentOffset() <= -(rowWidthPx * DELETE_THRESHOLD_FRACTION) }
            .distinctUntilChanged()
            .collect { crossed -> if (crossed) haptics.threshold() }
    }

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier.padding(horizontal = 4.dp),
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { rowWidthPx = it.width }
                    .drawBehind {
                        if (currentOffset() < 0f) drawRect(errorContainer)
                    }
                    .padding(end = 24.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.graphicsLayer {
                        val fraction = if (rowWidthPx > 0) {
                            (abs(currentOffset()) / (rowWidthPx * DELETE_THRESHOLD_FRACTION)).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val s = 0.8f + 0.3f * fraction
                        scaleX = s
                        scaleY = s
                        alpha = fraction
                    }
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .drawBehind {
                    val a = flash.value
                    if (a > 0f) drawRect(highlightColor.copy(alpha = a))
                }
        ) {
            ExpenseListItem(expense = expense, onClick = onClick)
            if (showDivider) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }
}

@Composable
private fun ExpenseListItem(
    expense: Expense,
    onClick: () -> Unit
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            CategoryIconBadge(
                primary = expense.categoryPrimary,
                secondary = expense.categorySecondary,
                type = expense.transactionType,
                size = 36.dp
            )
        },
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = expenseRowTitle(expense),
                    style = MaterialTheme.typography.titleSmall,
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
                text = expenseRowSubtitle(expense),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = {
            Text(
                text = MoneyFormatters.formatSignedAmount(
                    amountMinor = expense.amountMinor,
                    currency = expense.currency,
                    type = expense.transactionType
                ),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (expense.transactionType == TransactionType.INCOME) {
                    LedgerSemanticColors.income()
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    )
}

@Composable
private fun InlineFailedBanner(
    item: FailedNotificationItem,
    isBusy: Boolean,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "${item.appName} · 识别失败",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = LedgerTimeFormatters.formatTime(item.postTime),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.78f)
                )
            }

            Text(
                text = item.errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDelete,
                    enabled = !isBusy
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.onErrorContainer)
                }
                Spacer(Modifier.width(4.dp))
                Button(
                    onClick = onRetry,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("重试")
                }
            }
        }
    }
}

@Composable
private fun InlinePendingBanner(
    evidence: TransactionEvidence,
    candidates: List<Expense>,
    isBusy: Boolean,
    onMergeClick: () -> Unit,
    onCreateNew: () -> Unit,
    onIgnore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "${evidence.sourceAppName.ifBlank { evidence.sourceType.label }} · 待确认",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = MoneyFormatters.formatSignedAmount(
                        evidence.amountMinor,
                        evidence.currency,
                        evidence.transactionType
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            val detail = buildList {
                if (evidence.merchant.isNotBlank()) add(evidence.merchant)
                val paymentMethod = evidence.paymentMethodDisplay().trim()
                if (paymentMethod.isNotBlank()) add(paymentMethod)
                add(LedgerTimeFormatters.formatTime(evidence.occurredAt))
                if (evidence.isRefund) add("退款待抵扣")
                else if (evidence.transactionType == TransactionType.INCOME) add("收入请手动录入")
                else if (candidates.size == 1) add("疑似同「${expenseRowTitle(candidates.first())}」")
                else if (candidates.size > 1) add("${candidates.size} 笔相近账单")
            }.joinToString(" · ")
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onIgnore,
                    enabled = !isBusy
                ) {
                    Text("忽略", color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(4.dp))
                if (evidence.transactionType == TransactionType.EXPENSE && candidates.isEmpty()) OutlinedButton(
                    onClick = onCreateNew,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("另记一笔")
                }
                if (evidence.isRefund || evidence.transactionType == TransactionType.EXPENSE) {
                    Spacer(Modifier.width(6.dp))
                    Button(
                        onClick = onMergeClick,
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(when {
                            evidence.isRefund -> "核对退款"
                            candidates.any { it.amountMinor != evidence.amountMinor } -> "核对金额"
                            else -> "核对"
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeEmptyState(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ReceiptLong,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(26.dp)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
