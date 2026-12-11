package com.solstice.ledger.ui.detail

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallMerge
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocalMall
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExpenseField
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.PaymentOptionDefaults
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.ui.components.AnimatedMoneyText
import com.solstice.ledger.ui.components.CategoryIconBadge
import com.solstice.ledger.ui.components.CurrencyDropdownMenu
import com.solstice.ledger.ui.components.categoryAccentColors
import com.solstice.ledger.ui.components.categoryIcon
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 详情和确认页共用的字段入口及其显示值。 */
private enum class DetailEditor(val valueIn: (DetailDraft) -> Any?) {
    AMOUNT(DetailDraft::amountMinor),
    CURRENCY(DetailDraft::currency),
    TYPE(DetailDraft::type),
    CATEGORY(DetailDraft::categoryLabel),
    DATE_TIME(DetailDraft::occurredAt),
    MERCHANT(DetailDraft::merchant),
    PLATFORM(DetailDraft::purchasePlatform),
    METHOD(DetailDraft::paymentMethod),
    ITEMS(DetailDraft::items),
    NOTE(DetailDraft::note)
}

private class SavedEdit(before: DetailDraft, after: DetailDraft) {
    val fields = DetailEditor.entries.filter { it.valueIn(before) != it.valueIn(after) }
}

/**
 * 详情页的可编辑快照：任一字段改动都会以「全量当前值」调用 onSave，
 * 未改动的字段原样回传（如极速记账回退填充的商户），避免误锁定。
 */
@Immutable
private data class DetailDraft(
    val type: TransactionType,
    val amountMinor: Long,
    val currency: String,
    val merchant: String,
    val categoryPrimary: String,
    val categorySecondary: String,
    val items: List<ExpenseItem>,
    val purchasePlatform: String,
    val paymentMethod: String,
    val note: String,
    val occurredAt: Long
) {
    val categoryLabel: String
        get() = if (categorySecondary.isNotBlank()) "$categoryPrimary · $categorySecondary" else categoryPrimary

    companion object {
        fun from(expense: Expense) = DetailDraft(
            type = expense.transactionType,
            amountMinor = expense.amountMinor,
            currency = expense.currency,
            merchant = expense.merchant,
            categoryPrimary = expense.categoryPrimary,
            categorySecondary = expense.categorySecondary,
            items = expense.items,
            purchasePlatform = expense.purchasePlatform,
            paymentMethod = expense.paymentMethodDisplay(),
            note = expense.note,
            occurredAt = expense.occurredAt
        )

        fun fromPending(draft: PendingExpenseDraft): DetailDraft = DetailDraft(
            type = draft.transactionType,
            amountMinor = draft.amountMinor,
            currency = draft.currency,
            merchant = draft.merchant,
            categoryPrimary = draft.categoryPrimary,
            categorySecondary = draft.categorySecondary,
            items = draft.items,
            purchasePlatform = draft.purchasePlatform,
            paymentMethod = draft.fundingAccount.ifBlank { draft.paymentChannel },
            note = draft.note,
            occurredAt = draft.occurredAt
        )
    }

    fun applyToPending(base: PendingExpenseDraft): PendingExpenseDraft = base.copy(
        transactionType = type,
        amountMinor = amountMinor,
        currency = currency,
        merchant = merchant,
        categoryPrimary = categoryPrimary,
        categorySecondary = categorySecondary,
        items = items,
        purchasePlatform = purchasePlatform,
        paymentChannel = "",
        fundingAccount = paymentMethod,
        note = note,
        occurredAt = occurredAt
    )
}

private val receiptDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.CHINA)

private fun formatReceiptDateTime(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(receiptDateFormatter)

/** 极速记账时商户会回退填成分类名；用户没改过时不把它当作商户展示。 */
private fun displayMerchant(draft: DetailDraft, locked: Set<ExpenseField>): String {
    val raw = draft.merchant
    val isAutoFallback = ExpenseField.MERCHANT !in locked && (
        raw == draft.categoryPrimary ||
            raw in CategoryTaxonomy.categoriesFor(TransactionType.EXPENSE) ||
            raw in CategoryTaxonomy.categoriesFor(TransactionType.INCOME)
        )
    return if (isAutoFallback) "" else raw
}

private fun currencyDisplay(code: String): String {
    val option = MoneyFormatters.supportedCurrencies.firstOrNull { it.code == code.uppercase(Locale.ROOT) }
    return if (option != null) "${option.nameZh} ${option.code}" else code
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseDetailScreen(
    expense: Expense?,
    otherExpenses: List<Expense>,
    customPurchasePlatforms: List<String>,
    customPaymentMethods: List<String>,
    onAddCustomPlatform: (String) -> Unit,
    onRemoveCustomPlatform: (String) -> Unit,
    onAddCustomPaymentMethod: (String) -> Unit,
    onRemoveCustomPaymentMethod: (String) -> Unit,
    onBack: () -> Unit,
    onSave: suspend (
        transactionType: TransactionType,
        amountMinor: Long,
        currency: String,
        merchant: String,
        categoryPrimary: String,
        categorySecondary: String,
        items: List<ExpenseItem>,
        purchasePlatform: String,
        paymentMethod: String,
        orderNo: String,
        note: String,
        occurredAt: Long
    ) -> Unit,
    onDelete: suspend () -> Unit,
    onMergeIntoOther: suspend (targetExpenseId: Long) -> Unit,
    onOpenExpense: (Long) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    // 抽屉收起后先更新本地快照，数据库回流后再以存储值为准。
    var draft by remember(expense?.id) { mutableStateOf(expense?.let { DetailDraft.from(it) }) }
    LaunchedEffect(expense) {
        if (expense != null) draft = DetailDraft.from(expense)
    }

    var savedEdit by remember(expense?.id) { mutableStateOf<SavedEdit?>(null) }
    var activeEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var appendEmptyItemRow by remember { mutableStateOf(false) }
    var followUpEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showMergeSheet by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }

    /** 只保存实际变化的值。成功后高亮对应行，失败回滚到存储值。 */
    fun commit(transform: (DetailDraft) -> DetailDraft) {
        val source = expense ?: return
        val current = draft ?: return
        val next = transform(current)
        if (next == current) return
        draft = next
        scope.launch {
            try {
                onSave(
                    next.type,
                    next.amountMinor,
                    next.currency,
                    next.merchant,
                    next.categoryPrimary,
                    next.categorySecondary,
                    next.items,
                    next.purchasePlatform,
                    next.paymentMethod,
                    // 订单号仅内部保留给 AI 关联使用，前端不展示
                    source.orderNo,
                    next.note,
                    next.occurredAt
                )
                savedEdit = SavedEdit(current, next)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                draft = DetailDraft.from(source)
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar("保存失败：${e.message ?: "请重试"}")
            }
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (expense != null) {
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }, enabled = !isBusy) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "更多操作")
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("合并到其他账单") },
                                    leadingIcon = {
                                        Icon(Icons.AutoMirrored.Rounded.CallMerge, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showMergeSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("删除") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showDeleteDialog = true
                                    }
                                )
                            }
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
        val current = draft
        if (expense == null || current == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "账单不存在",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Scaffold
        }

        val locked = expense.userLockedFields
        DetailContentList(
            current = current,
            locked = locked,
            isRefunded = expense.isRefunded,
            refundedAmountMinor = expense.refundedAmountMinor,
            savedEdit = savedEdit,
            showCurrencyMenu = activeEditor == DetailEditor.CURRENCY,
            onDismissCurrencyMenu = { activeEditor = null },
            onSelectCurrency = { code -> commit { it.copy(currency = code) } },
            onOpenEditor = { editor, appendRow ->
                appendEmptyItemRow = appendRow
                activeEditor = editor
            },
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 4.dp,
                bottom = innerPadding.calculateBottomPadding() + 32.dp
            )
        )
    }

    // ───────────── 单字段编辑抽屉 ─────────────
    val editingDraft = draft
    if (expense != null && editingDraft != null) {
        DetailFieldEditorSheets(
            activeEditor = activeEditor,
            editingDraft = editingDraft,
            locked = expense.userLockedFields,
            appendEmptyItemRow = appendEmptyItemRow,
            customPurchasePlatforms = customPurchasePlatforms,
            customPaymentMethods = customPaymentMethods,
            onAddCustomPlatform = onAddCustomPlatform,
            onRemoveCustomPlatform = onRemoveCustomPlatform,
            onAddCustomPaymentMethod = onAddCustomPaymentMethod,
            onRemoveCustomPaymentMethod = onRemoveCustomPaymentMethod,
            onCommit = ::commit,
            onDismiss = { activeEditor = null },
            onFollowUpEditor = { followUpEditor = it },
            consumeFollowUpOnTypeDismiss = {
                activeEditor = followUpEditor
                followUpEditor = null
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("删除账单？") },
            text = { Text("删除后将无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        scope.launch {
                            onDelete()
                            onBack()
                        }
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("取消") }
            }
        )
    }

    if (showMergeSheet && expense != null) {
        MergeIntoOtherSheet(
            candidates = otherExpenses.filter { it.id != expense.id }.take(20),
            onPick = { target ->
                showMergeSheet = false
                scope.launch {
                    isBusy = true
                    try {
                        onMergeIntoOther(target.id)
                        onOpenExpense(target.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        snackbarHostState.showSnackbar("合并失败：${e.message ?: "请检查多模态模型配置"}")
                    } finally {
                        isBusy = false
                    }
                }
            },
            onDismiss = { showMergeSheet = false }
        )
    }
}

/**
 * 新建记账第 2 步「草稿确认页」（手动记账与识图记账统一入口）：
 * - 复用详情页完全一致的收据头与 4 组只读档案；
 * - 所有字段改动仅更新内存草稿，不提前写库；点左上角返回零脏数据；
 * - 点击底部「保存记录」后才真正写入数据库并回流首页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateExpenseConfirmScreen(
    pendingDraft: PendingExpenseDraft?,
    customPurchasePlatforms: List<String>,
    customPaymentMethods: List<String>,
    onAddCustomPlatform: (String) -> Unit,
    onRemoveCustomPlatform: (String) -> Unit,
    onAddCustomPaymentMethod: (String) -> Unit,
    onRemoveCustomPaymentMethod: (String) -> Unit,
    onDraftChange: (PendingExpenseDraft) -> Unit,
    onBack: () -> Unit,
    onCommitDraft: suspend (PendingExpenseDraft) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var savedEdit by remember { mutableStateOf<SavedEdit?>(null) }
    var activeEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var appendEmptyItemRow by remember { mutableStateOf(false) }
    var followUpEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    val detailDraft = remember(pendingDraft) { pendingDraft?.let(DetailDraft::fromPending) }

    fun updateDraft(transform: (DetailDraft) -> DetailDraft) {
        val base = pendingDraft ?: return
        val current = DetailDraft.fromPending(base)
        val next = transform(current)
        if (next != current) {
            onDraftChange(next.applyToPending(base))
            savedEdit = SavedEdit(current, next)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("确认账单") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !isSaving) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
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
            if (pendingDraft != null) {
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
                        Button(
                            onClick = {
                                if (isSaving) return@Button
                                isSaving = true
                                scope.launch {
                                    try {
                                        onCommitDraft(pendingDraft)
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        isSaving = false
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("保存失败：${e.message ?: "请重试"}")
                                    }
                                }
                            },
                            enabled = !isSaving && pendingDraft.amountMinor > 0L,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("正在保存...")
                            } else {
                                Text("保存记录")
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        if (detailDraft == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "草稿已失效",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Scaffold
        }

        DetailContentList(
            current = detailDraft,
            locked = emptySet(),
            isRefunded = false,
            refundedAmountMinor = 0L,
            savedEdit = savedEdit,
            showCurrencyMenu = activeEditor == DetailEditor.CURRENCY,
            onDismissCurrencyMenu = { activeEditor = null },
            onSelectCurrency = { code -> updateDraft { it.copy(currency = code) } },
            onOpenEditor = { editor, appendRow ->
                appendEmptyItemRow = appendRow
                activeEditor = editor
            },
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 4.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp
            )
        )
    }

    if (detailDraft != null) {
        DetailFieldEditorSheets(
            activeEditor = activeEditor,
            editingDraft = detailDraft,
            locked = emptySet(),
            appendEmptyItemRow = appendEmptyItemRow,
            customPurchasePlatforms = customPurchasePlatforms,
            customPaymentMethods = customPaymentMethods,
            onAddCustomPlatform = onAddCustomPlatform,
            onRemoveCustomPlatform = onRemoveCustomPlatform,
            onAddCustomPaymentMethod = onAddCustomPaymentMethod,
            onRemoveCustomPaymentMethod = onRemoveCustomPaymentMethod,
            onCommit = ::updateDraft,
            onDismiss = { activeEditor = null },
            onFollowUpEditor = { followUpEditor = it },
            consumeFollowUpOnTypeDismiss = {
                activeEditor = followUpEditor
                followUpEditor = null
            }
        )
    }
}

@Composable
private fun DetailContentList(
    current: DetailDraft,
    locked: Set<ExpenseField>,
    isRefunded: Boolean,
    refundedAmountMinor: Long,
    savedEdit: SavedEdit?,
    showCurrencyMenu: Boolean,
    onDismissCurrencyMenu: () -> Unit,
    onSelectCurrency: (String) -> Unit,
    onOpenEditor: (DetailEditor, appendEmptyItemRow: Boolean) -> Unit,
    contentPadding: PaddingValues
) {
    val highlightColor = MaterialTheme.colorScheme.primaryContainer
    val highlightAlpha = remember(savedEdit) { Animatable(if (savedEdit == null) 0f else 0.35f) }
    LaunchedEffect(savedEdit) {
        if (savedEdit != null) highlightAlpha.animateTo(0f, LedgerMotion.highlightFadeSpec())
    }

    fun highlight(field: DetailEditor): Modifier =
        if (savedEdit != null && field in savedEdit.fields) {
            Modifier.drawBehind { drawRect(highlightColor, alpha = highlightAlpha.value) }
        } else {
            Modifier
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // 分组 1：收据头（基础信息总览）——金额只在这里出现一次
        item(key = "receipt") {
            ReceiptHeader(
                draft = current,
                amountModifier = highlight(DetailEditor.AMOUNT),
                isRefunded = isRefunded,
                refundedAmountMinor = refundedAmountMinor,
                onAmountClick = { onOpenEditor(DetailEditor.AMOUNT, false) }
            )
        }

        // 分组 2：基本信息
        item(key = "basic") {
            DetailGroup(title = "基本信息") {
                DetailFieldRow(
                    icon = Icons.Rounded.SwapVert,
                    label = "类型",
                    modifier = highlight(DetailEditor.TYPE),
                    value = current.type.label,
                    onClick = { onOpenEditor(DetailEditor.TYPE, false) }
                )
                GroupDivider()
                DetailFieldRow(
                    icon = Icons.Rounded.Category,
                    label = "分类",
                    modifier = highlight(DetailEditor.CATEGORY),
                    value = current.categoryLabel,
                    locked = ExpenseField.CATEGORY in locked,
                    onClick = { onOpenEditor(DetailEditor.CATEGORY, false) }
                )
                GroupDivider()
                DetailFieldRow(
                    icon = Icons.Rounded.Schedule,
                    label = "时间",
                    modifier = highlight(DetailEditor.DATE_TIME),
                    value = formatReceiptDateTime(current.occurredAt),
                    locked = ExpenseField.OCCURRED_AT in locked,
                    onClick = { onOpenEditor(DetailEditor.DATE_TIME, false) }
                )
                GroupDivider()
                Box {
                    DetailFieldRow(
                        icon = Icons.Rounded.CurrencyExchange,
                        label = "币种",
                        modifier = highlight(DetailEditor.CURRENCY),
                        value = currencyDisplay(current.currency),
                        onClick = { onOpenEditor(DetailEditor.CURRENCY, false) }
                    )
                    Box(modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp)) {
                        CurrencyDropdownMenu(
                            expanded = showCurrencyMenu,
                            selectedCode = current.currency,
                            onSelect = onSelectCurrency,
                            onDismissRequest = onDismissCurrencyMenu
                        )
                    }
                }
            }
        }

        // 分组 3：商品信息
        item(key = "items") {
            DetailGroup(title = "商品信息", contentModifier = highlight(DetailEditor.ITEMS)) {
                ItemsGroupContent(
                    items = current.items,
                    currency = current.currency,
                    locked = ExpenseField.ITEM_SUMMARY in locked,
                    onEditItems = { onOpenEditor(DetailEditor.ITEMS, false) },
                    onAddItem = { onOpenEditor(DetailEditor.ITEMS, true) }
                )
            }
        }

        // 分组 4：支付信息
        item(key = "payment") {
            DetailGroup(title = "支付信息") {
                DetailFieldRow(
                    icon = Icons.Rounded.Storefront,
                    label = "商户",
                    modifier = highlight(DetailEditor.MERCHANT),
                    value = displayMerchant(current, locked),
                    locked = ExpenseField.MERCHANT in locked,
                    onClick = { onOpenEditor(DetailEditor.MERCHANT, false) }
                )
                GroupDivider()
                DetailFieldRow(
                    icon = Icons.Rounded.LocalMall,
                    label = "购买平台",
                    modifier = highlight(DetailEditor.PLATFORM),
                    value = current.purchasePlatform,
                    locked = ExpenseField.PURCHASE_PLATFORM in locked,
                    onClick = { onOpenEditor(DetailEditor.PLATFORM, false) }
                )
                GroupDivider()
                DetailFieldRow(
                    icon = Icons.Rounded.AccountBalanceWallet,
                    label = "支付方式",
                    modifier = highlight(DetailEditor.METHOD),
                    value = current.paymentMethod,
                    locked = ExpenseField.FUNDING_ACCOUNT in locked,
                    onClick = { onOpenEditor(DetailEditor.METHOD, false) }
                )
            }
        }

        // 分组 5：备注信息
        item(key = "note") {
            DetailGroup(title = "备注信息", contentModifier = highlight(DetailEditor.NOTE)) {
                if (current.note.isBlank()) {
                    ActionRow(
                        text = "添加备注",
                        onClick = { onOpenEditor(DetailEditor.NOTE, false) }
                    )
                } else {
                    ListItem(
                        modifier = Modifier.clickable(onClickLabel = "编辑备注") {
                            onOpenEditor(DetailEditor.NOTE, false)
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Notes,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        headlineContent = {
                            AnimatedFieldValue(value = current.note, maxLines = Int.MAX_VALUE)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailFieldEditorSheets(
    activeEditor: DetailEditor?,
    editingDraft: DetailDraft,
    locked: Set<ExpenseField>,
    appendEmptyItemRow: Boolean,
    customPurchasePlatforms: List<String>,
    customPaymentMethods: List<String>,
    onAddCustomPlatform: (String) -> Unit,
    onRemoveCustomPlatform: (String) -> Unit,
    onAddCustomPaymentMethod: (String) -> Unit,
    onRemoveCustomPaymentMethod: (String) -> Unit,
    onCommit: ((DetailDraft) -> DetailDraft) -> Unit,
    onDismiss: () -> Unit,
    onFollowUpEditor: (DetailEditor) -> Unit,
    consumeFollowUpOnTypeDismiss: () -> Unit
) {
    when (activeEditor) {
        DetailEditor.AMOUNT -> AmountEditSheet(
            initialAmountMinor = editingDraft.amountMinor,
            initialCurrency = editingDraft.currency,
            onConfirm = { minor, code -> onCommit { it.copy(amountMinor = minor, currency = code) } },
            onDismiss = onDismiss
        )

        DetailEditor.TYPE -> SingleChoiceSheet(
            title = "类型",
            options = TransactionType.entries.map { it.label },
            selected = editingDraft.type.label,
            onSelect = { label ->
                val newType = TransactionType.entries.first { it.label == label }
                if (newType != editingDraft.type) {
                    val categoryStillValid =
                        editingDraft.categoryPrimary in CategoryTaxonomy.categoriesFor(newType)
                    onCommit {
                        if (categoryStillValid) {
                            it.copy(type = newType)
                        } else {
                            it.copy(
                                type = newType,
                                categoryPrimary = CategoryTaxonomy.defaultCategory(newType),
                                categorySecondary = ""
                            )
                        }
                    }
                    if (!categoryStillValid) onFollowUpEditor(DetailEditor.CATEGORY)
                }
            },
            onDismiss = consumeFollowUpOnTypeDismiss
        )

        DetailEditor.CATEGORY -> CategoryPickerSheet(
            type = editingDraft.type,
            initialPrimary = editingDraft.categoryPrimary,
            initialSecondary = editingDraft.categorySecondary,
            onCommit = { p, s -> onCommit { it.copy(categoryPrimary = p, categorySecondary = s) } },
            onDismiss = onDismiss
        )

        DetailEditor.DATE_TIME -> DateTimeEditDialogs(
            epochMillis = editingDraft.occurredAt,
            onConfirm = { millis -> onCommit { it.copy(occurredAt = millis) } },
            onDismiss = onDismiss
        )

        DetailEditor.MERCHANT -> {
            val shown = displayMerchant(editingDraft, locked)
            TextEditSheet(
                title = "商户",
                initialValue = shown,
                placeholder = "如：瑞幸咖啡、楼下便利店",
                singleLine = true,
                onConfirm = { text ->
                    if (text != shown) onCommit { it.copy(merchant = text) }
                },
                onDismiss = onDismiss
            )
        }

        DetailEditor.PLATFORM -> OptionLibraryBottomSheet(
            title = "购买平台",
            subtitle = null,
            defaultOptions = PaymentOptionDefaults.defaultPurchasePlatforms,
            customOptions = customPurchasePlatforms,
            selectedValue = editingDraft.purchasePlatform,
            inputPlaceholder = "添加平台，如：山姆App",
            onSelect = { chosen -> onCommit { it.copy(purchasePlatform = chosen) } },
            onAddCustom = onAddCustomPlatform,
            onRemoveCustom = onRemoveCustomPlatform,
            onDismiss = onDismiss
        )

        DetailEditor.METHOD -> OptionLibraryBottomSheet(
            title = "支付方式",
            subtitle = "按实际扣款账户选择，如微信绑卡支付请选对应银行卡",
            defaultOptions = PaymentOptionDefaults.defaultPaymentMethods,
            customOptions = customPaymentMethods,
            selectedValue = editingDraft.paymentMethod,
            inputPlaceholder = "添加方式，如：招行尾号1234",
            onSelect = { chosen -> onCommit { it.copy(paymentMethod = chosen) } },
            onAddCustom = onAddCustomPaymentMethod,
            onRemoveCustom = onRemoveCustomPaymentMethod,
            onDismiss = onDismiss
        )

        DetailEditor.ITEMS -> ItemsEditSheet(
            initialItems = editingDraft.items,
            appendEmptyRow = appendEmptyItemRow,
            currency = editingDraft.currency,
            onConfirm = { newItems -> onCommit { it.copy(items = newItems) } },
            onDismiss = onDismiss
        )

        DetailEditor.NOTE -> TextEditSheet(
            title = "备注",
            initialValue = editingDraft.note,
            placeholder = "消费说明、同行人或报销备注",
            singleLine = false,
            onConfirm = { text -> onCommit { it.copy(note = text) } },
            onDismiss = onDismiss
        )

        DetailEditor.CURRENCY, null -> Unit // 币种菜单锚定在基本信息行。
    }
}

// ───────────── 收据头 ─────────────

@Composable
private fun ReceiptHeader(
    draft: DetailDraft,
    amountModifier: Modifier,
    isRefunded: Boolean,
    refundedAmountMinor: Long,
    onAmountClick: () -> Unit
) {
    val isIncome = draft.type == TransactionType.INCOME
    val (accentBgTarget, accentFgTarget) = categoryAccentColors(draft.categoryPrimary, draft.type)
    val accentBg by animateColorAsState(accentBgTarget, LedgerMotion.fadeSpec(LedgerMotion.MEDIUM), label = "accentBg")
    val accentFg by animateColorAsState(accentFgTarget, LedgerMotion.fadeSpec(LedgerMotion.MEDIUM), label = "accentFg")
    val amountColorTarget = when {
        isRefunded -> MaterialTheme.colorScheme.onSurfaceVariant
        isIncome -> LedgerSemanticColors.income()
        else -> MaterialTheme.colorScheme.onSurface
    }
    val amountColor by animateColorAsState(amountColorTarget, LedgerMotion.fadeSpec(LedgerMotion.MEDIUM), label = "amountColor")
    val amountStyle = MaterialTheme.typography.displaySmall.let {
        if (isRefunded) it.copy(textDecoration = TextDecoration.LineThrough) else it
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(accentBg),
            contentAlignment = Alignment.Center
        ) {
            Crossfade(
                targetState = categoryIcon(draft.categoryPrimary, draft.categorySecondary, draft.type),
                animationSpec = LedgerMotion.fadeSpec(LedgerMotion.MEDIUM),
                label = "receiptIcon"
            ) { icon ->
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentFg,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .then(amountModifier)
                .clickable(onClickLabel = "编辑金额", onClick = onAmountClick)
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            AnimatedMoneyText(
                amountMinor = draft.amountMinor,
                currency = draft.currency,
                style = amountStyle,
                color = amountColor,
                prefix = if (isIncome) "+" else "−"
            )
        }

        Spacer(Modifier.height(4.dp))

        AnimatedFieldValue(
            value = draft.categoryLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            contentAlignment = Alignment.Center
        )
        AnimatedFieldValue(
            value = formatReceiptDateTime(draft.occurredAt),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            contentAlignment = Alignment.Center
        )

        if (isRefunded || refundedAmountMinor > 0L) {
            Spacer(Modifier.height(12.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Text(
                    text = if (isRefunded) {
                        "已全额退款"
                    } else {
                        "已退 ${MoneyFormatters.formatAmount(refundedAmountMinor, draft.currency)}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
    }
}

// ───────────── 只读档案行 ─────────────

@Composable
private fun DetailGroup(
    title: String,
    contentModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(LedgerMotion.sizeChange)
                    .then(contentModifier),
                content = content
            )
        }
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

/** 字段行：overline 字段名 + 正文值；空值显示「未填写」。整行可点，自带 ripple。 */
@Composable
private fun DetailFieldRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    locked: Boolean = false
) {
    ListItem(
        modifier = modifier.clickable(onClickLabel = "编辑$label", onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        overlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (locked) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "已锁定",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        },
        headlineContent = { AnimatedFieldValue(value = value) }
    )
}

/** 主色文字动作行（添加商品 / 添加备注）。 */
@Composable
private fun ActionRow(text: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        headlineContent = {
            Text(text = text, color = MaterialTheme.colorScheme.primary)
        }
    )
}

/** 值变化时淡入 + 轻微上移，告诉用户「这一行刚刚被改了」。 */
@Composable
private fun AnimatedFieldValue(
    value: String,
    modifier: Modifier = Modifier,
    placeholder: String = "未填写",
    maxLines: Int = 1,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
    textAlign: TextAlign? = null,
    contentAlignment: Alignment = Alignment.CenterStart
) {
    AnimatedContent(
        targetState = value,
        modifier = modifier,
        contentAlignment = contentAlignment,
        transitionSpec = {
            (fadeIn(LedgerMotion.fadeSpec(LedgerMotion.MEDIUM)) +
                slideInVertically(LedgerMotion.enterSpec()) { h -> h / 3 }) togetherWith
                fadeOut(LedgerMotion.fadeSpec()) using
                SizeTransform(clip = false) { _, _ -> LedgerMotion.sizeChange }
        },
        label = "fieldValue"
    ) { v ->
        Text(
            text = v.ifBlank { placeholder },
            style = style,
            color = if (v.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign
        )
    }
}

// ───────────── 商品信息 ─────────────

@Composable
private fun ItemsGroupContent(
    items: List<ExpenseItem>,
    currency: String,
    locked: Boolean,
    onEditItems: () -> Unit,
    onAddItem: () -> Unit
) {
    val firstNonDiscountIdx = items.indexOfFirst { !it.isDiscount }
    val discountColor = LedgerSemanticColors.income()
    items.forEachIndexed { index, item ->
        val qty = item.quantity.coerceAtLeast(1)
        val price = item.unitPriceMinor
        val isDiscount = item.isDiscount
        val meta = when {
            qty > 1 && price != null -> "×$qty · ${MoneyFormatters.formatAmount(price, currency)}"
            qty > 1 -> "×$qty"
            else -> null
        }
        ListItem(
            modifier = Modifier.clickable(onClickLabel = "编辑商品", onClick = onEditItems),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                when {
                    isDiscount -> Icon(
                        imageVector = Icons.Rounded.LocalOffer,
                        contentDescription = "优惠抵扣",
                        tint = discountColor,
                        modifier = Modifier.size(20.dp)
                    )
                    index == firstNonDiscountIdx || (firstNonDiscountIdx < 0 && index == 0) -> Box {
                        Icon(
                            imageVector = Icons.Rounded.ShoppingBag,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (locked) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "已锁定",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(10.dp)
                                    .align(Alignment.BottomEnd)
                            )
                        }
                    }
                    else -> Spacer(Modifier.size(24.dp))
                }
            },
            headlineContent = {
                Text(
                    text = item.name,
                    color = if (isDiscount) discountColor else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            supportingContent = meta?.let { { Text(it) } },
            trailingContent = price?.let {
                {
                    Text(
                        text = MoneyFormatters.formatAmount(it * qty, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isDiscount) discountColor else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        )
        GroupDivider()
    }

    // 多件商品才显示合计（单件时小计就是合计，不重复）
    if (items.size >= 2 && items.any { it.unitPriceMinor != null }) {
        val totalMinor = items.sumOf { (it.unitPriceMinor ?: 0L) * it.quantity.coerceAtLeast(1) }
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Spacer(Modifier.size(24.dp)) },
            headlineContent = {
                Text(text = "合计", color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            trailingContent = {
                Text(
                    text = MoneyFormatters.formatAmount(totalMinor, currency),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        )
        GroupDivider()
    }

    ActionRow(text = "添加商品", onClick = onAddItem)
}

// ───────────── 合并到其他账单 ─────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MergeIntoOtherSheet(
    candidates: List<Expense>,
    onPick: (Expense) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "合并到其他账单",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
            Spacer(Modifier.height(12.dp))

            if (candidates.isEmpty()) {
                Text(
                    text = "暂无其他可合并账单",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp)
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 28.dp),
                    modifier = Modifier.height(340.dp)
                ) {
                    itemsIndexed(candidates, key = { _, item -> item.id }) { idx, target ->
                        ListItem(
                            headlineContent = {
                                Text(text = target.merchant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(
                                    text = "${target.categoryDisplay()} · ${LedgerTimeFormatters.formatDateTime(target.occurredAt)}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingContent = {
                                CategoryIconBadge(
                                    primary = target.categoryPrimary,
                                    secondary = target.categorySecondary,
                                    type = target.transactionType,
                                    size = 40.dp
                                )
                            },
                            trailingContent = {
                                Text(
                                    text = MoneyFormatters.formatSignedAmount(
                                        amountMinor = target.amountMinor,
                                        currency = target.currency,
                                        type = target.transactionType
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (target.transactionType == TransactionType.INCOME) {
                                        LedgerSemanticColors.income()
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { onPick(target) }
                        )
                        if (idx < candidates.lastIndex) {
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
