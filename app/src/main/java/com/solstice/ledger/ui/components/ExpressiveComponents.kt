package com.solstice.ledger.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Chair
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Elderly
import androidx.compose.material.icons.rounded.FaceRetouchingNatural
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalBar
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalFlorist
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.ShoppingBasket
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.LedgerTimeFormatters
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors
import kotlinx.coroutines.flow.collectLatest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong

fun categoryIcon(
    primary: String,
    secondary: String = "",
    type: TransactionType = TransactionType.EXPENSE
): ImageVector {
    if (type == TransactionType.INCOME) {
        return when (primary) {
            "工资" -> Icons.Rounded.AccountBalanceWallet
            "兼职" -> Icons.Rounded.Schedule
            "理财" -> Icons.AutoMirrored.Rounded.TrendingUp
            "礼金" -> Icons.Rounded.Redeem
            "退款" -> Icons.Rounded.CurrencyExchange
            "报销" -> Icons.Rounded.Receipt
            "闲置" -> Icons.Rounded.Storefront
            "转账" -> Icons.Rounded.SwapHoriz
            else -> Icons.Rounded.Savings
        }
    }
    return when {
        secondary == "饮品" -> Icons.Rounded.LocalCafe
        primary == "餐饮" -> Icons.Rounded.Restaurant
        primary == "购物" -> Icons.Rounded.ShoppingBag
        primary == "日用" -> Icons.Rounded.ShoppingBasket
        primary == "交通" -> Icons.Rounded.DirectionsBus
        primary == "蔬菜" -> Icons.Rounded.Eco
        primary == "水果" -> Icons.Rounded.LocalFlorist
        primary == "零食" -> Icons.Rounded.Cake
        primary == "运动" -> Icons.Rounded.FitnessCenter
        primary == "娱乐" -> Icons.Rounded.Mic
        primary == "通讯" -> Icons.Rounded.Call
        primary == "服饰" -> Icons.Rounded.Checkroom
        primary == "美容" -> Icons.Rounded.FaceRetouchingNatural
        primary == "住房" || primary == "居住" -> Icons.Rounded.Home
        primary == "居家" -> Icons.Rounded.Chair
        primary == "亲子" || primary == "孩子" -> Icons.Rounded.ChildCare
        primary == "长辈" -> Icons.Rounded.Elderly
        primary == "社交" -> Icons.Rounded.Groups
        primary == "旅行" -> Icons.Rounded.Flight
        primary == "烟酒" -> Icons.Rounded.LocalBar
        primary == "数码" -> Icons.Rounded.Devices
        primary == "汽车" -> Icons.Rounded.DirectionsCar
        primary == "医疗" -> Icons.Rounded.MedicalServices
        primary == "学习" -> Icons.Rounded.School
        primary == "宠物" -> Icons.Rounded.Pets
        primary == "礼金" -> Icons.Rounded.Redeem
        primary == "礼物" -> Icons.Rounded.CardGiftcard
        primary == "办公" -> Icons.Rounded.WorkOutline
        primary == "金融" -> Icons.Rounded.AccountBalance
        primary == "公益" -> Icons.Rounded.VolunteerActivism
        else -> Icons.AutoMirrored.Rounded.ReceiptLong
    }
}

/**
 * 为每个一级分类提供低饱和 MD3 柔和容器色与图标前景色（自动适配浅色/深色主题），
 * 用于记一笔宫格、容器形变浮卡、账单列表图标与详情页分类选择器，保持全应用视觉统一。
 */
@Composable
fun categoryAccentColors(
    primary: String,
    type: TransactionType = TransactionType.EXPENSE
): Pair<Color, Color> = categoryAccentColors(primary, type, MaterialTheme.colorScheme)

fun categoryAccentColors(
    primary: String,
    type: TransactionType,
    colorScheme: ColorScheme
): Pair<Color, Color> {
    val (bg, fg) = rawCategoryAccentColors(primary, type, colorScheme)
    val source = colorScheme.primary
    return LedgerSemanticColors.harmonize(bg, source) to LedgerSemanticColors.harmonize(fg, source)
}

private fun rawCategoryAccentColors(
    primary: String,
    type: TransactionType,
    colorScheme: ColorScheme
): Pair<Color, Color> {
    val isDark = colorScheme.surface.luminance() < 0.5f
    if (type == TransactionType.INCOME) {
        return when (primary) {
            "工资" -> if (isDark) Color(0xFF133326) to Color(0xFF72DFB3) else Color(0xFFE6F6EE) to Color(0xFF0D7F54)
            "兼职" -> if (isDark) Color(0xFF172947) to Color(0xFF8CB4FF) else Color(0xFFE8F1FF) to Color(0xFF1A56DB)
            "理财" -> if (isDark) Color(0xFF382A12) to Color(0xFFFFD073) else Color(0xFFFFF5E0) to Color(0xFFB06A00)
            "礼金" -> if (isDark) Color(0xFF3B1A1A) to Color(0xFFFF9C9C) else Color(0xFFFDECEC) to Color(0xFFC42E2E)
            "退款" -> if (isDark) Color(0xFF291E42) to Color(0xFFBEA4FF) else Color(0xFFEFEBFF) to Color(0xFF5D35BA)
            "报销" -> if (isDark) Color(0xFF123335) to Color(0xFF72E0E4) else Color(0xFFE6F7F7) to Color(0xFF007377)
            "闲置" -> if (isDark) Color(0xFF3A2315) to Color(0xFFFFB585) else Color(0xFFFFF1E6) to Color(0xFFC2570A)
            "转账" -> if (isDark) Color(0xFF14303B) to Color(0xFF7FD8F2) else Color(0xFFE8F4F8) to Color(0xFF0B6E8C)
            else -> if (isDark) {
                Color(0xFF113527) to Color(0xFF6EDBAE)
            } else {
                Color(0xFFE3F5EC) to Color(0xFF0E7C55)
            }
        }
    }
    return when (primary) {
        "餐饮", "蔬菜", "水果", "零食" -> if (isDark) Color(0xFF3A2315) to Color(0xFFFFB585) else Color(0xFFFFF1E6) to Color(0xFFC2570A)
        "购物", "日用" -> if (isDark) Color(0xFF3A1A2B) to Color(0xFFFF9EC7) else Color(0xFFFDECF3) to Color(0xFFB8296B)
        "交通", "汽车" -> if (isDark) Color(0xFF162944) to Color(0xFF8CC0FF) else Color(0xFFE6F2FF) to Color(0xFF155BC4)
        "居家", "住房", "居住" -> if (isDark) Color(0xFF143328) to Color(0xFF7BE0B8) else Color(0xFFE7F6EF) to Color(0xFF0E7A53)
        "娱乐" -> if (isDark) Color(0xFF2A1E45) to Color(0xFFC1A7FF) else Color(0xFFF1ECFF) to Color(0xFF6338C2)
        "服饰" -> if (isDark) Color(0xFF381B29) to Color(0xFFFFA4C8) else Color(0xFFFFF0F5) to Color(0xFFAD3366)
        "数码" -> if (isDark) Color(0xFF1A2847) to Color(0xFF94B8FF) else Color(0xFFEAEFFF) to Color(0xFF234BC2)
        "通讯" -> if (isDark) Color(0xFF12323B) to Color(0xFF76DCF0) else Color(0xFFE5F6FA) to Color(0xFF0A6D84)
        "美容" -> if (isDark) Color(0xFF3D1D2C) to Color(0xFFFFA8CC) else Color(0xFFFFEDF4) to Color(0xFFC23073)
        "运动" -> if (isDark) Color(0xFF193524) to Color(0xFF80E2A7) else Color(0xFFE8F8EE) to Color(0xFF187D44)
        "医疗" -> if (isDark) Color(0xFF3D1919) to Color(0xFFFF9B9B) else Color(0xFFFEECEC) to Color(0xFFC62828)
        "学习" -> if (isDark) Color(0xFF14303B) to Color(0xFF7FD8F2) else Color(0xFFE8F4F8) to Color(0xFF0B6E8C)
        "社交", "长辈", "礼金" -> if (isDark) Color(0xFF382B12) to Color(0xFFFFD175) else Color(0xFFFFF6E0) to Color(0xFFA86700)
        "旅行" -> if (isDark) Color(0xFF123335) to Color(0xFF72E0E4) else Color(0xFFE6F7F7) to Color(0xFF007377)
        "宠物" -> if (isDark) Color(0xFF33271B) to Color(0xFFE6BA8E) else Color(0xFFF5EFE6) to Color(0xFF8C5A2B)
        "亲子", "孩子" -> if (isDark) Color(0xFF3B281B) to Color(0xFFFFC194) else Color(0xFFFFF3E8) to Color(0xFFC2621A)
        "烟酒" -> if (isDark) Color(0xFF33202B) to Color(0xFFE0A3C4) else Color(0xFFF6ECF2) to Color(0xFF853661)
        "办公" -> if (isDark) Color(0xFF212B3D) to Color(0xFFA8BEE0) else Color(0xFFECF1F9) to Color(0xFF3B527A)
        "金融" -> if (isDark) Color(0xFF342B14) to Color(0xFFF2CA6E) else Color(0xFFFAF3E1) to Color(0xFF8C660C)
        "公益" -> if (isDark) Color(0xFF3B1E22) to Color(0xFFFF9EA8) else Color(0xFFFDEEEF) to Color(0xFFC43B4B)
        else -> colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
    }
}

@Composable
fun CategoryIconBadge(
    primary: String,
    secondary: String = "",
    type: TransactionType = TransactionType.EXPENSE,
    size: Dp = 44.dp
) {
    val (bgColor, fgColor) = categoryAccentColors(primary = primary, type = type)

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = categoryIcon(primary, secondary, type),
            contentDescription = primary,
            tint = fgColor,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/**
 * 仅当关联多条凭证（≥ 2）时显示，避免单条凭证制造视觉噪音。
 */
@Composable
fun MultiEvidenceBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 1) return
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Text(
            text = "${count}条凭证",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

private val rowIds = AtomicLong()
private fun nextRowId(): Long = rowIds.incrementAndGet()

data class EditableItemRow(
    val name: String = "",
    val quantityText: String = "1",
    val unitPriceText: String = "",
    val id: Long = nextRowId(),
    val isRemoving: Boolean = false
) {
    fun toExpenseItemOrNull(): ExpenseItem? {
        val cleanName = name.trim()
        if (isRemoving || cleanName.isBlank()) return null
        val qty = quantityText.trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
        val unitMinor = MoneyFormatters.parseSignedMajorToMinor(unitPriceText)
        return ExpenseItem(name = cleanName, quantity = qty, unitPriceMinor = unitMinor)
    }

    companion object {
        fun fromExpenseItem(item: ExpenseItem): EditableItemRow = EditableItemRow(
            name = item.name,
            quantityText = item.quantity.coerceAtLeast(1).toString(),
            unitPriceText = item.unitPriceMinor?.let { MoneyFormatters.formatPlainNumber(it) }.orEmpty()
        )
    }
}

/**
 * 多商品明细编辑区（每件商品含名称、数量与单价；套餐组合商品算 1 件）。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun ExpenseItemsEditor(
    rows: List<EditableItemRow>,
    onRowsChange: ((List<EditableItemRow>) -> List<EditableItemRow>) -> Unit,
    currency: String,
    locked: Boolean = false,
    initialFocusRowId: Long? = null
) {
    val initialRowIds = remember { rows.mapTo(mutableSetOf()) { it.id } }
    var focusRowId by remember { mutableStateOf(initialFocusRowId) }

    fun updateRow(updated: EditableItemRow) {
        onRowsChange { current ->
            current.map { if (it.id == updated.id && !it.isRemoving) updated else it }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "商品明细",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (locked) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "已锁定",
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            TextButton(
                onClick = {
                    val row = EditableItemRow()
                    focusRowId = row.id
                    onRowsChange { it + row }
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(2.dp))
                Text("添加商品")
            }
        }

        rows.forEachIndexed { index, row ->
            key(row.id) {
                val visibility = remember {
                    MutableTransitionState(row.id in initialRowIds && row.id != initialFocusRowId)
                }
                visibility.targetState = !row.isRemoving
                if (row.isRemoving && visibility.isIdle && !visibility.currentState) {
                    LaunchedEffect(row.id) {
                        onRowsChange { current -> current.filterNot { it.id == row.id } }
                    }
                }
                AnimatedVisibility(
                    visibleState = visibility,
                    enter = expandVertically(LedgerMotion.enterSpec()) + fadeIn(LedgerMotion.fadeSpec()),
                    exit = shrinkVertically(LedgerMotion.exitSpec()) + fadeOut(LedgerMotion.fadeSpec())
                ) {
                    val focus = remember { FocusRequester() }
                    val bringIntoView = remember { BringIntoViewRequester() }
                    var focused by remember { mutableStateOf(false) }
                    if (row.id == focusRowId && !row.isRemoving) {
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        if (focused) {
                            val density = LocalDensity.current
                            val ime = WindowInsets.ime
                            val imeTarget = WindowInsets.imeAnimationTarget
                            LaunchedEffect(visibility, ime, imeTarget, density) {
                                snapshotFlow {
                                    visibility.isIdle && ime.getBottom(density) == imeTarget.getBottom(density)
                                }.collectLatest { settled ->
                                    if (settled) bringIntoView.bringIntoView()
                                }
                            }
                        }
                    }
                    ExpenseItemFields(
                        row = row,
                        currency = currency,
                        showDivider = index < rows.lastIndex,
                        nameModifier = Modifier
                            .focusRequester(focus)
                            .bringIntoViewRequester(bringIntoView)
                            .onFocusChanged { focused = it.isFocused },
                        onChange = ::updateRow
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpenseItemFields(
    row: EditableItemRow,
    currency: String,
    showDivider: Boolean,
    nameModifier: Modifier,
    onChange: (EditableItemRow) -> Unit
) {
    Column(
        modifier = Modifier.padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                enabled = !row.isRemoving,
                value = row.name,
                onValueChange = { v ->
                    onChange(row.copy(name = v))
                },
                label = { Text("商品名称") },
                singleLine = true,
                modifier = Modifier.weight(1f).then(nameModifier)
            )
            IconButton(
                enabled = !row.isRemoving,
                onClick = { onChange(row.copy(isRemoving = true)) }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "删除商品",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                enabled = !row.isRemoving,
                value = row.quantityText,
                onValueChange = { v ->
                    val digitsOnly = v.filter { it.isDigit() }
                    onChange(row.copy(quantityText = digitsOnly))
                },
                label = { Text("数量") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(0.38f)
            )
            val isNegative = row.unitPriceText.trim().let { it.startsWith("-") || it.startsWith("−") }
            OutlinedTextField(
                enabled = !row.isRemoving,
                value = row.unitPriceText,
                onValueChange = { v ->
                    onChange(row.copy(unitPriceText = v))
                },
                label = { Text(if (isNegative) "优惠 ($currency)" else "单价 ($currency)") },
                trailingIcon = {
                    TextButton(
                        enabled = !row.isRemoving,
                        onClick = {
                            val trimmed = row.unitPriceText.trim()
                            val toggled = when {
                                trimmed.startsWith("-") -> trimmed.drop(1)
                                trimmed.startsWith("−") -> trimmed.drop(1)
                                trimmed.isEmpty() -> "-"
                                else -> "-$trimmed"
                            }
                            onChange(row.copy(unitPriceText = toggled))
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = if (isNegative) "− 优惠" else "±",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isNegative) {
                                LedgerSemanticColors.income()
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(0.62f)
            )
        }

        if (showDivider) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

val QUICK_PAYMENT_CHANNELS = listOf("微信支付", "支付宝", "云闪付", "银行卡", "现金")

/**
 * 消费时间选择行：点击依次通过 Material 3 DatePicker 与 TimePicker 修改日期和时间。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimePickerRow(
    epochMillis: Long,
    onEpochMillisChange: (Long) -> Unit,
    locked: Boolean = false
) {
    var showDatePicker by remember { mutableStateOf(false) }
    var pendingDate by remember { mutableStateOf<LocalDate?>(null) }

    val zone = ZoneId.systemDefault()
    val currentZdt = remember(epochMillis) { Instant.ofEpochMilli(epochMillis).atZone(zone) }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { showDatePicker = true }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "消费时间",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (locked) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "已锁定",
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Text(
                text = LedgerTimeFormatters.formatDateTime(epochMillis),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }

    if (showDatePicker) {
        val initialUtcMillis = currentZdt.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtcMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedUtc = datePickerState.selectedDateMillis
                        if (selectedUtc != null) {
                            pendingDate = Instant.ofEpochMilli(selectedUtc).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("下一步")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    val chosenDate = pendingDate
    if (chosenDate != null) {
        val timePickerState = rememberTimePickerState(
            initialHour = currentZdt.hour,
            initialMinute = currentZdt.minute,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = { pendingDate = null },
            title = { Text("选择时间") },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val newEpoch = chosenDate
                            .atTime(LocalTime.of(timePickerState.hour, timePickerState.minute))
                            .atZone(zone)
                            .toInstant()
                            .toEpochMilli()
                        onEpochMillisChange(newEpoch)
                        pendingDate = null
                    }
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDate = null }) { Text("取消") }
            }
        )
    }
}

/**
 * 支付渠道快捷选择（微信/支付宝/云闪付/银行卡/现金一键选，同时保留手填）。
 */
@Composable
fun PaymentChannelQuickSelector(
    value: String,
    onValueChange: (String) -> Unit,
    locked: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "支付渠道",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (locked) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "已锁定",
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QUICK_PAYMENT_CHANNELS.forEach { channel ->
                val selected = value == channel
                FilterChip(
                    selected = selected,
                    onClick = { onValueChange(if (selected) "" else channel) },
                    label = { Text(channel) }
                )
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text("或输入其他支付渠道") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * 统一 MD3 圆角币种下拉菜单：等宽符号 + 中文名 + ISO 简码 + 选中态高亮与勾选。
 */
@Composable
fun CurrencyDropdownMenu(
    expanded: Boolean,
    selectedCode: String,
    onSelect: (String) -> Unit,
    onDismissRequest: () -> Unit
) {
    val normalizedSelected = selectedCode.uppercase()
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
        shadowElevation = 10.dp
    ) {
        MoneyFormatters.supportedCurrencies.forEach { option ->
            val isSelected = option.code == normalizedSelected
            DropdownMenuItem(
                modifier = Modifier
                    .padding(horizontal = 6.dp, vertical = 1.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .then(
                        if (isSelected) {
                            Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                        } else {
                            Modifier
                        }
                    ),
                leadingIcon = {
                    Text(
                        text = option.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(34.dp)
                    )
                },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = option.nameZh,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        Text(
                            text = option.code,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                trailingIcon = {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "已选",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                onClick = {
                    onSelect(option.code)
                    onDismissRequest()
                }
            )
        }
    }
}
