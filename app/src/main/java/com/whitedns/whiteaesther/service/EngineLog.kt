package com.whitedns.whiteaesther.service

import android.util.Log
import com.whitedns.whiteaesther.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel {
    INFO,
    WARN,
    ERROR,
    DEBUG,
    TRACE,
}

data class LogEntry(
    val timeMillis: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
) {
    fun formattedTime(): String = checkNotNull(TIME_FORMAT.get()).format(Date(timeMillis))

    private companion object {
        val TIME_FORMAT = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    }
}

/**
 * A bounded in-memory record of what the engine did, for the Diagnostics screen
 * and the report the user can send to the developer. Nothing is written to disk
 * and nothing leaves the process on its own.
 */
object EngineLog {
    private const val CAPACITY = 6000
    private var discarded = 0L

    private val mutableEntries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries = mutableEntries.asStateFlow()

    /**
     * Safe to call from any thread. The engine reports through a native
     * callback while the service writes from its own scope.
     */
    fun record(level: LogLevel, tag: String, message: String) {
        if (message.isBlank()) return
        val safe = DiagnosticPrivacy.safeMessage(message).take(1800)
        append(listOf(LogEntry(System.currentTimeMillis(), level, tag, safe)))
        // Debug builds also write to logcat, where adb is how a session is
        // watched on a test device. A release build keeps its log in memory
        // only, as above. runCatching because under JVM unit tests Log is a
        // stub that throws.
        if (BuildConfig.DEBUG && level != LogLevel.DEBUG && level != LogLevel.TRACE) {
            runCatching {
                val priority = when (level) {
                    LogLevel.ERROR -> Log.ERROR
                    LogLevel.WARN -> Log.WARN
                    LogLevel.DEBUG, LogLevel.TRACE -> Log.DEBUG
                    LogLevel.INFO -> Log.INFO
                }
                Log.println(priority, "WA/$tag", safe)
            }
        }
    }

    fun recordNative(lines: List<String>) {
        if (lines.isEmpty()) return
        append(lines.map { line ->
            val fields = line.split('\t', limit = 3)
            val time = fields.getOrNull(0)?.toLongOrNull()
            val level = when (fields.getOrNull(1)) {
                "ERROR" -> LogLevel.ERROR
                "WARN" -> LogLevel.WARN
                "DEBUG" -> LogLevel.DEBUG
                "TRACE" -> LogLevel.TRACE
                else -> LogLevel.INFO
            }
            val message = DiagnosticPrivacy.safeMessage(fields.getOrNull(2) ?: line).take(1800)
            LogEntry(time ?: System.currentTimeMillis(), level, "engine", message)
        })
    }

    @Synchronized
    private fun append(batch: List<LogEntry>) {
        val all = mutableEntries.value + batch
        discarded += (all.size - CAPACITY).coerceAtLeast(0)
        mutableEntries.value = all.takeLast(CAPACITY)
    }

    @Synchronized
    fun discardedCount(): Long = discarded

    @Synchronized
    fun clear() {
        mutableEntries.value = emptyList()
        discarded = 0
    }
}
