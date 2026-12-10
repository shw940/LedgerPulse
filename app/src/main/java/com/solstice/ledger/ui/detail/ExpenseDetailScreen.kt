package com.solstice.ledger.ui.detail

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.SnackbarDuration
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

/** 当前打开的单字段编辑器（同一时间只开一个）。 */
private enum class DetailEditor { AMOUNT, TYPE, CATEGORY, DATE_TIME, MERCHANT, PLATFORM, METHOD, ITEMS, NOTE }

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
    }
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

    // 乐观本地快照：点「完成」立即刷新界面，数据库回流后再以存储值为准
    var draft by remember(expense?.id) { mutableStateOf(expense?.let { DetailDraft.from(it) }) }
    LaunchedEffect(expense) {
        if (expense != null) draft = DetailDraft.from(expense)
    }

    var activeEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var appendEmptyItemRow by remember { mutableStateOf(false) }
    var followUpEditor by remember { mutableStateOf<DetailEditor?>(null) }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showMergeSheet by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }

    /** 只在值确实变化时保存；保存成功轻提示「已保存」，失败回滚到存储值。 */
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
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar("已保存", duration = SnackbarDuration.Short)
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

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // 分组 1：收据头（基础信息总览）——金额只在这里出现一次
            item(key = "receipt") {
                ReceiptHeader(
                    draft = current,
                    isRefunded = expense.isRefunded,
                    refundedAmountMinor = expense.refundedAmountMinor,
                    onAmountClick = { activeEditor = DetailEditor.AMOUNT }
                )
            }

            // 分组 2：基本信息
            item(key = "basic") {
                DetailGroup(title = "基本信息") {
                    DetailFieldRow(
                        icon = Icons.Rounded.SwapVert,
                        label = "类型",
                        value = current.type.label,
                        onClick = { activeEditor = DetailEditor.TYPE }
                    )
                    GroupDivider()
                    DetailFieldRow(
                        icon = Icons.Rounded.Category,
                        label = "分类",
                        value = current.categoryLabel,
                        locked = ExpenseField.CATEGORY in locked,
                        onClick = { activeEditor = DetailEditor.CATEGORY }
                    )
                    GroupDivider()
                    DetailFieldRow(
                        icon = Icons.Rounded.Schedule,
                        label = "时间",
                        value = formatReceiptDateTime(current.occurredAt),
                        locked = ExpenseField.OCCURRED_AT in locked,
                        onClick = { activeEditor = DetailEditor.DATE_TIME }
                    )
                    GroupDivider()
                    Box {
                        DetailFieldRow(
                            icon = Icons.Rounded.CurrencyExchange,
                            label = "币种",
                            value = currencyDisplay(current.currency),
                            onClick = { showCurrencyMenu = true }
                        )
                        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp)) {
                            CurrencyDropdownMenu(
                                expanded = showCurrencyMenu,
                                selectedCode = current.currency,
                                onSelect = { code -> commit { it.copy(currency = code) } },
                                onDismissRequest = { showCurrencyMenu = false }
                            )
                        }
                    }
                }
            }

            // 分组 3：商品信息
            item(key = "items") {
                DetailGroup(title = "商品信息") {
                    ItemsGroupContent(
                        items = current.items,
                        currency = current.currency,
                        locked = ExpenseField.ITEM_SUMMARY in locked,
                        onEditItems = {
                            appendEmptyItemRow = false
                            activeEditor = DetailEditor.ITEMS
                        },
                        onAddItem = {
                            appendEmptyItemRow = true
                            activeEditor = DetailEditor.ITEMS
                        }
                    )
                }
            }

            // 分组 4：支付信息
            item(key = "payment") {
                DetailGroup(title = "支付信息") {
                    DetailFieldRow(
                        icon = Icons.Rounded.Storefront,
                        label = "商户",
                        value = displayMerchant(current, locked),
                        locked = ExpenseField.MERCHANT in locked,
                        onClick = { activeEditor = DetailEditor.MERCHANT }
                    )
                    GroupDivider()
                    DetailFieldRow(
                        icon = Icons.Rounded.LocalMall,
                        label = "购买平台",
                        value = current.purchasePlatform,
                        locked = ExpenseField.PURCHASE_PLATFORM in locked,
                        onClick = { activeEditor = DetailEditor.PLATFORM }
                    )
                    GroupDivider()
                    DetailFieldRow(
                        icon = Icons.Rounded.AccountBalanceWallet,
                        label = "支付方式",
                        value = current.paymentMethod,
                        locked = ExpenseField.FUNDING_ACCOUNT in locked,
                        onClick = { activeEditor = DetailEditor.METHOD }
                    )
                }
            }

            // 分组 5：备注信息
            item(key = "note") {
                DetailGroup(title = "备注信息") {
                    if (current.note.isBlank()) {
                        ActionRow(
                            text = "添加备注",
                            onClick = { activeEditor = DetailEditor.NOTE }
                        )
                    } else {
                        ListItem(
                            modifier = Modifier.clickable(onClickLabel = "编辑备注") {
                                activeEditor = DetailEditor.NOTE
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

    // ───────────── 单字段编辑抽屉 ─────────────
    val editingDraft = draft
    if (expense != null && editingDraft != null) {
        when (activeEditor) {
            DetailEditor.AMOUNT -> AmountEditSheet(
                initialAmountMinor = editingDraft.amountMinor,
                initialCurrency = editingDraft.currency,
                onConfirm = { minor, code -> commit { it.copy(amountMinor = minor, currency = code) } },
                onDismiss = { activeEditor = null }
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
                        commit {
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
                        // 原分类不属于新类型时，紧接着让用户重新选分类
                        if (!categoryStillValid) followUpEditor = DetailEditor.CATEGORY
                    }
                },
                onDismiss = {
                    activeEditor = followUpEditor
                    followUpEditor = null
                }
            )

            DetailEditor.CATEGORY -> CategoryPickerSheet(
                type = editingDraft.type,
                initialPrimary = editingDraft.categoryPrimary,
                initialSecondary = editingDraft.categorySecondary,
                onCommit = { p, s -> commit { it.copy(categoryPrimary = p, categorySecondary = s) } },
                onDismiss = { activeEditor = null }
            )

            DetailEditor.DATE_TIME -> DateTimeEditDialogs(
                epochMillis = editingDraft.occurredAt,
                onConfirm = { millis -> commit { it.copy(occurredAt = millis) } },
                onDismiss = { activeEditor = null }
            )

            DetailEditor.MERCHANT -> {
                val shown = displayMerchant(editingDraft, expense.userLockedFields)
                TextEditSheet(
                    title = "商户",
                    initialValue = shown,
                    placeholder = "如：瑞幸咖啡、楼下便利店",
                    singleLine = true,
                    onConfirm = { text ->
                        if (text != shown) commit { it.copy(merchant = text) }
                    },
                    onDismiss = { activeEditor = null }
                )
            }

            DetailEditor.PLATFORM -> OptionLibraryBottomSheet(
                title = "购买平台",
                subtitle = null,
                defaultOptions = PaymentOptionDefaults.defaultPurchasePlatforms,
                customOptions = customPurchasePlatforms,
                selectedValue = editingDraft.purchasePlatform,
                inputPlaceholder = "添加平台，如：山姆App",
                onSelect = { chosen -> commit { it.copy(purchasePlatform = chosen) } },
                onAddCustom = onAddCustomPlatform,
                onRemoveCustom = onRemoveCustomPlatform,
                onDismiss = { activeEditor = null }
            )

            DetailEditor.METHOD -> OptionLibraryBottomSheet(
                title = "支付方式",
                subtitle = "按实际扣款账户选择，如微信绑卡支付请选对应银行卡",
                defaultOptions = PaymentOptionDefaults.defaultPaymentMethods,
                customOptions = customPaymentMethods,
                selectedValue = editingDraft.paymentMethod,
                inputPlaceholder = "添加方式，如：招行尾号1234",
                onSelect = { chosen -> commit { it.copy(paymentMethod = chosen) } },
                onAddCustom = onAddCustomPaymentMethod,
                onRemoveCustom = onRemoveCustomPaymentMethod,
                onDismiss = { activeEditor = null }
            )

            DetailEditor.ITEMS -> ItemsEditSheet(
                initialItems = editingDraft.items,
                appendEmptyRow = appendEmptyItemRow,
                currency = editingDraft.currency,
                onConfirm = { newItems -> commit { it.copy(items = newItems) } },
                onDismiss = { activeEditor = null }
            )

            DetailEditor.NOTE -> TextEditSheet(
                title = "备注",
                initialValue = editingDraft.note,
                placeholder = "消费说明、同行人或报销备注",
                singleLine = false,
                onConfirm = { text -> commit { it.copy(note = text) } },
                onDismiss = { activeEditor = null }
            )

            null -> Unit
        }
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

// ───────────── 收据头 ─────────────

@Composable
private fun ReceiptHeader(
    draft: DetailDraft,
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
                    .animateContentSize(LedgerMotion.sizeChange),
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
    locked: Boolean = false
) {
    ListItem(
        modifier = Modifier.clickable(onClickLabel = "编辑$label", onClick = onClick),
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
                fadeOut(LedgerMotion.fadeSpec(100)) using
                SizeTransform(clip = false)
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
    items.forEachIndexed { index, item ->
        val qty = item.quantity.coerceAtLeast(1)
        val price = item.unitPriceMinor
        val meta = when {
            qty > 1 && price != null -> "×$qty · ${MoneyFormatters.formatAmount(price, currency)}"
            qty > 1 -> "×$qty"
            else -> null
        }
        ListItem(
            modifier = Modifier.clickable(onClickLabel = "编辑商品", onClick = onEditItems),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                if (index == 0) {
                    Box {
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
                } else {
                    Spacer(Modifier.size(24.dp))
                }
            },
            headlineContent = {
                Text(text = item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            supportingContent = meta?.let { { Text(it) } },
            trailingContent = price?.let {
                {
                    Text(
                        text = MoneyFormatters.formatAmount(it * qty, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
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
