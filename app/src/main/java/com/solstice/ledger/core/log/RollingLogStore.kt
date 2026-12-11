package com.solstice.ledger.core.log

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.logging.Logger

data class LogSnapshot(
    val entries: List<LogEntry>,
    val totalSizeBytes: Long
)

class RollingLogStore(
    private val logDir: File,
    private val maxSegmentBytes: Long = DEFAULT_MAX_SEGMENT_BYTES
) {
    init {
        require(maxSegmentBytes > 0L) { "maxSegmentBytes 必须大于 0" }
    }
    private val lock = Any()
    private val activeFile = File(logDir, ACTIVE_FILE_NAME)
    private val archiveFile = File(logDir, ARCHIVE_FILE_NAME)
    @Volatile private var writerThread: Thread? = null
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "LedgerPulse-LogWriter").apply {
            isDaemon = true
            writerThread = this
        }
    }
    private val updates = MutableStateFlow(0L)
    val revision: StateFlow<Long> = updates.asStateFlow()

    fun appendAsync(formattedRecord: String) {
        writer.execute {
            try {
                writeSync(formattedRecord)
            } catch (e: IOException) {
                // 磁盘已满等故障只经系统日志报告，避免日志线程触发应用崩溃或递归写盘。
                Logger.getLogger("LedgerPulse/LogStore").warning("无法写入运行日志：${e.javaClass.simpleName}")
            }
        }
    }

    fun writeSync(formattedRecord: String) {
        val bytes = fitWithinSegment(formattedRecord)
        synchronized(lock) {
            Files.createDirectories(logDir.toPath())
            val size = activeFile.length()
            if (size > 0 && size + bytes.size > maxSegmentBytes) {
                try {
                    Files.move(activeFile.toPath(), archiveFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } catch (_: IOException) {
                    activeFile.copyTo(archiveFile, overwrite = true)
                    FileOutputStream(activeFile).close()
                }
            }
            FileOutputStream(activeFile, true).use {
                it.write(bytes)
                it.flush()
            }
        }
        updates.update { it + 1L }
    }

    private fun fitWithinSegment(record: String): ByteArray {
        val normalized = if (record.endsWith('\n')) record else "$record\n"
        val raw = normalized.toByteArray(Charsets.UTF_8)
        if (raw.size <= maxSegmentBytes) return raw
        val suffix = "...(已截断)\n".toByteArray(Charsets.UTF_8)
        val budget = (maxSegmentBytes - suffix.size).coerceAtLeast(0L).toInt()
        if (budget == 0) return raw.copyOf(maxSegmentBytes.toInt())
        var end = budget
        while (end > 0 && (raw[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return raw.copyOf(end) + suffix
    }

    fun flush() {
        runOnWriter {}
    }

    private fun runOnWriter(task: () -> Unit) {
        // revision 的收集器可能直接在写线程读取快照，此时不能排队等待自己。
        if (Thread.currentThread() === writerThread) task() else writer.submit(task).get()
    }

    fun readRawText(): String {
        flush()
        return synchronized(lock) { readRawLocked() }
    }

    fun readEntries(): List<LogEntry> = LogParser.parse(readRawText())

    fun readSnapshot(): LogSnapshot {
        flush()
        return synchronized(lock) {
            val raw = readRawLocked()
            val bytes = archiveFile.length() + activeFile.length()
            LogSnapshot(entries = LogParser.parse(raw), totalSizeBytes = bytes)
        }
    }

    private fun readRawLocked(): String = buildString {
        if (archiveFile.exists()) {
            append(archiveFile.readText(Charsets.UTF_8))
            if (isNotEmpty() && last() != '\n') append('\n')
        }
        if (activeFile.exists()) {
            append(activeFile.readText(Charsets.UTF_8))
        }
    }

    fun totalSizeBytes(): Long {
        flush()
        return synchronized(lock) { archiveFile.length() + activeFile.length() }
    }

    fun clear() {
        runOnWriter {
            synchronized(lock) {
                Files.deleteIfExists(archiveFile.toPath())
                Files.deleteIfExists(activeFile.toPath())
            }
            updates.update { it + 1L }
        }
    }

    companion object {
        const val DEFAULT_MAX_SEGMENT_BYTES: Long = 1024L * 1024L
        const val ACTIVE_FILE_NAME: String = "app.log"
        const val ARCHIVE_FILE_NAME: String = "app.log.1"
    }
}
