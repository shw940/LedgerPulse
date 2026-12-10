package com.solstice.ledger.ui.importing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.importing.BatchCandidateStatus
import com.solstice.ledger.domain.importing.BatchImportItem
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.ui.components.CurrencyDropdownMenu
import com.solstice.ledger.ui.components.DateTimePickerRow
import com.solstice.ledger.ui.components.categoryAccentColors
import com.solstice.ledger.ui.components.categoryIcon
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors

/**
 * 批量导入预览页的单条草稿编辑抽屉：
 * 支持微调收支类型、金额/币种、一二级分类、商户、交易时间、平台、支付方式与备注。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BatchItemEditSheet(
    item: BatchImportItem,
    onSave: (BatchImportItem) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var txType by remember(item.uid) { mutableStateOf(item.transactionType) }
    var currency by remember(item.uid) { mutableStateOf(item.currency) }
    var amountText by remember(item.uid) { mutableStateOf(MoneyFormatters.formatPlainNumber(item.amountMinor)) }
    var merchant by remember(item.uid) { mutableStateOf(item.merchant) }
    var categoryPrimary by remember(item.uid) { mutableStateOf(item.categoryPrimary) }
    var categorySecondary by remember(item.uid) { mutableStateOf(item.categorySecondary) }
    var occurredAt by remember(item.uid) { mutableLongStateOf(item.occurredAt) }
    var purchasePlatform by remember(item.uid) { mutableStateOf(item.purchasePlatform) }
    var fundingAccount by remember(item.uid) { mutableStateOf(item.fundingAccount) }
    var note by remember(item.uid) { mutableStateOf(item.note) }

    var showCurrencyMenu by remember { mutableStateOf(false) }
    var expandCategoryGrid by remember { mutableStateOf(false) }
    var amountError by remember { mutableStateOf(false) }

    val availablePrimaries = remember(txType) { CategoryTaxonomy.categoriesFor(txType) }
    val subCategories = remember(categoryPrimary, txType) {
        CategoryTaxonomy.subcategoriesFor(categoryPrimary, txType)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "编辑导入条目",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }

            // 1. 支出 / 收入切换
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                TransactionType.entries.forEachIndexed { idx, option ->
                    SegmentedButton(
                        selected = txType == option,
                        onClick = {
                            if (txType != option) {
                                txType = option
                                val primaries = CategoryTaxonomy.categoriesFor(option)
                                if (categoryPrimary !in primaries) {
                                    categoryPrimary = CategoryTaxonomy.defaultCategory(option)
                                    categorySecondary = ""
                                }
                            }
                        },
                        shape = SegmentedButtonDefaults.itemShape(idx, TransactionType.entries.size),
                        icon = {}
                    ) {
                        Text(option.label)
                    }
                }
            }

            // 2. 币种 + 金额
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .height(56.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { showCurrencyMenu = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = MoneyFormatters.currencyChipLabel(currency),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "切换币种",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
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
                    value = amountText,
                    onValueChange = {
                        amountText = it
                        amountError = false
                    },
                    label = { Text("金额") },
                    isError = amountError,
                    supportingText = if (amountError) {
                        { Text("请输入大于 0 的有效金额") }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            // 3. 一级 / 二级分类折叠选择
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { expandCategoryGrid = !expandCategoryGrid }
            ) {
                val (bg, fg) = categoryAccentColors(categoryPrimary, txType)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(bg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = categoryIcon(categoryPrimary, categorySecondary, txType),
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "分类",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (categorySecondary.isNotBlank()) {
                                    "$categoryPrimary · $categorySecondary"
                                } else {
                                    categoryPrimary
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Text(
                        text = if (expandCategoryGrid) "收起" else "更改",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            AnimatedVisibility(
                visible = expandCategoryGrid,
                enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.fadeSpec()),
                exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.fadeSpec())
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availablePrimaries.forEach { primary ->
                            val selected = primary == categoryPrimary
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (categoryPrimary != primary) {
                                        categoryPrimary = primary
                                        categorySecondary = ""
                                    }
                                },
                                label = { Text(primary) }
                            )
                        }
                    }
                    if (subCategories.isNotEmpty()) {
                        Text(
                            text = "$categoryPrimary · 二级细类（可选）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            subCategories.forEach { sub ->
                                val subSelected = categorySecondary == sub
                                FilterChip(
                                    selected = subSelected,
                                    onClick = { categorySecondary = if (subSelected) "" else sub },
                                    label = { Text(sub) }
                                )
                            }
                        }
                    }
                }
            }

            // 4. 商户 + 交易时间
            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text("商户 / 对方") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            DateTimePickerRow(
                epochMillis = occurredAt,
                onEpochMillisChange = { occurredAt = it }
            )

            // 5. 购买平台 & 支付方式
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = purchasePlatform,
                    onValueChange = { purchasePlatform = it },
                    label = { Text("购买平台") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = fundingAccount,
                    onValueChange = { fundingAccount = it },
                    label = { Text("支付方式") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            // 6. 备注
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(4.dp))

            val commitColor = if (txType == TransactionType.INCOME) {
                LedgerSemanticColors.income()
            } else {
                MaterialTheme.colorScheme.primary
            }
            Button(
                onClick = {
                    val minor = MoneyFormatters.parseMajorToMinor(amountText)
                    if (minor == null || minor <= 0L) {
                        amountError = true
                        return@Button
                    }
                    val (normP, normS) = CategoryTaxonomy.normalize(
                        categoryPrimary,
                        categorySecondary,
                        type = txType
                    )
                    onSave(
                        item.copy(
                            transactionType = txType,
                            amountMinor = minor,
                            currency = currency,
                            merchant = merchant.trim(),
                            categoryPrimary = normP,
                            categorySecondary = normS,
                            occurredAt = occurredAt,
                            purchasePlatform = purchasePlatform.trim(),
                            fundingAccount = fundingAccount.trim(),
                            note = note.trim(),
                            status = BatchCandidateStatus.VALID,
                            selected = true
                        )
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = commitColor
                )
            ) {
                Text("完成")
            }
        }
    }
}
