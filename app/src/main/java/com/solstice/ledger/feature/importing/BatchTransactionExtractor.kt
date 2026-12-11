package com.solstice.ledger.feature.importing

import com.solstice.ledger.core.ai.ImagePayload

/**
 * 面向批量导入引擎的窄 AI 提取接口。
 */
interface BatchTransactionExtractor {
    /** 从一段已预处理的账单文本/表格分片中提取全部候选记录 */
    suspend fun extractBatchFromTextChunk(
        chunkText: String,
        headerHint: String,
        sourceLabel: String
    ): BatchExtractionResult

    /** 从一张或多张账单截图/PDF 渲染页中提取全部候选记录 */
    suspend fun extractBatchFromImages(
        images: List<ImagePayload>,
        sourceLabel: String
    ): BatchExtractionResult
}
