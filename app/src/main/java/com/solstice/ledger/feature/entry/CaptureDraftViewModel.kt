package com.solstice.ledger.feature.entry

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.media.ImageTranscoder
import com.solstice.ledger.core.model.CategoryTaxonomy
import com.solstice.ledger.core.model.ExtractedTransaction
import com.solstice.ledger.core.model.PendingExpenseDraft
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.core.store.FixedPlan
import com.solstice.ledger.core.store.RepeatPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_PICK_IMAGES = 5

internal enum class RecognizeBannerTone { LOADING, SUCCESS, ERROR }

internal data class RecognizeBannerState(val tone: RecognizeBannerTone, val message: String)

internal data class CaptureEntryUiState(
    val draft: PendingExpenseDraft,
    val expression: String = "",
    val period: RepeatPeriod? = null,
    val intervalText: String = "1",
    val editingPlan: FixedPlan? = null,
    val bannerState: RecognizeBannerState? = null,
    val autoPickerConsumed: Boolean = false
) {
    val isRecognizing: Boolean get() = bannerState?.tone == RecognizeBannerTone.LOADING
    val amount: Long? get() = when (expression.lastOrNull()) {
        '+', '-' -> null
        else -> LedgerCalculator.evaluateToMinor(expression)
    }

    val hasCategory: Boolean get() = CategoryTaxonomy.isValidSelection(
        draft.transactionType, draft.categoryPrimary, draft.categorySecondary
    )

    val interval: Int? get() = intervalText.toIntOrNull()?.takeIf { it > 0 }

    fun switchType(type: TransactionType): CaptureEntryUiState {
        if (editingPlan != null || draft.fromScreenshot || type == draft.transactionType) return this
        return copy(
            draft = draft.copy(transactionType = type, categoryPrimary = "", categorySecondary = ""),
            period = null, intervalText = "1", bannerState = null
        )
    }

    fun toPlan(today: LocalDate): FixedPlan {
        require(draft.transactionType == TransactionType.EXPENSE && !draft.fromScreenshot && hasCategory)
        val start = Instant.ofEpochMilli(draft.occurredAt).atZone(ZoneId.systemDefault())
        val day = start.toLocalDate().toEpochDay()
        return FixedPlan(
            id = editingPlan?.id ?: 0L, name = draft.merchant.trim(), amount = requireNotNull(amount),
            currency = draft.currency, category = draft.categoryPrimary, secondary = draft.categorySecondary,
            startDay = day, period = requireNotNull(period), interval = requireNotNull(interval),
            paused = editingPlan?.paused == true,
            activeFrom = if (editingPlan == null) day else today.toEpochDay(),
            startMinute = start.hour * 60 + start.minute, note = draft.note.trim()
        )
    }

    companion object {
        fun newEntry(
            type: TransactionType, occurredAt: Long = System.currentTimeMillis(),
            fixed: Boolean = false, currency: String = "CNY"
        ) = CaptureEntryUiState(
            draft = PendingExpenseDraft(type, 0, currency, categoryPrimary = "", occurredAt = occurredAt),
            period = RepeatPeriod.MONTHLY.takeIf { fixed && type == TransactionType.EXPENSE }
        )

        fun edit(plan: FixedPlan) = CaptureEntryUiState(
            draft = PendingExpenseDraft(
                transactionType = TransactionType.EXPENSE, amountMinor = plan.amount, currency = plan.currency,
                merchant = plan.name, categoryPrimary = plan.category, categorySecondary = plan.secondary,
                note = plan.note, occurredAt = plan.start().atTime(plan.time() ?: LocalTime.now())
                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            ),
            expression = LedgerCalculator.formatMinor(plan.amount, plan.currency),
            period = plan.period, intervalText = plan.interval.toString(), editingPlan = plan
        )
    }
}

internal class CaptureDraftViewModel private constructor(
    private val appContext: Context,
    private val recognizeScreenshots: suspend (List<ImagePayload>) -> ExtractedTransaction
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        CaptureEntryUiState.newEntry(TransactionType.EXPENSE)
    )
    val uiState: StateFlow<CaptureEntryUiState> = mutableState.asStateFlow()
    private var recognitionJob: Job? = null

    fun start(entry: CaptureEntryUiState) {
        recognitionJob?.cancel()
        mutableState.value = entry
    }

    fun update(entry: CaptureEntryUiState) {
        if (!uiState.value.isRecognizing) mutableState.value = entry
    }

    fun markAutoPickerConsumed() {
        mutableState.update { it.copy(autoPickerConsumed = true) }
    }

    fun recognizeUris(uris: List<Uri>) {
        val selected = uris.take(MAX_PICK_IMAGES)
        if (selected.isEmpty() || uiState.value.draft.transactionType != TransactionType.EXPENSE || uiState.value.period != null) return
        recognitionJob?.cancel()
        recognitionJob = viewModelScope.launch {
            val message = if (selected.size == 1) "正在识别…" else "正在识别 ${selected.size} 张图片…"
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
                if (extracted.isAmbiguous || !extracted.isExpense || extracted.transactionType != TransactionType.EXPENSE) {
                    setBanner(RecognizeBannerTone.ERROR, extracted.ignoreReason.ifBlank {
                        if (extracted.isAmbiguous) "包含多笔订单，请分开识别" else "未识别到支出，收入请手动录入"
                    })
                    return@launch
                }

                val draft = PendingExpenseDraft(
                    transactionType = extracted.transactionType,
                    amountMinor = extracted.amountMinor,
                    currency = extracted.currency.ifBlank { "CNY" }.uppercase(),
                    merchant = extracted.merchant.trim(),
                    categoryPrimary = extracted.categoryPrimary,
                    categorySecondary = extracted.categorySecondary,
                    itemSummary = extracted.itemSummary.trim(),
                    fundingAccount = extracted.fundingAccount.trim(),
                    note = extracted.note.trim(),
                    occurredAt = extracted.occurredAt ?: uiState.value.draft.occurredAt,
                    fromScreenshot = true,
                    recognizerTag = extracted.recognizerTag
                )
                mutableState.update {
                    it.copy(
                        draft = draft, expression = LedgerCalculator.formatMinor(draft.amountMinor, draft.currency),
                        bannerState = RecognizeBannerState(
                            RecognizeBannerTone.SUCCESS, "请核对识别结果后保存"
                        )
                    )
                }
            } catch (e: CancellationException) {
                if (isActive) mutableState.update { it.copy(bannerState = null) }
                throw e
            } catch (e: Exception) {
                AppLogger.w("Screenshot", "单笔识图失败 images=${selected.size} 异常=${e.javaClass.simpleName}")
                setBanner(RecognizeBannerTone.ERROR, "识别失败：${e.message ?: "请检查多模态模型配置"}")
            }
        }
    }

    private fun setBanner(tone: RecognizeBannerTone, message: String) {
        mutableState.update { it.copy(bannerState = RecognizeBannerState(tone, message)) }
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
