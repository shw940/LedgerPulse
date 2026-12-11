package com.solstice.ledger.core.log

import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class LogLevel(val code: Char, val label: String, val priority: Int) {
    DEBUG('D', "调试", 0),
    INFO('I', "信息", 1),
    WARN('W', "警告", 2),
    ERROR('E', "错误", 3);

    companion object {
        fun fromCode(code: Char): LogLevel? = entries.firstOrNull { it.code == code }
    }
}

@Immutable
data class LogEntry(
    val id: Long,
    val timestampText: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val details: String = ""
) {
    fun toDisplayLine(): String = buildString {
        append(timestampText).append(' ')
        append(level.code).append('/').append(tag).append(' ')
        append(message)
        if (details.isNotBlank()) {
            append('\n').append(details)
        }
    }
}

enum class LogLevelFilter(val label: String) {
    ALL("全部"),
    INFO_AND_ABOVE("信息及以上"),
    WARN_AND_ERROR("警告与错误")
}

object LogFilter {
    fun filter(entries: List<LogEntry>, levelFilter: LogLevelFilter, query: String): List<LogEntry> {
        val minimum = when (levelFilter) {
            LogLevelFilter.ALL -> LogLevel.DEBUG
            LogLevelFilter.INFO_AND_ABOVE -> LogLevel.INFO
            LogLevelFilter.WARN_AND_ERROR -> LogLevel.WARN
        }
        val keyword = query.trim()
        return entries.filter {
            it.level.priority >= minimum.priority && (keyword.isEmpty() ||
                it.tag.contains(keyword, ignoreCase = true) || it.message.contains(keyword, ignoreCase = true) ||
                it.details.contains(keyword, ignoreCase = true))
        }
    }
}

object LogFormat {
    private val timestampFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)

    fun formatRecord(
        timestampMillis: Long,
        level: LogLevel,
        tag: String,
        message: String,
        throwable: Throwable? = null,
        zone: ZoneId = ZoneId.systemDefault()
    ): String = formatSanitized(timestampMillis, level, tag, sanitizedBody(message, throwable), zone)

    internal fun sanitizedBody(message: String, throwable: Throwable?): String {
        val body = if (throwable == null) message else message + "\n" + throwable.stackTraceToString().trimEnd('\r', '\n')
        return LogSanitizer.sanitize(body)
    }

    internal fun formatSanitized(timestampMillis: Long, level: LogLevel, tag: String, body: String, zone: ZoneId): String {
        val timestamp = timestampFormat.format(Instant.ofEpochMilli(timestampMillis).atZone(zone))
        val cleanTag = tag.trim().replace(Regex("\\s+"), "_").ifEmpty { "App" }
        return "$timestamp ${level.code}/$cleanTag " + body.lineSequence().joinToString("\n    ")
    }

    fun formatByteSize(bytes: Long): String = when {
        bytes <= 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
    }
}

object LogParser {
    private val header = Regex("""(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) ([DIWE])/(\S+) (.*)""")

    fun parse(text: String): List<LogEntry> = buildList {
        var current: LogEntry? = null
        val details = mutableListOf<String>()
        for (line in text.lineSequence()) {
            if (line.startsWith("    ")) {
                if (current != null) details.add(line.substring(4))
                continue
            }
            val match = header.matchEntire(line) ?: continue
            current?.let { add(it.copy(details = details.joinToString("\n"))) }
            details.clear()
            val (timestamp, code, tag, message) = match.destructured
            current = LogEntry(size + 1L, timestamp, checkNotNull(LogLevel.fromCode(code.single())), tag, message)
        }
        current?.let { add(it.copy(details = details.joinToString("\n"))) }
    }
}
