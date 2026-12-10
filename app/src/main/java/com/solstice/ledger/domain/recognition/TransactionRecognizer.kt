package com.solstice.ledger.domain.recognition

import com.solstice.ledger.domain.importing.BatchExtractionResult
import com.solstice.ledger.domain.model.AiEndpointConfig
import com.solstice.ledger.domain.model.CandidateExpenseContext
import com.solstice.ledger.domain.model.Expense
import com.solstice.ledger.domain.model.ExtractedTransaction
import com.solstice.ledger.domain.model.MatchDecision
import com.solstice.ledger.domain.model.MergedExpensePayload
import com.solstice.ledger.domain.model.RawNotificationInput
import com.solstice.ledger.domain.model.TransactionEvidence

class RecognitionException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class ImagePayload(
    val base64: String,
    val mimeType: String
)

/**
 * 信息识别、语义交易关联与多模态模型管理抽象接口（单一多模态模型，支持 OpenAI 兼容 / Gemini / Claude）。
 */
interface TransactionRecognizer {
    /** 从单条系统通知提取结构化支出信息 */
    suspend fun extractFromNotification(input: RawNotificationInput): ExtractedTransaction

    /** 从用户上传的一张或多张照片/截图联合提取唯一一条结构化支出信息（原图不落盘） */
    suspend fun extractFromScreenshots(images: List<ImagePayload>): ExtractedTransaction

    /** 判断新凭证与本地候选账单的关系（MATCH 同时返回补全后的 mergedExpense） */
    suspend fun decideMatch(
        newEvidence: TransactionEvidence,
        candidates: List<CandidateExpenseContext>
    ): MatchDecision

    /** 待确认箱合并或详情页手动合并两笔账单时返回合并结果 */
    suspend fun mergeIntoExpense(
        target: Expense,
        targetEvidences: List<TransactionEvidence>,
        incomingEvidences: List<TransactionEvidence>
    ): MergedExpensePayload

    /** 拉取远端可用模型列表 */
    suspend fun fetchModels(config: AiEndpointConfig): Result<List<String>>

    /** 测试连接并真实校验多模态图像识别能力（发送 16×16 纯红色图片并验证颜色识别） */
    suspend fun testMultimodalConnection(config: AiEndpointConfig): Result<String>

    /** 批量导入：从一段已预处理的账单文本/表格分片中提取全部候选记录 */
    suspend fun extractBatchFromTextChunk(
        chunkText: String,
        headerHint: String,
        sourceLabel: String
    ): BatchExtractionResult = throw UnsupportedOperationException("当前识别器未实现批量文本提取")

    /** 批量导入：从一张或多张账单截图/PDF渲染页中提取全部候选记录 */
    suspend fun extractBatchFromImages(
        images: List<ImagePayload>,
        sourceLabel: String
    ): BatchExtractionResult = throw UnsupportedOperationException("当前识别器未实现批量图像提取")
}
