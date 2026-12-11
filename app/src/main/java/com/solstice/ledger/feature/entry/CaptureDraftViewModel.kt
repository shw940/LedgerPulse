package com.solstice.ledger.feature.entry

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.media.ImageTranscoder
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.ExtractedTransaction
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.TransactionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_PICK_IMAGES = 5

internal enum class RecognizeBannerTone { LOADING, SUCCESS, ERROR }

internal data class RecognizeBannerState(val tone: RecognizeBannerTone, val message: String)

internal data class CaptureEntryUiState(
    val transactionType: TransactionType = TransactionType.EXPENSE,
    val categoryPrimary: String = CategoryTaxonomy.defaultCategory(transactionType),
    val categorySecondary: String = "",
    val expression: String = "",
    val currency: String = "CNY",
    val occurredAt: Long = System.currentTimeMillis(),
    val bannerState: RecognizeBannerState? = null,
    val autoPickerConsumed: Boolean = false,
    val pendingDraft: PendingExpenseDraft? = null
) {
    val isRecognizing: Boolean get() = bannerState?.tone == RecognizeBannerTone.LOADING
    val vlmMerchant: String get() = pendingDraft?.merchant.orEmpty()
    val vlmPurchasePlatform: String get() = pendingDraft?.purchasePlatform.orEmpty()
    val vlmPaymentChannel: String get() = pendingDraft?.paymentChannel.orEmpty()
    val vlmFundingAccount: String get() = pendingDraft?.fundingAccount.orEmpty()
    val vlmItems: List<ExpenseItem> get() = pendingDraft?.items.orEmpty()
    val hiddenOrderNo: String get() = pendingDraft?.orderNo.orEmpty()
    val recognizerTag: String get() = pendingDraft?.recognizerTag.orEmpty()
    val recognizedFromPhotos: Boolean get() = pendingDraft?.fromScreenshot == true

    fun withDraft(draft: PendingExpenseDraft, expression: String) = copy(
        transactionType = draft.transactionType,
        categoryPrimary = draft.categoryPrimary,
        categorySecondary = draft.categorySecondary,
        expression = expression,
        currency = draft.currency,
        occurredAt = draft.occurredAt,
        pendingDraft = draft
    )
}

internal sealed interface CaptureFlowEvent {
    data object NavigateToConfirm : CaptureFlowEvent
    data class ShowMessage(val message: String) : CaptureFlowEvent
}

internal class CaptureDraftViewModel private constructor(
    private val appContext: Context,
    private val recognizeScreenshots: suspend (List<ImagePayload>) -> ExtractedTransaction
) : ViewModel() {
    private val mutableState = MutableStateFlow(CaptureEntryUiState())
    val uiState: StateFlow<CaptureEntryUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<CaptureFlowEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()
    private var recognitionJob: Job? = null

    fun setTransactionType(type: TransactionType) {
        mutableState.update { state ->
            if (state.categoryPrimary in CategoryTaxonomy.categoriesFor(type)) {
                state.copy(transactionType = type)
            } else {
                state.copy(
                    transactionType = type,
                    categoryPrimary = CategoryTaxonomy.defaultCategory(type),
                    categorySecondary = ""
                )
            }
        }
    }

    fun selectCategory(primary: String, secondary: String) {
        mutableState.update { it.copy(categoryPrimary = primary, categorySecondary = secondary) }
    }

    fun updateExpression(next: String) {
        mutableState.update { it.copy(expression = next) }
    }

    fun setCurrency(code: String) {
        mutableState.update { it.copy(currency = code) }
    }

    fun setOccurredAt(millis: Long) {
        mutableState.update { it.copy(occurredAt = millis) }
    }

    fun markAutoPickerConsumed() {
        mutableState.update { it.copy(autoPickerConsumed = true) }
    }

    fun recognizeUris(uris: List<Uri>) {
        val selected = uris.take(MAX_PICK_IMAGES)
        if (selected.isEmpty()) return
        recognitionJob?.cancel()
        recognitionJob = viewModelScope.launch {
            val message = if (selected.size == 1) "正在识别图片..." else "正在联合识别 ${selected.size} 张图片..."
            setBanner(RecognizeBannerTone.LOADING, message)
            try {
                val extracted = withContext(Dispatchers.IO) {
                    val images = selected.mapNotNull { uri ->
                        ImageTranscoder.encodeUriToJpegBase64(appContext, uri)?.let { base64 ->
                            ImagePayload(base64 = base64, mimeType = "image/jpeg")
                        }
                    }
                    check(images.isNotEmpty()) { "无法读取所选图片" }
                    recognizeScreenshots(images)
                }
                if (extracted.isAmbiguous || !extracted.isExpense) {
                    setBanner(RecognizeBannerTone.ERROR, extracted.ignoreReason.ifBlank {
                        if (extracted.isAmbiguous) "检测到多笔不同订单，请分开选图识别" else "未识别到有效收支记录"
                    })
                    return@launch
                }

                val (primary, secondary) = CategoryTaxonomy.normalize(
                    extracted.categoryPrimary, extracted.categorySecondary, type = extracted.transactionType
                )
                val draft = PendingExpenseDraft(
                    transactionType = extracted.transactionType,
                    amountMinor = extracted.amountMinor,
                    currency = extracted.currency.ifBlank { "CNY" }.uppercase(),
                    merchant = extracted.merchant.trim(),
                    categoryPrimary = primary,
                    categorySecondary = secondary,
                    items = extracted.items,
                    purchasePlatform = extracted.purchasePlatform.trim(),
                    paymentChannel = extracted.paymentChannel.trim(),
                    fundingAccount = extracted.fundingAccount.trim(),
                    orderNo = extracted.orderNo.trim(),
                    occurredAt = extracted.occurredAt ?: uiState.value.occurredAt,
                    fromScreenshot = true,
                    recognizerTag = extracted.recognizerTag
                )
                mutableState.update {
                    it.withDraft(draft, LedgerCalculator.formatMinor(draft.amountMinor, draft.currency)).copy(
                        bannerState = RecognizeBannerState(
                            RecognizeBannerTone.SUCCESS, "已识别${draft.transactionType.label}，点下一步确认保存"
                        )
                    )
                }
                eventChannel.send(CaptureFlowEvent.NavigateToConfirm)
            } catch (e: CancellationException) {
                if (isActive) mutableState.update { it.copy(bannerState = null) }
                throw e
            } catch (e: Exception) {
                setBanner(RecognizeBannerTone.ERROR, "识别失败：${e.message ?: "请检查多模态模型配置"}")
            }
        }
    }

    private fun setBanner(tone: RecognizeBannerTone, message: String) {
        mutableState.update { it.copy(bannerState = RecognizeBannerState(tone, message)) }
    }

    fun prepareManualOrEditedDraft(): PendingExpenseDraft? {
        val state = uiState.value
        val amount = LedgerCalculator.evaluateToMinor(state.expression)
        if (amount == null) {
            eventChannel.trySend(CaptureFlowEvent.ShowMessage("请输入大于 0 的金额"))
            return null
        }
        val draft = PendingExpenseDraft(
            transactionType = state.transactionType,
            amountMinor = amount,
            currency = state.currency,
            merchant = state.vlmMerchant,
            categoryPrimary = state.categoryPrimary,
            categorySecondary = state.categorySecondary,
            items = state.vlmItems,
            purchasePlatform = state.vlmPurchasePlatform,
            paymentChannel = state.vlmPaymentChannel,
            fundingAccount = state.vlmFundingAccount,
            orderNo = state.hiddenOrderNo,
            note = state.pendingDraft?.note.orEmpty(),
            occurredAt = state.occurredAt,
            fromScreenshot = state.recognizedFromPhotos,
            recognizerTag = state.recognizerTag
        )
        mutableState.update { it.copy(pendingDraft = draft) }
        return draft
    }

    fun updatePendingDraft(updated: PendingExpenseDraft) {
        mutableState.update { state ->
            val expression = if (updated.amountMinor == state.pendingDraft?.amountMinor) {
                state.expression
            } else {
                LedgerCalculator.formatMinor(updated.amountMinor, updated.currency)
            }
            state.withDraft(updated, expression)
        }
    }

    fun clearPendingDraft() {
        mutableState.update { it.copy(pendingDraft = null) }
    }

    companion object {
        fun factory(
            appContext: Context,
            recognizeScreenshots: suspend (List<ImagePayload>) -> ExtractedTransaction
        ): ViewModelProvider.Factory {
            val application = appContext.applicationContext
            return viewModelFactory {
                initializer { CaptureDraftViewModel(application, recognizeScreenshots) }
            }
        }
    }
}
