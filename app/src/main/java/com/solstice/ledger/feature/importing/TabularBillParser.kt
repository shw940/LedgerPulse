package com.solstice.ledger.feature.importing

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * 纯 JVM 零依赖账单文件解析器：
 * - 自动探测 UTF-8（含 BOM）与 GB18030/GBK（兼容支付宝中文账单 CSV）
 * - 原生解析 .xlsx（ZipInputStream + DOM XML，支持 sharedStrings / inlineStr / 空白列对齐 / Excel 序列日期）
 * - 智能跳过微信/支付宝导出文件顶部说明区，自动识别表头并按 25 行 / 6000 字符切分为 BatchChunk.TextChunk
 */
object TabularBillParser {

    const val DEFAULT_MAX_ROWS_PER_CHUNK = 25
    const val DEFAULT_MAX_CHARS_PER_CHUNK = 6_000
    private const val MAX_XLSX_ENTRY_BYTES = 20L * 1024L * 1024L

    private val HEADER_KEYWORDS = listOf(
        "交易时间", "交易创建时间", "付款时间", "记账日期", "交易日期", "时间", "日期",
        "交易对方", "商户", "收/支", "收支", "交易类型", "金额", "金额(元)", "交易金额",
        "商品", "商品说明", "支付方式", "收/付款方式", "当前状态", "交易状态", "交易单号",
        "date", "time", "amount", "merchant", "description", "type", "category"
    )

    private val EXCEL_EPOCH_DATE: LocalDate = LocalDate.of(1899, 12, 30)
    private val DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val DATE_ONLY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

    /**
     * 智能解码文本字节流：先严格按 UTF-8 解码，遇到非法字节自动回退 GB18030（覆盖 GBK / GB2312）。
     */
    fun decodeBytesSmart(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val hasUtf8Bom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        val payload = if (hasUtf8Bom) bytes.copyOfRange(3, bytes.size) else bytes

        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(payload)).toString()
        } catch (_: Exception) {
            val gb = runCatching { Charset.forName("GB18030") }
                .getOrElse { Charset.forName("GBK") }
            String(payload, gb)
        }.removePrefix("\uFEFF")
    }

    /**
     * 解析 CSV 或纯文本账单为分批文本块。
     */
    fun parseCsvOrTextToChunks(
        bytes: ByteArray,
        sourceName: String,
        startChunkIndex: Int = 0,
        maxRowsPerChunk: Int = DEFAULT_MAX_ROWS_PER_CHUNK,
        maxCharsPerChunk: Int = DEFAULT_MAX_CHARS_PER_CHUNK
    ): List<BatchChunk.TextChunk> {
        val text = decodeBytesSmart(bytes)
        if (text.isBlank()) return emptyList()
        val isCsvLike = sourceName.endsWith(".csv", ignoreCase = true) || looksLikeDelimitedTable(text)
        val rows = if (isCsvLike) {
            parseCsvRows(text)
        } else {
            text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { listOf(it) }
                .toList()
        }
        return rowsToChunks(
            rawRows = rows,
            sourceName = sourceName,
            startChunkIndex = startChunkIndex,
            maxRowsPerChunk = maxRowsPerChunk,
            maxCharsPerChunk = maxCharsPerChunk
        )
    }

    /**
     * 零依赖解析 .xlsx（OOXML）为分批文本块。
     */
    fun parseXlsxToChunks(
        bytes: ByteArray,
        sourceName: String,
        startChunkIndex: Int = 0,
        maxRowsPerChunk: Int = DEFAULT_MAX_ROWS_PER_CHUNK,
        maxCharsPerChunk: Int = DEFAULT_MAX_CHARS_PER_CHUNK
    ): List<BatchChunk.TextChunk> {
        val rows = parseXlsxRows(bytes)
        if (rows.isEmpty()) return emptyList()
        return rowsToChunks(
            rawRows = rows,
            sourceName = sourceName,
            startChunkIndex = startChunkIndex,
            maxRowsPerChunk = maxRowsPerChunk,
            maxCharsPerChunk = maxCharsPerChunk
        )
    }

    internal fun parseXlsxRows(bytes: ByteArray): List<List<String>> {
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.trimStart('/')
                if (!entry.isDirectory && isRelevantXlsxEntry(name)) {
                    entries[name] = readBoundedBytes(zis, MAX_XLSX_ENTRY_BYTES)
                }
                zis.closeEntry()
            }
        }

        val sheetBytes = entries["xl/worksheets/sheet1.xml"]
            ?: entries.entries
                .filter { it.key.startsWith("xl/worksheets/sheet") && it.key.endsWith(".xml") }
                .minByOrNull { it.key }
                ?.value
            ?: throw IllegalArgumentException("未在 Excel 文件中找到有效工作表")

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) }.orEmpty()
        val dateStyleIndices = entries["xl/styles.xml"]?.let { parseDateStyleIndices(it) }.orEmpty()

        return parseWorksheetXml(sheetBytes, sharedStrings, dateStyleIndices)
    }

    private fun isRelevantXlsxEntry(name: String): Boolean =
        name == "xl/sharedStrings.xml" ||
            name == "xl/styles.xml" ||
            (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))

    private fun readBoundedBytes(zis: ZipInputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalArgumentException("文件内容过大，超过单表 20MB 上限")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun newSafeDocBuilder(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val doc = newSafeDocBuilder().newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        val siNodes = doc.getElementsByTagName("si")
        val list = ArrayList<String>(siNodes.length)
        for (i in 0 until siNodes.length) {
            val si = siNodes.item(i) as? Element ?: continue
            val tNodes = si.getElementsByTagName("t")
            val sb = StringBuilder()
            for (j in 0 until tNodes.length) {
                sb.append(tNodes.item(j).textContent.orEmpty())
            }
            list.add(sb.toString())
        }
        return list
    }

    private fun parseDateStyleIndices(xmlBytes: ByteArray): Set<Int> {
        val doc = runCatching {
            newSafeDocBuilder().newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        }.getOrNull() ?: return emptySet()

        val customDateFmtIds = HashSet<Int>()
        val numFmts = doc.getElementsByTagName("numFmt")
        for (i in 0 until numFmts.length) {
            val el = numFmts.item(i) as? Element ?: continue
            val id = el.getAttribute("numFmtId").toIntOrNull() ?: continue
            val code = el.getAttribute("formatCode").lowercase(Locale.ROOT)
            if (looksLikeDateFormatCode(code)) {
                customDateFmtIds.add(id)
            }
        }

        val dateStyles = HashSet<Int>()
        val cellXfsList = doc.getElementsByTagName("cellXfs")
        if (cellXfsList.length > 0) {
            val cellXfs = cellXfsList.item(0) as? Element
            val children = cellXfs?.childNodes
            if (children != null) {
                var xfIdx = 0
                for (i in 0 until children.length) {
                    val el = children.item(i) as? Element ?: continue
                    if (el.tagName != "xf") continue
                    val fmtId = el.getAttribute("numFmtId").toIntOrNull() ?: -1
                    if (isBuiltInExcelDateFmt(fmtId) || fmtId in customDateFmtIds) {
                        dateStyles.add(xfIdx)
                    }
                    xfIdx++
                }
            }
        }
        return dateStyles
    }

    private fun isBuiltInExcelDateFmt(id: Int): Boolean =
        id in 14..22 || id in 27..36 || id in 45..47 || id in 50..58

    private fun looksLikeDateFormatCode(code: String): Boolean {
        val cleaned = code.replace(Regex("\"[^\"]*\""), "").replace(Regex("\\[[^]]*]"), "")
        return cleaned.contains("yy") || cleaned.contains("dd") ||
            (cleaned.contains("mm") && (cleaned.contains("hh") || cleaned.contains("/") || cleaned.contains("-")))
    }

    private fun parseWorksheetXml(
        xmlBytes: ByteArray,
        sharedStrings: List<String>,
        dateStyleIndices: Set<Int>
    ): List<List<String>> {
        val doc = newSafeDocBuilder().newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        val rowNodes = doc.getElementsByTagName("row")
        val rows = ArrayList<List<String>>(rowNodes.length)

        for (i in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val cells = rowEl.getElementsByTagName("c")
            if (cells.length == 0) continue

            val rowValues = ArrayList<String>()
            var nextCol = 0
            for (j in 0 until cells.length) {
                val cellEl = cells.item(j) as? Element ?: continue
                val ref = cellEl.getAttribute("r")
                val colIdx = parseColumnIndex(ref) ?: nextCol
                while (rowValues.size < colIdx) {
                    rowValues.add("")
                }
                rowValues.add(extractCellValue(cellEl, sharedStrings, dateStyleIndices).trim())
                nextCol = colIdx + 1
            }

            while (rowValues.isNotEmpty() && rowValues.last().isEmpty()) {
                rowValues.removeAt(rowValues.lastIndex)
            }
            if (rowValues.any { it.isNotEmpty() }) {
                rows.add(rowValues)
            }
        }
        return rows
    }

    private fun parseColumnIndex(cellRef: String): Int? {
        if (cellRef.isBlank()) return null
        var col = 0
        var hasLetter = false
        for (ch in cellRef) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
                hasLetter = true
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
                hasLetter = true
            } else {
                break
            }
        }
        return if (hasLetter) col - 1 else null
    }

    private fun extractCellValue(
        cellEl: Element,
        sharedStrings: List<String>,
        dateStyleIndices: Set<Int>
    ): String {
        val type = cellEl.getAttribute("t")
        if (type == "inlineStr") {
            val tNodes = cellEl.getElementsByTagName("t")
            val sb = StringBuilder()
            for (k in 0 until tNodes.length) {
                sb.append(tNodes.item(k).textContent.orEmpty())
            }
            return sb.toString()
        }

        val vNodes = cellEl.getElementsByTagName("v")
        if (vNodes.length == 0) return ""
        val raw = vNodes.item(0).textContent.orEmpty()

        return when (type) {
            "s" -> raw.toIntOrNull()?.let { idx -> sharedStrings.getOrNull(idx) }.orEmpty()
            "b" -> if (raw == "1") "TRUE" else "FALSE"
            "str", "e" -> raw
            else -> {
                val styleIdx = cellEl.getAttribute("s").toIntOrNull()
                val num = raw.toDoubleOrNull()
                if (styleIdx != null && styleIdx in dateStyleIndices && num != null && num in 25_000.0..70_000.0) {
                    formatExcelSerialDate(num)
                } else {
                    raw
                }
            }
        }
    }

    internal fun formatExcelSerialDate(serial: Double): String {
        val wholeDays = floor(serial).toLong()
        val fracDay = serial - wholeDays
        val date = EXCEL_EPOCH_DATE.plusDays(wholeDays)
        return if (fracDay < 1e-6) {
            date.format(DATE_ONLY_FMT)
        } else {
            val totalSeconds = (fracDay * 86_400.0).roundToLong().coerceIn(0L, 86_399L)
            val dt: LocalDateTime = date.atStartOfDay().plusSeconds(totalSeconds)
            dt.format(DATE_TIME_FMT)
        }
    }

    /**
     * RFC 4180 兼容 CSV 解析器：正确处理双引号包裹的逗号、转义双引号 "" 和单元格内换行。
     */
    internal fun parseCsvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = text.length

        while (i < len) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && text[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(cell.toString().trim())
                        cell.setLength(0)
                    }
                    '\r', '\n' -> {
                        if (ch == '\r' && i + 1 < len && text[i + 1] == '\n') i++
                        currentRow.add(cell.toString().trim())
                        cell.setLength(0)
                        if (currentRow.any { it.isNotEmpty() }) {
                            rows.add(currentRow.toList())
                        }
                        currentRow.clear()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString().trim())
            if (currentRow.any { it.isNotEmpty() }) {
                rows.add(currentRow.toList())
            }
        }
        return rows
    }

    private fun looksLikeDelimitedTable(text: String): Boolean {
        val lines = text.lineSequence().filter { it.isNotBlank() }.take(30).toList()
        return lines.count { line -> line.count { it == ',' } >= 3 } >= 2
    }

    private fun rowsToChunks(
        rawRows: List<List<String>>,
        sourceName: String,
        startChunkIndex: Int,
        maxRowsPerChunk: Int,
        maxCharsPerChunk: Int
    ): List<BatchChunk.TextChunk> {
        val cleaned = rawRows
            .map { row -> row.map { it.replace("\r", " ").replace("\n", " ").trim() } }
            .filter { row -> row.any { it.isNotBlank() } && !isSeparatorRow(row) }
        if (cleaned.isEmpty()) return emptyList()

        val headerIdx = detectHeaderRowIndex(cleaned)
        val headerHint: String
        val dataRows: List<List<String>>
        if (headerIdx >= 0) {
            headerHint = formatRowLine(cleaned[headerIdx])
            dataRows = cleaned.drop(headerIdx + 1)
                .filterNot { isFooterSummaryRow(it) }
        } else {
            headerHint = ""
            dataRows = cleaned
        }

        if (dataRows.isEmpty()) return emptyList()

        val rowLimit = maxRowsPerChunk.coerceAtLeast(1)
        val charLimit = maxCharsPerChunk.coerceAtLeast(500)
        val rawSlices = ArrayList<Pair<String, Int>>()
        val buf = StringBuilder()
        var count = 0

        fun flush() {
            if (count > 0) {
                rawSlices.add(buf.toString().trimEnd() to count)
                buf.setLength(0)
                count = 0
            }
        }

        for (row in dataRows) {
            val line = formatRowLine(row)
            if (line.isBlank()) continue
            if (count >= rowLimit || (count > 0 && buf.length + line.length + 1 > charLimit)) {
                flush()
            }
            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)
            count++
        }
        flush()

        val totalParts = rawSlices.size
        return rawSlices.mapIndexed { idx, (rowsText, rowCount) ->
            BatchChunk.TextChunk(
                index = startChunkIndex + idx,
                sourceName = sourceName,
                headerHint = headerHint,
                rowsText = rowsText,
                rowCount = rowCount,
                partIndex = idx + 1,
                partTotal = totalParts
            )
        }
    }

    private fun detectHeaderRowIndex(rows: List<List<String>>): Int {
        val searchLimit = minOf(rows.size, 40)
        for (i in 0 until searchLimit) {
            val row = rows[i]
            if (row.size < 3) continue
            val hits = row.count { cell ->
                val lower = cell.trim().lowercase(Locale.ROOT)
                lower.isNotEmpty() && HEADER_KEYWORDS.any { kw -> lower == kw || lower.contains(kw) }
            }
            if (hits >= 3) return i
        }
        return -1
    }

    private fun isSeparatorRow(row: List<String>): Boolean {
        val joined = row.joinToString("").trim()
        if (joined.isEmpty()) return true
        return joined.all { it == '-' || it == '=' || it == '*' || it == '—' || it == ',' }
    }

    private fun isFooterSummaryRow(row: List<String>): Boolean {
        val first = row.firstOrNull()?.trim().orEmpty()
        if (row.count { it.isNotBlank() } <= 1 && (first.startsWith("特别提示") || first.startsWith("共") || first.startsWith("合计"))) {
            return true
        }
        return false
    }

    private fun formatRowLine(row: List<String>): String =
        row.joinToString(" | ") { cell ->
            cell.replace("|", "/").trim()
        }.trim()
}
