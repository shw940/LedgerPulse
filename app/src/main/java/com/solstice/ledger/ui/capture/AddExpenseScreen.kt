package com.solstice.ledger.ui.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.solstice.ledger.domain.model.CategoryTaxonomy
import com.solstice.ledger.domain.model.ExpenseItem
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.MoneyFormatters
import com.solstice.ledger.domain.model.TransactionType
import com.solstice.ledger.domain.recognition.ImagePayload
import com.solstice.ledger.ui.components.CurrencyDropdownMenu
import com.solstice.ledger.ui.components.categoryAccentColors
import com.solstice.ledger.ui.components.categoryIcon
import com.solstice.ledger.ui.components.pressScaleEffect
import com.solstice.ledger.ui.components.rememberLedgerHaptics
import com.solstice.ledger.ui.detail.PendingExpenseDraft
import com.solstice.ledger.ui.theme.LedgerMotion
import com.solstice.ledger.ui.theme.LedgerSemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.roundToLong

private const val MAX_PICK_IMAGES = 5

private enum class RecognizeBannerTone { LOADING, SUCCESS, ERROR }

private data class RecognizeBannerState(
    val tone: RecognizeBannerTone,
    val message: String
)

/**
 * 记账页计算器算式求值器（支持 + / - 连续运算与 2 位小数约束）
 */
internal object LedgerCalculator {
    fun appendDigit(expr: String, digit: Char): String {
        val lastToken = currentOperand(expr)
        val dotIndex = lastToken.indexOf('.')
        if (dotIndex >= 0 && lastToken.length - dotIndex - 1 >= 2) return expr
        if (lastToken == "0") {
            return expr.dropLast(1) + digit
        }
        if (lastToken.length >= 10) return expr
        return expr + digit
    }

    fun appendDot(expr: String): String {
        val lastToken = currentOperand(expr)
        if (lastToken.contains('.')) return expr
        return if (lastToken.isEmpty()) "${expr}0." else "$expr."
    }

    fun appendOperator(expr: String, op: Char): String {
        if (expr.isEmpty()) return ""
        val last = expr.last()
        return when {
            last == '+' || last == '-' -> expr.dropLast(1) + op
            last == '.' -> expr.dropLast(1) + op
            else -> expr + op
        }
    }

    fun backspace(expr: String): String = if (expr.isNotEmpty()) expr.dropLast(1) else ""

    fun hasPendingOperator(expr: String): Boolean =
        expr.drop(1).any { it == '+' || it == '-' }

    fun evaluateToMinor(expr: String): Long? {
        if (expr.isBlank()) return null
        val cleaned = expr.trimEnd('+', '-', '.')
        if (cleaned.isBlank()) return null

        var acc = 0.0
        var sign = 1
        var numBuf = StringBuilder()

        fun flush() {
            if (numBuf.isNotEmpty()) {
                val v = numBuf.toString().toDoubleOrNull() ?: 0.0
                acc += sign * v
                numBuf = StringBuilder()
            }
        }

        for (i in cleaned.indices) {
            val ch = cleaned[i]
            if ((ch == '+' || ch == '-') && i > 0) {
                flush()
                sign = if (ch == '+') 1 else -1
            } else {
                numBuf.append(ch)
            }
        }
        flush()

        val minor = (acc * 100.0).roundToLong()
        return minor.takeIf { it > 0L }
    }

    private fun currentOperand(expr: String): String {
        val idx = maxOf(expr.lastIndexOf('+'), expr.lastIndexOf('-'))
        return if (idx < 0) expr else expr.substring(idx + 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddExpenseScreen(
    autoLaunchPicker: Boolean,
    sharedImageUris: List<Uri>,
    onClearSharedImages: () -> Unit,
    onBack: () -> Unit,
    onRecognizeScreenshots: suspend (images: List<ImagePayload>) -> ExtractedTransaction,
    onProceedToConfirm: (PendingExpenseDraft) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = rememberLedgerHaptics()
    val amountAlpha = remember { Animatable(1f) }
    val snackbarHostState = remember { SnackbarHostState() }

    var transactionType by remember { mutableStateOf(TransactionType.EXPENSE) }
    var categoryPrimary by remember { mutableStateOf(CategoryTaxonomy.defaultCategory(TransactionType.EXPENSE)) }
    var categorySecondary by remember { mutableStateOf("") }

    // 方案 A：容器形变 + 焦外柔焦浮卡状态（0 布局位移、GPU 物理弹簧）
    var focusedPrimary by remember { mutableStateOf<String?>(null) }
    var renderedPrimary by remember { mutableStateOf<String?>(null) }
    val morphProgress = remember { Animatable(0f) }
    var stageCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    var originCenterInStage by remember { mutableStateOf(Offset.Zero) }
    val cellCoordinates = remember(transactionType) { HashMap<String, LayoutCoordinates>() }

    var expression by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("CNY") }
    var occurredAt by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 识图提取到的补充字段保留在内存中，点「完成」后随账单一并写入并跳转详情页可微调
    var vlmMerchant by remember { mutableStateOf("") }
    var vlmPurchasePlatform by remember { mutableStateOf("") }
    var vlmPaymentChannel by remember { mutableStateOf("") }
    var vlmFundingAccount by remember { mutableStateOf("") }
    var vlmItems by remember { mutableStateOf<List<ExpenseItem>>(emptyList()) }
    var hiddenOrderNo by remember { mutableStateOf("") }
    var recognizerTag by remember { mutableStateOf("VLM") }
    var recognizedFromPhotos by remember { mutableStateOf(false) }

    var recognizeJob by remember { mutableStateOf<Job?>(null) }
    var isRecognizing by remember { mutableStateOf(false) }
    var bannerState by remember { mutableStateOf<RecognizeBannerState?>(null) }
    var autoPickerConsumed by remember { mutableStateOf(false) }

    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pendingPickedDate by remember { mutableStateOf<LocalDate?>(null) }

    val primaryCategories = remember(transactionType) { CategoryTaxonomy.categoriesFor(transactionType) }

    // 切换支出/收入时重置分类并收起焦外浮卡
    LaunchedEffect(transactionType) {
        focusedPrimary = null
        if (categoryPrimary !in primaryCategories) {
            categoryPrimary = CategoryTaxonomy.defaultCategory(transactionType)
            categorySecondary = ""
        }
    }

    // 驱动方案 A 容器形变弹簧动画：打开轻微弹性，收起干脆回缩至原图标坐标
    LaunchedEffect(focusedPrimary) {
        val target = focusedPrimary
        if (target != null) {
            renderedPrimary = target
            morphProgress.animateTo(
                targetValue = 1f,
                animationSpec = LedgerMotion.morphOpen
            )
        } else if (renderedPrimary != null) {
            morphProgress.animateTo(
                targetValue = 0f,
                animationSpec = LedgerMotion.morphClose
            )
            renderedPrimary = null
        }
    }

    BackHandler(enabled = focusedPrimary != null) {
        focusedPrimary = null
    }

    fun openFocusCardFor(cat: String) {
        val icon = cellCoordinates[cat]
        val stage = stageCoordinates
        originCenterInStage = if (icon != null && icon.isAttached && stage != null && stage.isAttached) {
            icon.boundsInRoot().center - stage.boundsInRoot().topLeft
        } else {
            Offset(stageSize.width / 2f, stageSize.height / 2f)
        }
        focusedPrimary = cat
    }

    fun appendNumber(key: Char) {
        focusedPrimary = null
        val next = if (key == '.') {
            LedgerCalculator.appendDot(expression)
        } else {
            LedgerCalculator.appendDigit(expression, key)
        }
        if (next == expression) {
            haptics.reject()
            scope.launch {
                amountAlpha.snapTo(0.55f)
                amountAlpha.animateTo(1f, LedgerMotion.fadeSpec(LedgerMotion.SHORT))
            }
        } else {
            expression = next
        }
    }

    fun runVlmOnUris(uris: List<Uri>) {
        val selected = uris.take(MAX_PICK_IMAGES)
        if (selected.isEmpty()) return
        recognizeJob?.cancel()
        recognizeJob = scope.launch {
            isRecognizing = true
            bannerState = RecognizeBannerState(
                tone = RecognizeBannerTone.LOADING,
                message = if (selected.size == 1) "正在识别图片..." else "正在联合识别 ${selected.size} 张图片..."
            )
            try {
                val payloads = withContext(Dispatchers.IO) {
                    selected.mapNotNull { uri ->
                        encodeUriToJpegBase64(context, uri)?.let { base64 ->
                            ImagePayload(base64 = base64, mimeType = "image/jpeg")
                        }
                    }
                }
                if (payloads.isEmpty()) {
                    throw IllegalStateException("无法读取所选图片")
                }
                val extracted = onRecognizeScreenshots(payloads)
                if (!extracted.isExpense || extracted.amountMinor <= 0L) {
                    bannerState = RecognizeBannerState(
                        tone = RecognizeBannerTone.ERROR,
                        message = extracted.ignoreReason.ifBlank { "未识别到有效收支记录" }
                    )
                } else {
                    val (normP, normS) = CategoryTaxonomy.normalize(
                        extracted.categoryPrimary,
                        extracted.categorySecondary,
                        type = extracted.transactionType
                    )
                    val resolvedCurrency = extracted.currency.ifBlank { "CNY" }.uppercase()
                    val resolvedOccurredAt = extracted.occurredAt ?: occurredAt
                    transactionType = extracted.transactionType
                    categoryPrimary = normP
                    categorySecondary = normS
                    focusedPrimary = null
                    expression = MoneyFormatters.formatPlainNumber(extracted.amountMinor)
                    currency = resolvedCurrency
                    occurredAt = resolvedOccurredAt
                    vlmMerchant = extracted.merchant.trim()
                    vlmPurchasePlatform = extracted.purchasePlatform.trim()
                    vlmPaymentChannel = extracted.paymentChannel.trim()
                    vlmFundingAccount = extracted.fundingAccount.trim()
                    vlmItems = extracted.items
                    hiddenOrderNo = extracted.orderNo.trim()
                    recognizerTag = extracted.recognizerTag
                    recognizedFromPhotos = true
                    bannerState = RecognizeBannerState(
                        tone = RecognizeBannerTone.SUCCESS,
                        message = "已识别${extracted.transactionType.label}，点下一步确认保存"
                    )
                    // 识图成功后不提前写库，直接带完整草稿进入确认页核对后保存
                    onProceedToConfirm(
                        PendingExpenseDraft(
                            transactionType = extracted.transactionType,
                            amountMinor = extracted.amountMinor,
                            currency = resolvedCurrency,
                            merchant = extracted.merchant.trim(),
                            categoryPrimary = normP,
                            categorySecondary = normS,
                            items = extracted.items,
                            purchasePlatform = extracted.purchasePlatform.trim(),
                            paymentChannel = extracted.paymentChannel.trim(),
                            fundingAccount = extracted.fundingAccount.trim(),
                            orderNo = extracted.orderNo.trim(),
                            note = "",
                            occurredAt = resolvedOccurredAt,
                            fromScreenshot = true,
                            recognizerTag = extracted.recognizerTag
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                bannerState = RecognizeBannerState(
                    tone = RecognizeBannerTone.ERROR,
                    message = "识别失败：${e.message ?: "请检查多模态模型配置"}"
                )
            } finally {
                isRecognizing = false
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_PICK_IMAGES)
    ) { uris ->
        if (uris.isNotEmpty()) {
            runVlmOnUris(uris)
        }
    }

    LaunchedEffect(sharedImageUris) {
        if (sharedImageUris.isNotEmpty()) {
            val copy = sharedImageUris.toList()
            onClearSharedImages()
            runVlmOnUris(copy)
        }
    }

    LaunchedEffect(autoLaunchPicker) {
        if (autoLaunchPicker && !autoPickerConsumed && sharedImageUris.isEmpty()) {
            autoPickerConsumed = true
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }

    fun proceedToConfirm() {
        val parsedMinor = LedgerCalculator.evaluateToMinor(expression)
        if (parsedMinor == null) {
            scope.launch { snackbarHostState.showSnackbar("请输入大于 0 的金额") }
            return
        }
        onProceedToConfirm(
            PendingExpenseDraft(
                transactionType = transactionType,
                amountMinor = parsedMinor,
                currency = currency,
                merchant = if (recognizedFromPhotos) vlmMerchant else "",
                categoryPrimary = categoryPrimary,
                categorySecondary = categorySecondary,
                items = if (recognizedFromPhotos) vlmItems else emptyList(),
                purchasePlatform = if (recognizedFromPhotos) vlmPurchasePlatform else "",
                paymentChannel = if (recognizedFromPhotos) vlmPaymentChannel else "",
                fundingAccount = if (recognizedFromPhotos) vlmFundingAccount else "",
                orderNo = if (recognizedFromPhotos) hiddenOrderNo else "",
                note = "",
                occurredAt = occurredAt,
                fromScreenshot = recognizedFromPhotos,
                recognizerTag = if (recognizedFromPhotos) recognizerTag else ""
            )
        )
    }

    val zone = ZoneId.systemDefault()
    val dateLabel = remember(occurredAt) {
        val picked = Instant.ofEpochMilli(occurredAt).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        when (picked) {
            today -> "今天"
            today.minusDays(1) -> "昨天"
            else -> picked.format(DateTimeFormatter.ofPattern("M/d"))
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.width(168.dp)) {
                        TransactionType.entries.forEachIndexed { idx, type ->
                            SegmentedButton(
                                selected = transactionType == type,
                                onClick = { transactionType = type },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = idx,
                                    count = TransactionType.entries.size
                                ),
                                icon = {}
                            ) {
                                Text(type.label, maxLines = 1)
                            }
                        }
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isRecognizing,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        if (isRecognizing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = "上传照片识别",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("识图")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // 1. 可滑动一级分类 4 列宫格 + 方案 A 容器形变 & 毛玻璃焦外浮卡
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clipToBounds()
                    .onGloballyPositioned { stageCoordinates = it }
                    .onSizeChanged { stageSize = it }
            ) {
                val maxBlurPx = with(density) { 10.dp.toPx() }
                AnimatedContent(
                    targetState = transactionType,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        (fadeIn(LedgerMotion.enterSpec()) +
                            slideInVertically(LedgerMotion.enterSpec()) { h -> h / 16 }) togetherWith
                            fadeOut(LedgerMotion.exitSpec()) using
                            SizeTransform { _, _ -> LedgerMotion.sizeChange }
                    },
                    label = "categoryGridTypeSwitch"
                ) { targetType ->
                    val targetCategories = remember(targetType) { CategoryTaxonomy.categoriesFor(targetType) }
                    val targetRows = remember(targetCategories) { targetCategories.chunked(4) }
                    val gridListState = rememberLazyListState()
                    LazyColumn(
                        state = gridListState,
                        userScrollEnabled = focusedPrimary == null,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = morphProgress.value.coerceIn(0f, 1f)
                                val scale = lerp(1f, 0.93f, p)
                                scaleX = scale
                                scaleY = scale
                                alpha = lerp(1f, 0.44f, p)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && p > 0.01f) {
                                    val r = (p * maxBlurPx).coerceAtLeast(0.5f)
                                    renderEffect = AndroidRenderEffect
                                        .createBlurEffect(r, r, Shader.TileMode.CLAMP)
                                        .asComposeRenderEffect()
                                } else {
                                    renderEffect = null
                                }
                            },
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val banner = bannerState
                        if (banner != null) {
                            item(key = "recognize_banner") {
                                RecognizeStatusBanner(
                                    state = banner,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = LedgerMotion.fadeSpec(),
                                        placementSpec = LedgerMotion.itemPlacement,
                                        fadeOutSpec = LedgerMotion.fadeSpec()
                                    )
                                )
                            }
                        }

                        itemsIndexed(targetRows, key = { idx, _ -> "row_${targetType.name}_$idx" }) { _, rowItems ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem(
                                        fadeInSpec = LedgerMotion.fadeSpec(),
                                        placementSpec = LedgerMotion.itemPlacement,
                                        fadeOutSpec = LedgerMotion.fadeSpec()
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowItems.forEach { cat ->
                                    val isSelected = targetType == transactionType && categoryPrimary == cat
                                    val activeSubForCat = if (isSelected) categorySecondary else ""
                                    CategoryGridCell(
                                        label = cat,
                                        subLabel = activeSubForCat,
                                        type = targetType,
                                        selected = isSelected,
                                        onIconPositioned = { coordinates ->
                                            if (targetType == transactionType) {
                                                cellCoordinates[cat] = coordinates
                                            }
                                        },
                                        onClick = {
                                            if (targetType != transactionType) return@CategoryGridCell
                                            if (categoryPrimary != cat) {
                                                categoryPrimary = cat
                                                categorySecondary = ""
                                            }
                                            val subs = CategoryTaxonomy.subcategoriesFor(cat, targetType)
                                            if (subs.isNotEmpty()) {
                                                openFocusCardFor(cat)
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(4 - rowItems.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // 方案 A 前景层：柔焦遮罩 + 从点击图标坐标弹簧形变的二级细类焦点卡
                val activeFocusCat = renderedPrimary
                if (activeFocusCat != null) {
                    val subCategories = remember(activeFocusCat, transactionType) {
                        CategoryTaxonomy.subcategoriesFor(activeFocusCat, transactionType)
                    }
                    val scrimColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.50f)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = morphProgress.value.coerceIn(0f, 1f) }
                            .background(scrimColor)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }
                            ) {
                                focusedPrimary = null
                            }
                    )

                    SubcategoryFocusMorphCard(
                        primaryCategory = activeFocusCat,
                        subCategories = subCategories,
                        selectedSecondary = if (categoryPrimary == activeFocusCat) categorySecondary else "",
                        type = transactionType,
                        progressProvider = { morphProgress.value },
                        stageSize = stageSize,
                        originCenterInStage = originCenterInStage,
                        onSelectSubcategory = { sub ->
                            categoryPrimary = activeFocusCat
                            categorySecondary = if (categorySecondary == sub) "" else sub
                            focusedPrimary = null
                        },
                        onSelectPrimaryOnly = {
                            categoryPrimary = activeFocusCat
                            categorySecondary = ""
                            focusedPrimary = null
                        },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 20.dp)
                    )
                }
            }

            // 2. 底部 Google Pixel Calculator 质感 MD3 键盘托盘（聚焦币种、分类摘要、金额与时间）
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    onClick = { showCurrencyMenu = true }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)
                                    ) {
                                        Text(
                                            text = MoneyFormatters.currencyChipLabel(currency),
                                            style = MaterialTheme.typography.labelLarge,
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

                            val capsuleBg by animateColorAsState(
                                targetValue = if (transactionType == TransactionType.INCOME) {
                                    LedgerSemanticColors.incomeContainer()
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                animationSpec = LedgerMotion.fadeSpec(),
                                label = "catCapsuleBg"
                            )
                            val capsuleFg by animateColorAsState(
                                targetValue = if (transactionType == TransactionType.INCOME) {
                                    LedgerSemanticColors.income()
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                animationSpec = LedgerMotion.fadeSpec(),
                                label = "catCapsuleFg"
                            )
                            Surface(
                                shape = CircleShape,
                                color = capsuleBg,
                                modifier = Modifier.weight(1f, fill = false),
                                onClick = {
                                    if (focusedPrimary == categoryPrimary) {
                                        focusedPrimary = null
                                    } else {
                                        openFocusCardFor(categoryPrimary)
                                    }
                                }
                            ) {
                                val catText = if (categorySecondary.isNotBlank()) {
                                    "$categoryPrimary · $categorySecondary"
                                } else {
                                    categoryPrimary
                                }
                                Text(
                                    text = catText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = capsuleFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        val amountColor by animateColorAsState(
                            targetValue = if (transactionType == TransactionType.INCOME) {
                                LedgerSemanticColors.income()
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            animationSpec = LedgerMotion.fadeSpec(),
                            label = "amountColor"
                        )
                        Text(
                            text = expression.ifBlank { "0.00" },
                            style = when (expression.length) {
                                in 0..6 -> MaterialTheme.typography.displaySmall
                                in 7..10 -> MaterialTheme.typography.headlineMedium
                                else -> MaterialTheme.typography.titleLarge
                            },
                            color = amountColor,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.End,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState(), reverseScrolling = true)
                                .graphicsLayer { alpha = amountAlpha.value }
                        )
                    }

                    // Pixel 风格胶囊数字键盘
                    val hasOp = LedgerCalculator.hasPendingOperator(expression)
                    val canSubmit = !isRecognizing && LedgerCalculator.evaluateToMinor(expression) != null
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeypadTextKey("7", Modifier.weight(1f)) { appendNumber('7') }
                            KeypadTextKey("8", Modifier.weight(1f)) { appendNumber('8') }
                            KeypadTextKey("9", Modifier.weight(1f)) { appendNumber('9') }
                            KeypadDateKey(label = dateLabel, modifier = Modifier.weight(1f)) {
                                focusedPrimary = null
                                showDatePicker = true
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeypadTextKey("4", Modifier.weight(1f)) { appendNumber('4') }
                            KeypadTextKey("5", Modifier.weight(1f)) { appendNumber('5') }
                            KeypadTextKey("6", Modifier.weight(1f)) { appendNumber('6') }
                            KeypadTextKey("+", Modifier.weight(1f), tonal = true) {
                                focusedPrimary = null
                                expression = LedgerCalculator.appendOperator(expression, '+')
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeypadTextKey("1", Modifier.weight(1f)) { appendNumber('1') }
                            KeypadTextKey("2", Modifier.weight(1f)) { appendNumber('2') }
                            KeypadTextKey("3", Modifier.weight(1f)) { appendNumber('3') }
                            KeypadTextKey("−", Modifier.weight(1f), tonal = true) {
                                focusedPrimary = null
                                expression = LedgerCalculator.appendOperator(expression, '-')
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeypadTextKey(".", Modifier.weight(1f)) { appendNumber('.') }
                            KeypadTextKey("0", Modifier.weight(1f)) { appendNumber('0') }
                            KeypadBackspaceKey(Modifier.weight(1f)) {
                                focusedPrimary = null
                                expression = LedgerCalculator.backspace(expression)
                            }
                            KeypadSubmitKey(
                                label = if (hasOp) "=" else "下一步",
                                enabled = hasOp || canSubmit,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    focusedPrimary = null
                                    if (hasOp) {
                                        val evaluated = LedgerCalculator.evaluateToMinor(expression)
                                        if (evaluated != null) {
                                            expression = MoneyFormatters.formatPlainNumber(evaluated)
                                        } else {
                                            scope.launch { snackbarHostState.showSnackbar("算式结果需大于 0") }
                                        }
                                    } else {
                                        proceedToConfirm()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val currentZdt = Instant.ofEpochMilli(occurredAt).atZone(zone)
        val initialUtcMillis = currentZdt.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtcMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedUtc = datePickerState.selectedDateMillis
                        if (selectedUtc != null) {
                            pendingPickedDate = Instant.ofEpochMilli(selectedUtc).atZone(ZoneOffset.UTC).toLocalDate()
                            showDatePicker = false
                            showTimePicker = true
                        } else {
                            showDatePicker = false
                        }
                    }
                ) { Text("下一步") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    val chosenDate = pendingPickedDate
    if (showTimePicker && chosenDate != null) {
        val currentZdt = Instant.ofEpochMilli(occurredAt).atZone(zone)
        val timePickerState = rememberTimePickerState(
            initialHour = currentZdt.hour,
            initialMinute = currentZdt.minute,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = {
                showTimePicker = false
                pendingPickedDate = null
            },
            title = { Text("选择时间") },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        occurredAt = chosenDate
                            .atTime(LocalTime.of(timePickerState.hour, timePickerState.minute))
                            .atZone(zone)
                            .toInstant()
                            .toEpochMilli()
                        showTimePicker = false
                        pendingPickedDate = null
                    }
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showTimePicker = false
                        pendingPickedDate = null
                    }
                ) { Text("取消") }
            }
        )
    }
}

@Composable
private fun RecognizeStatusBanner(state: RecognizeBannerState, modifier: Modifier = Modifier) {
    val bg by animateColorAsState(
        targetValue = when (state.tone) {
            RecognizeBannerTone.LOADING -> MaterialTheme.colorScheme.secondaryContainer
            RecognizeBannerTone.SUCCESS -> MaterialTheme.colorScheme.primaryContainer
            RecognizeBannerTone.ERROR -> MaterialTheme.colorScheme.errorContainer
        },
        animationSpec = LedgerMotion.fadeSpec(),
        label = "recognizeBannerColor"
    )
    val fg = when (state.tone) {
        RecognizeBannerTone.LOADING -> MaterialTheme.colorScheme.onSecondaryContainer
        RecognizeBannerTone.SUCCESS -> MaterialTheme.colorScheme.onPrimaryContainer
        RecognizeBannerTone.ERROR -> MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = bg,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedContent(
                targetState = state.tone,
                transitionSpec = { fadeIn(LedgerMotion.fadeSpec()) togetherWith fadeOut(LedgerMotion.fadeSpec()) },
                contentAlignment = Alignment.Center,
                label = "recognizeBannerIcon"
            ) { tone ->
                when (tone) {
                    RecognizeBannerTone.LOADING -> CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = fg
                    )
                    RecognizeBannerTone.SUCCESS -> Icon(
                        imageVector = Icons.Rounded.CheckCircleOutline,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(18.dp)
                    )
                    RecognizeBannerTone.ERROR -> Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = state.message,
                style = MaterialTheme.typography.bodySmall,
                color = fg,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CategoryGridCell(
    label: String,
    subLabel: String,
    type: TransactionType,
    selected: Boolean,
    onIconPositioned: (LayoutCoordinates) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (pastelBg, pastelFg) = categoryAccentColors(primary = label, type = type)
    val incomeColor = LedgerSemanticColors.income()
    val onIncomeColor = if (LedgerSemanticColors.isDarkSurface()) Color(0xFF062116) else Color.White
    val targetBg = when {
        selected && type == TransactionType.INCOME -> incomeColor
        selected -> MaterialTheme.colorScheme.primary
        else -> pastelBg
    }
    val targetFg = when {
        selected && type == TransactionType.INCOME -> onIncomeColor
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> pastelFg
    }
    val bg by animateColorAsState(targetValue = targetBg, animationSpec = LedgerMotion.fadeSpec(), label = "catCellBg")
    val fg by animateColorAsState(targetValue = targetFg, animationSpec = LedgerMotion.fadeSpec(), label = "catCellFg")
    val labelColor by animateColorAsState(
        targetValue = when {
            selected && type == TransactionType.INCOME -> incomeColor
            selected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = LedgerMotion.fadeSpec(),
        label = "catCellLabel"
    )
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .pressScaleEffect(interactionSource)
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .onGloballyPositioned(onIconPositioned)
                .then(
                    if (selected) {
                        Modifier.shadow(
                            elevation = 6.dp,
                            shape = CircleShape,
                            ambientColor = bg,
                            spotColor = bg
                        )
                    } else {
                        Modifier
                    }
                )
                .clip(CircleShape)
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = categoryIcon(primary = label, secondary = subLabel, type = type),
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(24.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 方案 A：从被点击一级图标的真实屏幕坐标弹簧形变而来的磨砂玻璃二级细类焦点卡。
 * 全程在 graphicsLayer 绘制阶段插值，零重排零掉帧；细类芯片采用错峰物理弹簧弹入。
 */
@Composable
private fun SubcategoryFocusMorphCard(
    primaryCategory: String,
    subCategories: List<String>,
    selectedSecondary: String,
    type: TransactionType,
    progressProvider: () -> Float,
    stageSize: IntSize,
    originCenterInStage: Offset,
    onSelectSubcategory: (String) -> Unit,
    onSelectPrimaryOnly: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val iconPx = with(density) { 50.dp.toPx() }
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val (accentBg, accentFg) = categoryAccentColors(primary = primaryCategory, type = type)
    val onIncomeColor = if (LedgerSemanticColors.isDarkSurface()) Color(0xFF062116) else Color.White
    val activeChipBg = if (type == TransactionType.INCOME) {
        LedgerSemanticColors.income()
    } else {
        MaterialTheme.colorScheme.primary
    }
    val activeChipFg = if (type == TransactionType.INCOME) {
        onIncomeColor
    } else {
        MaterialTheme.colorScheme.onPrimary
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
        shadowElevation = 16.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { cardSize = it }
            .graphicsLayer {
                val p = progressProvider()
                val pClamped = p.coerceIn(0f, 1f)
                val targetCenterX = stageSize.width / 2f
                val targetCenterY = stageSize.height / 2f
                val dx = originCenterInStage.x - targetCenterX
                val dy = originCenterInStage.y - targetCenterY

                val minSx = if (cardSize.width > 0) (iconPx / cardSize.width).coerceIn(0.16f, 0.36f) else 0.22f
                val minSy = if (cardSize.height > 0) (iconPx / cardSize.height).coerceIn(0.20f, 0.42f) else 0.26f

                translationX = dx * (1f - p)
                translationY = dy * (1f - p)
                scaleX = lerp(minSx, 1f, p).coerceAtLeast(0.14f)
                scaleY = lerp(minSy, 1f, p).coerceAtLeast(0.14f)
                alpha = (pClamped * 2.6f).coerceIn(0f, 1f)
                shape = RoundedCornerShape(lerp(64f, 28f, pClamped).dp)
                clip = true
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(accentBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = categoryIcon(primaryCategory, selectedSecondary, type),
                            contentDescription = primaryCategory,
                            tint = accentFg,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = primaryCategory,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "选择二级细类（可选）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = onSelectPrimaryOnly
                ) {
                    Text(
                        text = "仅记一级",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            val subRows = remember(subCategories) { subCategories.chunked(3) }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                subRows.forEachIndexed { rowIdx, rowSubs ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        rowSubs.forEachIndexed { colIdx, sub ->
                            val itemIndex = rowIdx * 3 + colIdx
                            val isSubSelected = selectedSecondary == sub
                            StaggeredSubcategoryPill(
                                keyToken = primaryCategory,
                                index = itemIndex,
                                label = sub,
                                selected = isSubSelected,
                                activeBg = activeChipBg,
                                activeFg = activeChipFg,
                                onClick = { onSelectSubcategory(sub) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(3 - rowSubs.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StaggeredSubcategoryPill(
    keyToken: String,
    index: Int,
    label: String,
    selected: Boolean,
    activeBg: androidx.compose.ui.graphics.Color,
    activeFg: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val enterAnim = remember(keyToken, index) { Animatable(0f) }
    LaunchedEffect(keyToken, index) {
        enterAnim.snapTo(0f)
        delay(index.toLong() * LedgerMotion.STAGGER_STEP_MS)
        enterAnim.animateTo(
            targetValue = 1f,
            animationSpec = LedgerMotion.staggerItem
        )
    }

    val containerColor = if (selected) activeBg else MaterialTheme.colorScheme.surfaceContainerHigh
    val contentColor = if (selected) activeFg else MaterialTheme.colorScheme.onSurface

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = if (selected) null else BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        ),
        modifier = modifier
            .height(42.dp)
            .graphicsLayer {
                val v = enterAnim.value
                val clamped = v.coerceIn(0f, 1f)
                alpha = clamped
                val s = lerp(0.84f, 1f, v).coerceAtLeast(0.75f)
                scaleX = s
                scaleY = s
                translationY = (1f - v) * 8.dp.toPx()
            }
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun rememberKeypadInteractionSource(): MutableInteractionSource {
    val haptics = rememberLedgerHaptics()
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(source, haptics) {
        source.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press) haptics.keyTap()
        }
    }
    return source
}

@Composable
private fun KeypadTextKey(
    text: String,
    modifier: Modifier = Modifier,
    tonal: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (tonal) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = modifier
            .height(52.dp)
            .clip(CircleShape)
            .clickable(interactionSource = rememberKeypadInteractionSource(), indication = ripple(), onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleLarge,
                color = if (tonal) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun KeypadDateKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier
            .height(52.dp)
            .clip(CircleShape)
            .clickable(interactionSource = rememberKeypadInteractionSource(), indication = ripple(), onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.CalendarToday,
                contentDescription = "选择日期",
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun KeypadBackspaceKey(
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = modifier
            .height(52.dp)
            .clip(CircleShape)
            .clickable(interactionSource = rememberKeypadInteractionSource(), indication = ripple(), onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                contentDescription = "删除",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun KeypadSubmitKey(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "submitKeyBg"
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = LedgerMotion.fadeSpec(),
        label = "submitKeyFg"
    )
    val interactionSource = rememberKeypadInteractionSource()
    Surface(
        shape = CircleShape,
        color = bg,
        modifier = modifier
            .height(52.dp)
            .pressScaleEffect(interactionSource)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick
            )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = fg
            )
        }
    }
}

private fun encodeUriToJpegBase64(context: Context, uri: Uri): String? {
    val input = context.contentResolver.openInputStream(uri) ?: return null
    val original = input.use { BitmapFactory.decodeStream(it) } ?: return null
    val maxSide = 1280
    val scale = max(original.width, original.height).toFloat() / maxSide
    val scaled = if (scale > 1f) {
        Bitmap.createScaledBitmap(
            original,
            (original.width / scale).toInt().coerceAtLeast(1),
            (original.height / scale).toInt().coerceAtLeast(1),
            true
        )
    } else {
        original
    }
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
    if (scaled !== original) scaled.recycle()
    original.recycle()
    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}
