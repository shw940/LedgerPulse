package com.solstice.ledger.core.log

import java.time.ZoneId

object AppLogger {
    private data class Output(
        val store: RollingLogStore,
        val mirror: ((LogLevel, String, String, Throwable?) -> Unit)?
    )

    @Volatile private var output: Output? = null

    fun install(
        store: RollingLogStore,
        mirror: ((LogLevel, String, String, Throwable?) -> Unit)? = null
    ) {
        output = Output(store, mirror)
    }

    fun resetForTest() {
        output = null
    }

    fun d(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.DEBUG, tag, message, throwable)
    fun i(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.INFO, tag, message, throwable)
    fun w(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.WARN, tag, message, throwable)
    fun e(tag: String, message: String, throwable: Throwable? = null) = log(LogLevel.ERROR, tag, message, throwable)

    internal fun logCrashSync(threadName: String, throwable: Throwable) {
        log(LogLevel.ERROR, "Crash", "线程 $threadName 发生未捕获异常", throwable, synchronous = true)
    }

    private fun log(level: LogLevel, tag: String, message: String, throwable: Throwable?, synchronous: Boolean = false) {
        val target = output ?: return
        val body = LogFormat.sanitizedBody(message, throwable)
        val record = LogFormat.formatSanitized(System.currentTimeMillis(), level, tag, body, ZoneId.systemDefault())
        // 先输出 Logcat 镜像，再落盘，避免满盘等 IO 异常阻断系统日志输出。
        target.mirror?.invoke(level, tag, body, null)
        if (synchronous) target.store.writeSync(record) else target.store.appendAsync(record)
    }
}
