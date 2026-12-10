package com.solstice.ledger.data.importing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import com.solstice.ledger.domain.importing.BatchChunk
import com.solstice.ledger.domain.importing.TabularBillParser
import com.solstice.ledger.domain.recognition.ImagePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 选中待识别的单个本地来源条目（用于选源清单展示与预处理）。
 */
data class SelectedImportSource(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val kind: ImportSourceKind
)

enum class ImportSourceKind(val label: String) {
    IMAGE("图片"),
    PDF("PDF"),
    EXCEL("Excel"),
    CSV("CSV"),
    TEXT("文本")
}

data class PreprocessResult(
    val chunks: List<BatchChunk>,
    val skippedFileWarnings: List<String> = emptyList()
)

/**
 * Android 本地零依赖预处理器：
 * - 普通图片：长边 ≤ 1440px JPEG 编码
 * - 超长账单截图（高宽比 > 2.2 且高 > 2000px）：自动按宽 1080px、高 1600px、重叠 220px 纵向切片（保证小字清晰不断行）
 * - PDF：Android 原生 PdfRenderer 逐页高清渲染白底图（支持非 seekable 流自动落地缓存临时文件并在结束后清理）
 * - CSV / TXT / XLSX：交由 TabularBillParser 本地解码与 25 行分批
 */
object BatchSourcePreprocessor {

    private const val NORMAL_IMAGE_MAX_SIDE = 1440
    private const val TALL_IMAGE_ASPECT_THRESHOLD = 2.2f
    private const val TALL_IMAGE_MIN_HEIGHT = 2000
    private const val TALL_SLICE_TARGET_WIDTH = 1080
    private const val TALL_SLICE_HEIGHT = 1600
    private const val TALL_SLICE_OVERLAP = 220
    private const val MAX_TALL_SLICES = 12

    private const val PDF_TARGET_WIDTH = 1440
    private const val PDF_MAX_PAGES = 30
    private const val JPEG_QUALITY = 82

    fun inspectUri(context: Context, uri: Uri, fallbackMime: String? = null): SelectedImportSource {
        var name = ""
        var size = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        val resolvedMime = context.contentResolver.getType(uri).orEmpty()
            .ifBlank { fallbackMime.orEmpty() }
            .lowercase(Locale.ROOT)
        val cleanName = name.ifBlank { uri.lastPathSegment?.substringAfterLast('/').orEmpty() }
            .ifBlank { defaultNameForMime(resolvedMime) }
        val kind = classifyKind(cleanName, resolvedMime)
        return SelectedImportSource(
            uri = uri,
            displayName = cleanName,
            mimeType = resolvedMime,
            sizeBytes = size,
            kind = kind
        )
    }

    fun isSupportedFileIntent(mimeType: String?, uri: Uri?): Boolean {
        val mime = mimeType.orEmpty().lowercase(Locale.ROOT)
        val path = uri?.lastPathSegment.orEmpty().lowercase(Locale.ROOT)
        if (mime.startsWith("image/")) return false
        return mime.contains("pdf") ||
            mime.contains("csv") ||
            mime.contains("spreadsheetml") ||
            mime.contains("ms-excel") ||
            mime == "text/plain" ||
            path.endsWith(".pdf") ||
            path.endsWith(".csv") ||
            path.endsWith(".xlsx") ||
            path.endsWith(".txt")
    }

    suspend fun preprocessAll(
        context: Context,
        sources: List<SelectedImportSource>
    ): PreprocessResult = withContext(Dispatchers.IO) {
        val chunks = ArrayList<BatchChunk>()
        val warnings = ArrayList<String>()

        for (src in sources) {
            try {
                when (src.kind) {
                    ImportSourceKind.IMAGE -> {
                        val imageChunks = decodeAndSliceImage(context, src, startIndex = chunks.size)
                        if (imageChunks.isEmpty()) {
                            warnings.add("${src.displayName}：无法读取图片内容")
                        } else {
                            chunks.addAll(imageChunks)
                        }
                    }
                    ImportSourceKind.PDF -> {
                        val pdfChunks = renderPdfToChunks(context, src, startIndex = chunks.size)
                        if (pdfChunks.isEmpty()) {
                            warnings.add("${src.displayName}：PDF 为空或无法渲染")
                        } else {
                            chunks.addAll(pdfChunks)
                        }
                    }
                    ImportSourceKind.EXCEL -> {
                        val bytes = readUriBytes(context, src.uri)
                        if (src.displayName.endsWith(".xls", ignoreCase = true) &&
                            !src.displayName.endsWith(".xlsx", ignoreCase = true)
                        ) {
                            warnings.add("${src.displayName}：暂不支持旧版 .xls，请另存为 .xlsx 或 .csv 后导入")
                        } else {
                            val parsed = TabularBillParser.parseXlsxToChunks(
                                bytes = bytes,
                                sourceName = src.displayName,
                                startChunkIndex = chunks.size
                            )
                            if (parsed.isEmpty()) {
                                warnings.add("${src.displayName}：未检测到可导入的数据行")
                            } else {
                                chunks.addAll(parsed)
                            }
                        }
                    }
                    ImportSourceKind.CSV, ImportSourceKind.TEXT -> {
                        val bytes = readUriBytes(context, src.uri)
                        val parsed = TabularBillParser.parseCsvOrTextToChunks(
                            bytes = bytes,
                            sourceName = src.displayName,
                            startChunkIndex = chunks.size
                        )
                        if (parsed.isEmpty()) {
                            warnings.add("${src.displayName}：文件内容为空或无有效记录")
                        } else {
                            chunks.addAll(parsed)
                        }
                    }
                }
            } catch (e: Exception) {
                warnings.add("${src.displayName}：${e.message ?: "读取失败"}")
            }
        }

        PreprocessResult(chunks = chunks, skippedFileWarnings = warnings)
    }

    private fun decodeAndSliceImage(
        context: Context,
        src: SelectedImportSource,
        startIndex: Int
    ): List<BatchChunk.ImageChunk> {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(src.uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return emptyList()

        val isTall = origH > origW * TALL_IMAGE_ASPECT_THRESHOLD && origH > TALL_IMAGE_MIN_HEIGHT
        val sampleSize = if (isTall) {
            calculateInSampleSize(origW, TALL_SLICE_TARGET_WIDTH * 2)
        } else {
            calculateInSampleSize(max(origW, origH), NORMAL_IMAGE_MAX_SIDE * 2)
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(src.uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return emptyList()

        try {
            if (!isTall) {
                val scaled = scaleBitmapMaxSide(decoded, NORMAL_IMAGE_MAX_SIDE)
                try {
                    val payload = encodeJpeg(scaled)
                    return listOf(
                        BatchChunk.ImageChunk(
                            index = startIndex,
                            sourceName = src.displayName,
                            pageOrSliceLabel = "",
                            image = payload
                        )
                    )
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            }

            // 超长账单截图：先按目标宽度缩放，再按固定高度 + 220px 重叠纵向切片
            val baseBitmap = if (decoded.width > TALL_SLICE_TARGET_WIDTH) {
                val scale = TALL_SLICE_TARGET_WIDTH.toFloat() / decoded.width.toFloat()
                val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, TALL_SLICE_TARGET_WIDTH, targetH, true)
            } else {
                decoded
            }

            try {
                val slices = ArrayList<BatchChunk.ImageChunk>()
                val step = (TALL_SLICE_HEIGHT - TALL_SLICE_OVERLAP).coerceAtLeast(400)
                var top = 0
                val totalH = baseBitmap.height
                while (top < totalH && slices.size < MAX_TALL_SLICES) {
                    val bottom = min(top + TALL_SLICE_HEIGHT, totalH)
                    val sliceH = bottom - top
                    if (sliceH <= 0) break
                    val crop = Bitmap.createBitmap(baseBitmap, 0, top, baseBitmap.width, sliceH)
                    val payload = try {
                        encodeJpeg(crop)
                    } finally {
                        crop.recycle()
                    }
                    slices.add(
                        BatchChunk.ImageChunk(
                            index = startIndex + slices.size,
                            sourceName = src.displayName,
                            pageOrSliceLabel = "第 ${slices.size + 1} 段",
                            image = payload
                        )
                    )
                    if (bottom >= totalH) break
                    top += step
                }
                return slices
            } finally {
                if (baseBitmap !== decoded) baseBitmap.recycle()
            }
        } finally {
            decoded.recycle()
        }
    }

    private fun renderPdfToChunks(
        context: Context,
        src: SelectedImportSource,
        startIndex: Int
    ): List<BatchChunk.ImageChunk> {
        var tempFile: File? = null
        val pfd: ParcelFileDescriptor = try {
            context.contentResolver.openFileDescriptor(src.uri, "r")
                ?: throw IllegalStateException("无法打开 PDF 文件")
        } catch (_: Exception) {
            tempFile = copyUriToCacheTempFile(context, src.uri, ".pdf")
            ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        val renderer = try {
            PdfRenderer(pfd)
        } catch (_: Exception) {
            runCatching { pfd.close() }
            if (tempFile == null) {
                tempFile = copyUriToCacheTempFile(context, src.uri, ".pdf")
                val fallbackPfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                return renderOpenedPdf(fallbackPfd, tempFile, src.displayName, startIndex)
            }
            tempFile.delete()
            throw IllegalStateException("PDF 文件损坏或已加密（暂不支持带密码 PDF）")
        }

        return try {
            renderPagesWithRenderer(renderer, src.displayName, startIndex)
        } finally {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
            tempFile?.delete()
        }
    }

    private fun renderOpenedPdf(
        pfd: ParcelFileDescriptor,
        tempFile: File,
        sourceName: String,
        startIndex: Int
    ): List<BatchChunk.ImageChunk> {
        var renderer: PdfRenderer? = null
        return try {
            renderer = PdfRenderer(pfd)
            renderPagesWithRenderer(renderer, sourceName, startIndex)
        } catch (e: Exception) {
            throw IllegalStateException("PDF 无法打开或已加密", e)
        } finally {
            runCatching { renderer?.close() }
            runCatching { pfd.close() }
            tempFile.delete()
        }
    }

    private fun renderPagesWithRenderer(
        renderer: PdfRenderer,
        sourceName: String,
        startIndex: Int
    ): List<BatchChunk.ImageChunk> {
        val pageCount = min(renderer.pageCount, PDF_MAX_PAGES)
        val result = ArrayList<BatchChunk.ImageChunk>(pageCount)
        for (pageIndex in 0 until pageCount) {
            renderer.openPage(pageIndex).use { page ->
                val scale = (PDF_TARGET_WIDTH.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1f, 3f)
                val bmpW = (page.width * scale).roundToInt().coerceIn(1, 2048)
                val bmpH = (page.height * scale).roundToInt().coerceIn(1, 3200)
                val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val payload = encodeJpeg(bitmap)
                    result.add(
                        BatchChunk.ImageChunk(
                            index = startIndex + result.size,
                            sourceName = sourceName,
                            pageOrSliceLabel = "第 ${pageIndex + 1}/$pageCount 页",
                            image = payload
                        )
                    )
                } finally {
                    bitmap.recycle()
                }
            }
        }
        return result
    }

    private fun copyUriToCacheTempFile(context: Context, uri: Uri, suffix: String): File {
        val file = File.createTempFile("batch_import_", suffix, context.cacheDir)
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        } ?: run {
            file.delete()
            throw IllegalStateException("无法读取文件内容")
        }
        return file
    }

    private fun readUriBytes(context: Context, uri: Uri): ByteArray =
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("无法读取文件流")

    private fun scaleBitmapMaxSide(bitmap: Bitmap, maxSide: Int): Bitmap {
        val maxDim = max(bitmap.width, bitmap.height)
        if (maxDim <= maxSide) return bitmap
        val scale = maxSide.toFloat() / maxDim.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    }

    private fun encodeJpeg(bitmap: Bitmap): ImagePayload {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return ImagePayload(
            base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP),
            mimeType = "image/jpeg"
        )
    }

    private fun calculateInSampleSize(actualSize: Int, targetSize: Int): Int {
        var sample = 1
        while (actualSize / (sample * 2) >= targetSize) {
            sample *= 2
        }
        return sample
    }

    private fun classifyKind(name: String, mime: String): ImportSourceKind {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            mime.startsWith("image/") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".png") || lower.endsWith(".webp") -> ImportSourceKind.IMAGE
            mime.contains("pdf") || lower.endsWith(".pdf") -> ImportSourceKind.PDF
            mime.contains("spreadsheetml") || mime.contains("ms-excel") ||
                lower.endsWith(".xlsx") || lower.endsWith(".xls") -> ImportSourceKind.EXCEL
            mime.contains("csv") || lower.endsWith(".csv") -> ImportSourceKind.CSV
            else -> ImportSourceKind.TEXT
        }
    }

    private fun defaultNameForMime(mime: String): String = when {
        mime.startsWith("image/") -> "账单截图.jpg"
        mime.contains("pdf") -> "账单文件.pdf"
        mime.contains("spreadsheetml") -> "账单表格.xlsx"
        mime.contains("csv") -> "账单明细.csv"
        else -> "账单文件.txt"
    }
}
