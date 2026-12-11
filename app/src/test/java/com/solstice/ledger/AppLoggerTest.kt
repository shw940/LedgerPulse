package com.solstice.ledger

import com.solstice.ledger.core.log.AndroidLogSupport
import com.solstice.ledger.core.log.AppLogger
import com.solstice.ledger.core.log.DiagnosticEnvironment
import com.solstice.ledger.core.log.LogEntry
import com.solstice.ledger.core.log.LogFilter
import com.solstice.ledger.core.log.LogFormat
import com.solstice.ledger.core.log.LogLevel
import com.solstice.ledger.core.log.LogLevelFilter
import com.solstice.ledger.core.log.LogParser
import com.solstice.ledger.core.log.LogSanitizer
import com.solstice.ledger.core.log.RollingLogStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

class AppLoggerTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @After
    fun resetLogger() = AppLogger.resetForTest()

    @Test
    fun formatAndParsePreserveLevelsMultilineMessagesAndStackFrames() {
        val headerLikeText = "1970-01-01 00:00:00.000 I/App 普通续行"
        val failure = IllegalStateException("凭据 api_key=privateValue").apply {
            stackTrace = arrayOf(StackTraceElement("Example", "read", "Example.kt", 7))
        }
        val records = LogLevel.entries.map { level ->
            LogFormat.formatRecord(
                0L, level, "Test", "首行\r\n\r\n$headerLikeText",
                throwable = failure.takeIf { level == LogLevel.ERROR }, zone = ZoneOffset.UTC
            )
        }
        val prefix = "1970-01-01 00:00:00.000"
        assertEquals("$prefix D/Test 首行\n    \n    $headerLikeText", records.first())
        val entries = LogParser.parse(records.joinToString("\n"))
        assertEquals(LogLevel.entries, entries.map { it.level })
        assertEquals(listOf(1L, 2L, 3L, 4L), entries.map { it.id })
        assertEquals(LogEntry(1, prefix, LogLevel.DEBUG, "Test", "首行", "\n$headerLikeText"), entries.first())
        val details = "\n$headerLikeText\njava.lang.IllegalStateException: 凭据 api_key=***\n\tat Example.read(Example.kt:7)"
        assertEquals(details, entries.last().details)
        assertEquals("$prefix E/Test 首行\n$details", entries.last().toDisplayLine())
    }

    @Test
    fun rotationHonorsUtf8SizeAndReadsOldestSegmentFirst() {
        val dir = temporaryFolder.newFolder()
        fun record(index: Int) = LogFormat.formatRecord(0L, LogLevel.INFO, "App", "消息$index", zone = ZoneOffset.UTC)
        val recordBytes = (record(1) + "\n").toByteArray().size.toLong()
        val store = RollingLogStore(dir, recordBytes * 2)
        val archive = File(dir, RollingLogStore.ARCHIVE_FILE_NAME)
        val active = File(dir, RollingLogStore.ACTIVE_FILE_NAME)
        store.appendAsync(record(1))
        store.appendAsync(record(2))
        assertEquals(recordBytes * 2, store.totalSizeBytes())
        assertFalse(archive.exists())
        for (index in 3..5) store.appendAsync(record(index))
        val expected = (3..5).joinToString(separator = "\n", postfix = "\n") { record(it) }
        assertEquals(expected, store.readRawText())
        assertEquals(listOf("消息3", "消息4", "消息5"), store.readEntries().map { it.message })
        assertEquals(recordBytes * 2, archive.length())
        assertEquals(recordBytes, active.length())
        val beforeClear = store.revision.value
        store.appendAsync(record(6))
        store.clear()
        assertTrue(store.revision.value > beforeClear)
        assertFalse(archive.exists())
        assertFalse(active.exists())
        assertEquals("", store.readRawText())
        assertEquals(0L, store.totalSizeBytes())
    }

    @Test
    fun crashIsOnDiskImmediatelyAndRotatesLikeAnAsyncWrite() {
        val dir = temporaryFolder.newFolder()
        val store = RollingLogStore(dir, 4096L)
        val previous = "上一次运行" + "a".repeat(3800)
        store.writeSync(previous)
        AppLogger.install(store)
        AppLogger.logCrashSync("worker", IllegalArgumentException("Bearer privateToken"))
        // 直接读活跃文件，不调用会等待异步队列的 store 读方法。
        val entry = LogParser.parse(File(dir, RollingLogStore.ACTIVE_FILE_NAME).readText()).single()
        assertEquals(LogLevel.ERROR, entry.level)
        assertEquals("Crash", entry.tag)
        assertTrue(entry.message.contains("worker"))
        assertTrue(entry.details.contains("IllegalArgumentException: Bearer ***"))
        assertTrue(entry.details.contains("AppLoggerTest."))
        assertFalse(entry.details.contains("privateToken"))
        assertEquals("$previous\n", File(dir, RollingLogStore.ARCHIVE_FILE_NAME).readText())
    }

    @Test
    fun mirrorAndFileReceiveOnlySanitizedMessagesAndExceptionDetails() {
        val store = RollingLogStore(temporaryFolder.newFolder())
        val mirror = mutableListOf<String>()
        AppLogger.install(store) { level, tag, message, throwable ->
            mirror += "${level.code}/$tag $message ${throwable?.stackTraceToString().orEmpty()}"
        }
        AppLogger.w("AI", "Bearer privateToken", IllegalStateException("Authorization: Bearer anotherToken"))
        for (text in listOf(mirror.single(), store.readRawText())) {
            assertTrue(text.contains("W/AI Bearer ***"))
            assertTrue(text.contains("IllegalStateException: Authorization=***"))
            assertFalse(text.contains("privateToken"))
            assertFalse(text.contains("anotherToken"))
        }
        AppLogger.resetForTest()
        AppLogger.e("Test", "未挂载")
        assertEquals(1, store.readEntries().size)
        assertEquals(1, mirror.size)
    }

    @Test
    fun sanitizerMasksCredentialsAndPreservesOrdinaryText() {
        val source = "中文堆栈\nBearer plainToken sk-12345678_ab api-key=\"password\"; APIKEY:abcdefgh&x=1 https://h/p?access_token=tok1&token=tok2"
        assertEquals(
            "中文堆栈\nBearer *** sk-*** api-key=***; APIKEY=***&x=1 https://h/p?access_token=***&token=***",
            LogSanitizer.sanitize(source)
        )
        assertEquals("{authorization=***}", LogSanitizer.sanitize("""{"authorization":"Bearer tokenValue"}"""))
        assertEquals("ApiKey=***", LogSanitizer.sanitize("ApiKey:\n  privateValue"))
        assertEquals("api.deepseek.com", LogSanitizer.safeHost("https://user:password@api.deepseek.com:8443/v1?token=secret#part"))
        assertEquals("未配置", LogSanitizer.safeHost(" "))
        assertEquals("(无效地址)", LogSanitizer.safeHost("https://bad host/?token=secret"))
        assertEquals("(无效地址)", LogSanitizer.safeHost("sk-misplacedCredential"))
    }

    @Test
    fun diagnosticHeaderContainsSettingsAndHostWithoutCredentials() {
        val env = DiagnosticEnvironment(
            exportedAtText = "2026-01-01 00:00:00", appVersionName = "1.2.3", appVersionCode = 10,
            androidRelease = "14", sdkInt = 34, deviceModel = "Pixel",
            listenerEnabled = true, listenerConnected = false, monitoredAppCount = 3,
            notificationListenerGranted = true, postNotificationsGranted = false, batteryOptimizationIgnored = false,
            smsPermissionGranted = true, smsDirectListenEnabled = true, keepAliveEnabled = false,
            includePreReleaseUpdates = false, aiConfigured = true, aiProtocolName = "OPENAI_COMPATIBLE",
            aiModelId = "model sk-123456789 api_key=privateValue",
            aiEndpointHost = LogSanitizer.safeHost("https://api.deepseek.com/private?token=querySecret")
        )
        val header = AndroidLogSupport.buildDiagnosticHeader(env)
        assertTrue(header.contains("1.2.3 (10)"))
        assertTrue(header.contains("服务已连接：否"))
        assertTrue(header.contains("OPENAI_COMPATIBLE"))
        assertTrue(header.contains("model sk-*** api_key=***"))
        assertTrue(header.contains("api.deepseek.com"))
        for (secret in listOf("123456789", "privateValue", "/private", "querySecret")) assertFalse(header.contains(secret))
    }

    @Test
    fun filterCombinesMinimumLevelAndCaseInsensitiveTagMessageOrDetails() {
        val entries = listOf(
            LogEntry(1, "", LogLevel.DEBUG, "NotifyListener", "候选"),
            LogEntry(2, "", LogLevel.INFO, "AI", "Request 成功"),
            LogEntry(3, "", LogLevel.WARN, "Pipeline", "待确认", "Request 冲突"),
            LogEntry(4, "", LogLevel.ERROR, "Crash", "异常")
        )
        fun ids(filter: LogLevelFilter, query: String = "") = LogFilter.filter(entries, filter, query).map { it.id }
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(LogLevelFilter.ALL))
        assertEquals(listOf(1L), ids(LogLevelFilter.ALL, "listener"))
        assertEquals(listOf(2L, 3L), ids(LogLevelFilter.INFO_AND_ABOVE, " request "))
        assertEquals(listOf(3L, 4L), ids(LogLevelFilter.WARN_AND_ERROR))
        assertEquals(listOf(3L), ids(LogLevelFilter.WARN_AND_ERROR, "REQUEST"))
        assertTrue(ids(LogLevelFilter.INFO_AND_ABOVE, "候选").isEmpty())
    }

    @Test
    fun byteSizesUseBinaryThresholds() {
        assertEquals("0 B", LogFormat.formatByteSize(-1))
        assertEquals("1023 B", LogFormat.formatByteSize(1023))
        assertEquals("1.5 KB", LogFormat.formatByteSize(1536))
        assertEquals("1.0 MB", LogFormat.formatByteSize(1024L * 1024))
    }

    @Test
    fun oversizedRecordTruncatesSafelyAndNormalizedTagAndBrokenArchiveLineParseCleanly() {
        val dir = temporaryFolder.newFolder()
        val store = RollingLogStore(dir, maxSegmentBytes = 128L)
        val longChinese = "中文日志".repeat(80)
        val record = LogFormat.formatRecord(0L, LogLevel.INFO, "  My Tag  ", longChinese, zone = ZoneOffset.UTC)
        store.writeSync(record)
        val active = File(dir, RollingLogStore.ACTIVE_FILE_NAME)
        assertTrue(active.length() <= 128L)
        val parsed = store.readEntries().single()
        assertEquals("My_Tag", parsed.tag)
        assertTrue(parsed.message.endsWith("...(已截断)"))

        // 模拟 archive 末尾因异常关机缺少换行，验证跨段读取不会粘连 active 首条日志
        val archive = File(dir, RollingLogStore.ARCHIVE_FILE_NAME)
        archive.writeText("1970-01-01 00:00:00.000 I/Old 旧段尾行无换行", Charsets.UTF_8)
        val snapshot = store.readSnapshot()
        assertEquals(2, snapshot.entries.size)
        assertEquals("Old", snapshot.entries[0].tag)
        assertEquals("My_Tag", snapshot.entries[1].tag)
        assertEquals(archive.length() + active.length(), snapshot.totalSizeBytes)
        // 空 tag 兜底为 App，空消息也能正常解析
        val emptyMsg = LogFormat.formatRecord(0L, LogLevel.DEBUG, "   ", "", zone = ZoneOffset.UTC)
        val emptyEntry = LogParser.parse(emptyMsg).single()
        assertEquals("App", emptyEntry.tag)
        assertEquals("", emptyEntry.message)
    }

    @Test
    fun concurrentWritesReadsAndClearStayConsistent() {
        val dir = temporaryFolder.newFolder()
        val store = RollingLogStore(dir, maxSegmentBytes = 1024L)
        val threads = (1..4).map { worker ->
            Thread {
                for (i in 1..25) {
                    val line = LogFormat.formatRecord(0L, LogLevel.INFO, "W$worker", "msg-$i", zone = ZoneOffset.UTC)
                    if (i % 7 == 0) store.writeSync(line) else store.appendAsync(line)
                    if (i % 10 == 0) store.readSnapshot()
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }
        val beforeClear = store.readSnapshot()
        assertTrue(beforeClear.entries.isNotEmpty())
        assertTrue(beforeClear.totalSizeBytes <= 2048L)
        store.clear()
        val afterClear = store.readSnapshot()
        assertTrue(afterClear.entries.isEmpty())
        assertEquals(0L, afterClear.totalSizeBytes)
    }
}
