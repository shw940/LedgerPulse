package com.solstice.ledger

import com.solstice.ledger.core.ai.ImagePayload
import com.solstice.ledger.core.ai.RecognitionException
import com.solstice.ledger.core.model.DecodedItemSummary
import com.solstice.ledger.core.model.EvidenceSourceType
import com.solstice.ledger.core.model.Expense
import com.solstice.ledger.core.model.ExpenseItem
import com.solstice.ledger.core.model.ExpenseItemCodec
import com.solstice.ledger.core.model.MoneyFormatters
import com.solstice.ledger.core.model.TransactionType
import com.solstice.ledger.feature.importing.BatchAiExtractor
import com.solstice.ledger.feature.importing.BatchCandidateStatus
import com.solstice.ledger.feature.importing.BatchChunk
import com.solstice.ledger.feature.importing.BatchDuplicateDetector
import com.solstice.ledger.feature.importing.BatchExtractionResult
import com.solstice.ledger.feature.importing.BatchImportEngine
import com.solstice.ledger.feature.importing.BatchImportItem
import com.solstice.ledger.feature.importing.BatchTransactionExtractor
import com.solstice.ledger.feature.importing.RawBatchRecord
import com.solstice.ledger.feature.importing.TabularBillParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BatchImportTest {

    @Test
    fun `csv parser handles utf8 bom, gbk alipay encoding, quoted commas, and chunking`() {
        // 1. 微信 UTF-8 BOM + 顶部说明 + 引号内逗号 + 30 行数据 -> 拆成 2 批（25 + 5）
        val wechatCsv = buildString {
            append("\uFEFF微信支付账单明细\n")
            append("----------------------微信支付账单明细列表--------------------\n")
            append("交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号\n")
            for (i in 1..30) {
                append("2026-12-01 12:%02d:00,商户消费,\"瑞幸咖啡,北京店\",生椰拿铁,支出,¥18.90,招商银行(1234),支付成功,WX20261201%04d\n".format(i % 60, i))
            }
        }
        val wechatChunks = TabularBillParser.parseCsvOrTextToChunks(
            bytes = wechatCsv.toByteArray(Charsets.UTF_8),
            sourceName = "微信账单.csv"
        )
        assertEquals(2, wechatChunks.size)
        assertEquals(25, wechatChunks[0].rowCount)
        assertEquals(5, wechatChunks[1].rowCount)
        assertTrue(wechatChunks[0].headerHint.contains("交易时间"))
        assertEquals(wechatChunks[0].headerHint, wechatChunks[1].headerHint)
        assertTrue(wechatChunks[0].rowsText.contains("瑞幸咖啡,北京店"))

        // 2. 支付宝 GB18030 (GBK) 编码中文无乱码
        val alipayText = """
            支付宝交易记录明细查询
            ---------------------------------
            交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态
            2026-12-05 09:15:00,交通出行,滴滴出行,快车行程,支出,24.50,花呗,交易成功
            2026-12-05 18:20:00,退款,淘宝店铺,订单退款,收入,39.90,支付宝余额,退款成功
        """.trimIndent()
        val gbkBytes = alipayText.toByteArray(Charset.forName("GB18030"))
        val alipayChunks = TabularBillParser.parseCsvOrTextToChunks(
            bytes = gbkBytes,
            sourceName = "alipay_record.csv"
        )
        assertEquals(1, alipayChunks.size)
        assertEquals(2, alipayChunks[0].rowCount)
        assertTrue(alipayChunks[0].rowsText.contains("滴滴出行"))
        assertTrue(alipayChunks[0].rowsText.contains("退款成功"))
    }

    @Test
    fun `zero-dependency xlsx parser decodes shared strings, inline strings, dates, and skipped cols`() {
        val xlsxBytes = buildSampleXlsxBytes()
        val chunks = TabularBillParser.parseXlsxToChunks(
            bytes = xlsxBytes,
            sourceName = "微信支付账单.xlsx"
        )
        assertEquals(1, chunks.size)
        assertEquals(2, chunks[0].rowCount)
        assertTrue(chunks[0].headerHint.contains("交易时间"))
        assertTrue(chunks[0].headerHint.contains("金额"))
        assertTrue(chunks[0].rowsText.contains("2026-12-10 12:30:00"))
        assertTrue(chunks[0].rowsText.contains("麦当劳"))
        assertTrue(chunks[0].rowsText.contains("35.5"))
        assertTrue(chunks[0].rowsText.contains("招商银行储蓄卡"))
    }

    @Test
    fun `batch json parser handles valid expense, refund as income, skipped transfer, and date-only`() {
        val rawJson = """
            ```json
            {
              "v": 1, "records": [
                {
                  "row_ref": 1, "action": "IMPORT", "transaction": {
                  "tx_type": "EXPENSE",
                  "amount": "18.90",
                  "currency": "CNY",
                  "merchant": "瑞幸咖啡",
                  "category_primary": "餐饮",
                  "category_secondary": "饮品",
                  "payment_method": "招商银行 *1234",
                  "occurred_at": "2026-12-10 08:45"}
                },
                {
                  "row_ref": 2, "action": "IMPORT", "transaction": {
                  "tx_type": "INCOME",
                  "amount": "39.90",
                  "currency": "CNY",
                  "merchant": "淘宝旗舰店",
                  "category_primary": "退款",
                  "category_secondary": "购物退款",
                  "occurred_at": "2026-12-09"}
                },
                {
                  "row_ref": 3, "action": "SKIP",
                  "skip_reason": "零钱提现", "transaction": {
                  "tx_type": "EXPENSE",
                  "amount": 500,
                  "currency": "CNY",
                  "merchant": "零钱提现",
                  "occurred_at": "2026-12-08 20:00"}
                }
              ]
            }
            ```
        """.trimIndent()

        val result = BatchAiExtractor.parseBatchExtractionJson(
            content = rawJson,
            defaultTime = 1_700_000_000_000L,
            tag = "deepseek-v4"
        )
        assertEquals(3, result.records.size)

        val coffee = result.records[0]
        assertEquals(BatchCandidateStatus.VALID, coffee.status)
        assertEquals(TransactionType.EXPENSE, coffee.transactionType)
        assertEquals(1890L, coffee.amountMinor)
        assertEquals("餐饮", coffee.categoryPrimary)
        assertEquals("饮品", coffee.categorySecondary)

        val refund = result.records[1]
        assertEquals(BatchCandidateStatus.VALID, refund.status)
        assertEquals(TransactionType.INCOME, refund.transactionType)
        assertEquals("退款", refund.categoryPrimary)
        assertEquals("购物退款", refund.categorySecondary)

        val skipped = result.records[2]
        assertEquals(BatchCandidateStatus.SKIPPED, skipped.status)
        assertEquals("零钱提现", skipped.skipReason)
    }

    @Test
    fun `batch preserves JPY amount and summary and filters repeated row references`() {
        val refTime = LocalDateTime.of(2027, 1, 1, 8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val row = """{"row_ref":1,"action":"IMPORT","transaction":{"amount":"1500","currency":"JPY","occurred_at":"12-31 10:05",
            "item_summary":"三杯果汁"}}"""
        val json = """{"v":1,"records":[$row,$row]}"""
        val tx = BatchAiExtractor.parseBatchExtractionJson(json, refTime, "test", expectedRows = 2).records.single()
        assertEquals(150000L, tx.amountMinor)
        assertEquals("JP¥1500", MoneyFormatters.formatAmount(tx.amountMinor, tx.currency))
        assertEquals("三杯果汁", tx.itemSummary)
        assertEquals(LocalDateTime.of(2026, 12, 31, 10, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), tx.occurredAt)
        assertTrue(runCatching { BatchAiExtractor.parseBatchExtractionJson(json, refTime, "test", expectedRows = 5) }
            .exceptionOrNull() is RecognitionException)
    }

    @Test
    fun `undercovered chunk is retried and exact half coverage is accepted`() = runBlocking {
        val store = InMemoryLedgerStore()
        var refs = listOf(1, 1)
        val extractor = TextBatchExtractor {
            val rows = refs.joinToString(",") { ref ->
                """{"row_ref":$ref,"action":"IMPORT","transaction":{"amount":"$ref","merchant":"店$ref"}}"""
            }
            BatchAiExtractor.parseBatchExtractionJson("""{"v":1,"records":[$rows]}""", 1000, "test", expectedRows = 6)
        }
        val engine = BatchImportEngine(store, extractor)
        val chunk = BatchChunk.TextChunk(0, "bill.csv", "", "逐行流水", 6, 1, 1)
        val failed = engine.runChunks(listOf(chunk))
        assertEquals(chunk, failed.failedChunks.single().chunk)
        assertTrue(failed.items.isEmpty())
        refs = listOf(1, 2, 3)
        val retried = engine.retryFailedChunks(failed.failedChunks, failed.items)
        assertEquals(3, retried.items.size)
        assertTrue(retried.failedChunks.isEmpty())
    }

    @Test
    fun `duplicate detector merges adjacent slice overlaps and flags local db duplicates without false positives`() {
        val zone = ZoneId.systemDefault()
        val t1 = LocalDateTime.of(2026, 12, 10, 12, 30, 0).atZone(zone).toInstant().toEpochMilli()
        val t2 = LocalDateTime.of(2026, 12, 10, 18, 10, 0).atZone(zone).toInstant().toEpochMilli()

        // 1. 批内重叠切片去重：第 1 段较简略、第 2 段带摘要 -> 仅保留更丰富的第 2 段
        val slice1 = BatchImportItem(
            uid = "1",
            transactionType = TransactionType.EXPENSE,
            amountMinor = 1890,
            currency = "CNY",
            merchant = "瑞幸咖啡",
            categoryPrimary = "餐饮",
            categorySecondary = "",
            occurredAt = t1,
            sourceLabel = "长截图 · 第 1 段"
        )
        val slice2 = slice1.copy(
            uid = "2",
            itemSummary = "生椰拿铁",
            sourceLabel = "长截图 · 第 2 段"
        )
        // 同日同金额但不同商户、不同时间的真实消费 -> 不应被去重
        val eveningDrink = BatchImportItem(
            uid = "3",
            transactionType = TransactionType.EXPENSE,
            amountMinor = 1890,
            currency = "CNY",
            merchant = "霸王茶姬",
            categoryPrimary = "餐饮",
            categorySecondary = "饮品",
            occurredAt = t2,
            sourceLabel = "长截图 · 第 2 段"
        )

        val deduped = BatchDuplicateDetector.deduplicateWithinBatch(listOf(slice1, slice2, eveningDrink))
        assertEquals(2, deduped.size)
        assertEquals("2", deduped[0].uid)
        assertEquals("3", deduped[1].uid)

        // 2. 与本地已有账单判重：瑞幸咖啡已存在 -> 标记疑似重复并自动取消勾选；霸王茶姬不误判
        val existingDb = listOf(
            Expense(
                id = 10L,
                transactionType = TransactionType.EXPENSE,
                amountMinor = 1890,
                currency = "CNY",
                merchant = "财付通-瑞幸咖啡",
                categoryPrimary = "餐饮",
                categorySecondary = "饮品",
                occurredAt = t1 + 30_000L,
                createdAt = t1,
                updatedAt = t1,
                matchWindowExpiresAt = t1 + 120_000L
            )
        )
        val marked = BatchDuplicateDetector.markDuplicatesAgainstExisting(deduped, existingDb, zone)
        assertTrue(marked[0].isPossibleDuplicate)
        assertFalse(marked[0].selected)
        assertFalse(marked[1].isPossibleDuplicate)
        assertTrue(marked[1].selected)
    }

    @Test
    fun `batch engine supports partial failure retry and atomic batch commit`() = runBlocking {
        val store = InMemoryLedgerStore()
        var failChunk2Once = true
        val fakeExtractor = TextBatchExtractor { chunkText ->
            if (chunkText.contains("CHUNK_2") && failChunk2Once) {
                failChunk2Once = false
                throw RecognitionException("网络波动超时")
            }
            val records = when {
                chunkText.contains("CHUNK_1") -> listOf(
                    RawBatchRecord(
                        status = BatchCandidateStatus.VALID,
                        transactionType = TransactionType.EXPENSE,
                        amountMinor = 2500,
                        merchant = "沙县小吃",
                        categoryPrimary = "餐饮",
                        categorySecondary = "正餐",
                        itemSummary = "拌面",
                        note = "团购券抵扣2元",
                        occurredAt = 1_765_000_000_000L
                    ),
                    RawBatchRecord(
                        status = BatchCandidateStatus.SKIPPED,
                        skipReason = "信用卡还款",
                        transactionType = TransactionType.EXPENSE,
                        amountMinor = 100000,
                        merchant = "招商银行信用卡",
                        occurredAt = 1_765_000_100_000L
                    )
                )
                chunkText.contains("CHUNK_2") -> listOf(
                    RawBatchRecord(
                        status = BatchCandidateStatus.VALID,
                        transactionType = TransactionType.INCOME,
                        amountMinor = 4200,
                        merchant = "京东退款",
                        categoryPrimary = "退款",
                        categorySecondary = "购物退款",
                        occurredAt = 1_765_100_000_000L
                    )
                )
                else -> listOf(
                    RawBatchRecord(
                        status = BatchCandidateStatus.VALID,
                        transactionType = TransactionType.EXPENSE,
                        amountMinor = 600,
                        merchant = "地铁出行",
                        categoryPrimary = "交通",
                        categorySecondary = "地铁公交",
                        occurredAt = 1_765_050_000_000L
                    )
                )
            }
            BatchExtractionResult(records = records, recognizerTag = "fake-batch")
        }

        val engine = BatchImportEngine(store = store, extractor = fakeExtractor, clock = { 1_765_200_000_000L })
        val chunks = listOf(
            BatchChunk.TextChunk(0, "bill.csv", "", "CHUNK_1", 2, 1, 3),
            BatchChunk.TextChunk(1, "bill.csv", "", "CHUNK_2", 1, 2, 3),
            BatchChunk.TextChunk(2, "bill.csv", "", "CHUNK_3", 1, 3, 3)
        )

        // 首轮：第 2 批失败，第 1/3 批成功保留
        val firstRun = engine.runChunks(chunks)
        assertEquals(3, firstRun.items.size)
        assertEquals(1, firstRun.failedChunks.size)
        assertEquals(1, firstRun.failedChunks[0].chunk.index)

        // 单批重试：补齐第 2 批
        val retried = engine.retryFailedChunks(firstRun.failedChunks, firstRun.items)
        assertTrue(retried.failedChunks.isEmpty())
        assertEquals(4, retried.items.size)
        assertEquals(3, retried.items.count { it.selected })
        assertEquals(1, retried.items.count { it.status == BatchCandidateStatus.SKIPPED && !it.selected })

        // 原子批量入库：只写入 3 条勾选记录，跳过信用卡还款
        val commit = engine.commitSelected(retried.items)
        assertEquals(3, commit.importedCount)
        assertEquals(1_765_100_000_000L, commit.latestOccurredAt)

        val savedExpenses = store.getAllExpenses()
        assertEquals(3, savedExpenses.size)
        assertTrue(savedExpenses.all { it.reminderHandled })
        val lunch = savedExpenses.single { it.merchant == "沙县小吃" }
        assertEquals("拌面", lunch.itemSummary)
        assertEquals("团购券抵扣2元", lunch.note)
        assertEquals("拌面", store.getEvidencesForExpense(lunch.id).single().itemSummary)
        val evidences = savedExpenses.flatMap { store.getEvidencesForExpense(it.id) }
        assertEquals(3, evidences.size)
        assertTrue(evidences.all { it.sourceType == EvidenceSourceType.BATCH_IMPORT })
    }

    @Test
    fun `stopping after the first chunk retains all of its records and leaves later chunks unprocessed`() = runBlocking {
        val stopRequested = AtomicBoolean(false)
        val processed = mutableListOf<String>()
        val records = listOf(
            RawBatchRecord(
                status = BatchCandidateStatus.VALID,
                transactionType = TransactionType.EXPENSE,
                amountMinor = 2500L,
                merchant = "沙县小吃",
                occurredAt = 1_765_000_000_000L
            ),
            RawBatchRecord(
                status = BatchCandidateStatus.SKIPPED,
                skipReason = "信用卡还款",
                transactionType = TransactionType.EXPENSE,
                amountMinor = 100_000L,
                merchant = "招商银行信用卡",
                occurredAt = 1_765_000_100_000L
            )
        )
        val extractor = TextBatchExtractor { chunkText ->
            processed.add(chunkText)
            stopRequested.set(true)
            BatchExtractionResult(records = records, recognizerTag = "fake-batch")
        }
        val engine = BatchImportEngine(store = InMemoryLedgerStore(), extractor = extractor)
        val chunks = listOf(
            BatchChunk.TextChunk(0, "bill.csv", "", "CHUNK_1", 2, 1, 3),
            BatchChunk.TextChunk(1, "bill.csv", "", "CHUNK_2", 1, 2, 3),
            BatchChunk.TextChunk(2, "bill.csv", "", "CHUNK_3", 1, 3, 3)
        )

        val partialItems = mutableListOf<List<BatchImportItem>>()
        val summary = engine.runChunks(
            chunks,
            isStopRequested = stopRequested::get,
            onPartialSummary = { partialItems.add(it.items) }
        )

        assertTrue(summary.cancelled)
        assertEquals(listOf("CHUNK_1"), processed)
        assertTrue(summary.failedChunks.isEmpty())
        assertEquals(records.map { it.merchant }, summary.items.map { it.merchant })
        assertEquals(records.map { it.amountMinor }, summary.items.map { it.amountMinor })
        assertEquals(records.map { it.status }, summary.items.map { it.status })
        assertEquals(listOf(summary.items), partialItems)
    }

    private class TextBatchExtractor(
        private val extractText: (String) -> BatchExtractionResult
    ) : BatchTransactionExtractor {
        override suspend fun extractBatchFromTextChunk(
            chunkText: String,
            headerHint: String,
            sourceLabel: String
        ): BatchExtractionResult = extractText(chunkText)

        override suspend fun extractBatchFromImages(
            images: List<ImagePayload>,
            sourceLabel: String
        ): BatchExtractionResult = error("测试仅使用文本分片")
    }

    @Test
    fun `summary column handles empty values, bracketed text and old single item wrappers`() {
        for (raw in listOf(null, "", "  ", "[]", " [ ] ")) {
            assertEquals(DecodedItemSummary(), ExpenseItemCodec.decodeColumn(raw))
        }
        for (raw in listOf(
            "打车", "[团购]", "[团购] 双人餐", "[未闭合", """[{"name":"茶"}] 下午茶""",
            """["饮料"]""", """[{"name":"咖啡"},{"price":12}]""",
            """[{"name":" "}]""", """[{"name":null}]""", """[{"name":123}]"""
        )) {
            assertEquals(DecodedItemSummary(summary = raw), ExpenseItemCodec.decodeColumn(" $raw "))
            assertEquals(raw, ExpenseItemCodec.encodeColumn(" $raw ", emptyList()))
        }
        assertEquals("", ExpenseItemCodec.encodeColumn("  ", emptyList()))
        assertEquals(DecodedItemSummary(summary = "打车"), ExpenseItemCodec.decodeColumn("""[{"name":" 打车 "}]"""))
        assertEquals(DecodedItemSummary(summary = "打车"), ExpenseItemCodec.decodeColumn(
            """[{"name":"打车","quantity":0,"unit_price_minor":null}]"""
        ))
        assertEquals(DecodedItemSummary(summary = "赠品"), ExpenseItemCodec.decodeColumn(
            """[{"name":"赠品","quantity":1,"unit_price_minor":0}]"""
        ))
    }

    @Test
    fun `summary column retains multiple items, quantities and signed prices from legacy receipts`() {
        val items = listOf(ExpenseItem("咖啡", 2, 1050L), ExpenseItem("打包袋"), ExpenseItem("店铺券", 1, -500L))
        val encoded = ExpenseItemCodec.toJson(items)
        assertEquals(DecodedItemSummary(legacyItems = items), ExpenseItemCodec.decodeColumn(encoded))
        assertEquals(encoded, ExpenseItemCodec.encodeColumn("备用摘要", items))
        assertTrue(items.last().isDiscount)
        for (item in listOf(ExpenseItem("咖啡", 2), ExpenseItem("单杯", 1, 1050L))) {
            val column = ExpenseItemCodec.encodeColumn("", listOf(item))
            assertEquals(DecodedItemSummary(legacyItems = listOf(item)), ExpenseItemCodec.decodeColumn(column))
        }
        // 老 JSON 中的 0 价格按无价处理，脏数量钳位至 1，名称裁剪空格
        assertEquals(
            DecodedItemSummary(legacyItems = listOf(ExpenseItem("拿铁", 1, 1800L), ExpenseItem("赠品", 1, null))),
            ExpenseItemCodec.decodeColumn("""[{"name":" 拿铁 ","quantity":0,"unit_price_minor":1800},{"name":"赠品","quantity":1,"unit_price_minor":0}]""")
        )
        assertEquals("兜底摘要", ExpenseItemCodec.encodeColumn(" 兜底摘要 ", listOf(ExpenseItem("   ", 1, 500L))))
    }

    @Test
    fun `signed parser preserves discounts and ignores an absent or zero amount`() {
        assertEquals(2100L, MoneyFormatters.parseSignedMajorToMinor("21"))
        assertEquals(-500L, MoneyFormatters.parseSignedMajorToMinor("-5"))
        assertEquals(-500L, MoneyFormatters.parseSignedMajorToMinor("−5.00"))
        assertEquals(null, MoneyFormatters.parseSignedMajorToMinor("0"))
        assertEquals(null, MoneyFormatters.parseSignedMajorToMinor("-"))
        assertEquals("−¥5.00", MoneyFormatters.formatAmount(-500L, "CNY"))
    }

    @Test
    fun `batch codec ignores obsolete malformed items and handles skipped zero rows, leap day and small chunk truncation`() {
        val zone = ZoneId.systemDefault()
        val ref2026 = LocalDateTime.of(2026, 3, 2, 10, 0).atZone(zone).toInstant().toEpochMilli()
        val feb29 = com.solstice.ledger.core.model.LedgerTimeFormatters.parseOccurredAtText("02-29 12:00", ref2026, zone)
        assertEquals(LocalDateTime.of(2024, 2, 29, 12, 0).atZone(zone).toInstant().toEpochMilli(), feb29)
        val cnTime = com.solstice.ledger.core.model.LedgerTimeFormatters.parseOccurredAt("12月09日21时53分", ref2026, zone)
        assertTrue(cnTime != null && cnTime.hasTimeOfDay)
        val dotDate = com.solstice.ledger.core.model.LedgerTimeFormatters.parseOccurredAt("2026.03.01", ref2026, zone)
        assertTrue(dotDate != null && !dotDate.hasTimeOfDay)

        val json = """
            {"v":1,"records":[
              {"row_ref":1,"action":"IMPORT","transaction":{"amount":"20.00","order_total":"","merchant":"茶饮店",
               "item_summary":"奶茶","items":"旧模型返回的非数组字段"}},
              {"row_ref":2,"action":"SKIP","skip_reason":"已取消","transaction":{"amount":"0.00","merchant":"测试取消单"}}
            ]}
        """.trimIndent()
        val parsed = BatchAiExtractor.parseBatchExtractionJson(json, ref2026, "test", expectedRows = 2)
        assertEquals(2, parsed.records.size)
        assertEquals("奶茶", parsed.records[0].itemSummary)
        assertEquals("", parsed.records[1].itemSummary)
        assertEquals(BatchCandidateStatus.SKIPPED, parsed.records[1].status)
        assertEquals(0L, parsed.records[1].amountMinor)

        // 图片模式 (expectedRows == null) 不应因模型重复 row_ref=1 而静默丢弃不同交易
        val imgDup = """
            {"v":1,"records":[
              {"row_ref":1,"action":"IMPORT","transaction":{"amount":"12.00","merchant":"早餐"}},
              {"row_ref":1,"action":"IMPORT","transaction":{"amount":"25.00","merchant":"午餐"}}
            ]}
        """.trimIndent()
        assertEquals(2, BatchAiExtractor.parseBatchExtractionJson(imgDup, ref2026, "test", expectedRows = null).records.size)

        // 1-4 行小文本分片返空时也必须报错触发重试
        assertTrue(runCatching {
            BatchAiExtractor.parseBatchExtractionJson("""{"v":1,"records":[]}""", ref2026, "test", expectedRows = 3)
        }.exceptionOrNull() is RecognitionException)
    }

    /** 在内存中构造符合 OOXML 标准的最小 .xlsx 压缩包供零依赖解析器单测验证 */
    private fun buildSampleXlsxBytes(): ByteArray {
        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="7" uniqueCount="7">
              <si><t>交易时间</t></si>
              <si><t>交易对方</t></si>
              <si><t>收/支</t></si>
              <si><t>金额(元)</t></si>
              <si><t>支付方式</t></si>
              <si><t>麦当劳</t></si>
              <si><t>支出</t></si>
            </sst>
        """.trimIndent()

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <cellXfs count="2">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="22" fontId="0" fillId="0" borderId="0"/>
              </cellXfs>
            </styleSheet>
        """.trimIndent()

        // Excel serial date for 2026-12-10 12:30:00:
        // Days from 1899-12-30 to 2026-12-10 = 46366, + 12.5/24 = 46366.520833333336
        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="inlineStr"><is><t>微信支付账单明细</t></is></c>
                </row>
                <row r="2">
                  <c r="A2" t="s"><v>0</v></c>
                  <c r="B2" t="s"><v>1</v></c>
                  <c r="C2" t="s"><v>2</v></c>
                  <c r="D2" t="s"><v>3</v></c>
                  <c r="E2" t="s"><v>4</v></c>
                </row>
                <row r="3">
                  <c r="A3" s="1"><v>46366.520833333336</v></c>
                  <c r="B3" t="s"><v>5</v></c>
                  <c r="C3" t="s"><v>6</v></c>
                  <c r="D3"><v>35.5</v></c>
                  <c r="E3" t="inlineStr"><is><t>招商银行储蓄卡</t></is></c>
                </row>
                <row r="4">
                  <c r="A4" t="inlineStr"><is><t>2026-12-10 19:00:00</t></is></c>
                  <c r="B4" t="inlineStr"><is><t>星巴克</t></is></c>
                  <c r="D4"><v>38.00</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            fun addEntry(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addEntry("xl/sharedStrings.xml", sharedStringsXml)
            addEntry("xl/styles.xml", stylesXml)
            addEntry("xl/worksheets/sheet1.xml", sheet1Xml)
        }
        return out.toByteArray()
    }
}
