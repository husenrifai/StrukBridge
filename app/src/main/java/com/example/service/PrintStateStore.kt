package com.example.service

import android.content.Context
import com.example.data.PrintPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ServiceStatusKind {
    STOPPED,
    ACTIVE,
    PRINTING,
    ERROR,
}

enum class LogLevel {
    INFO,
    SUCCESS,
    ERROR,
}

data class PrintLogEntry(
    val id: Long,
    val timestamp: String,
    val message: String,
    val level: LogLevel,
)

data class BridgeStatus(
    val isServiceRunning: Boolean = false,
    val statusKind: ServiceStatusKind = ServiceStatusKind.STOPPED,
    val statusMessage: String = "Menunggu aktivasi",
    val lastPrintTime: String = "",
    val lastPrintSummary: String = "",
    val lastPollTime: String = "",
    val lastError: String = "",
    val printedCount: Int = 0,
    val pendingCount: Int = 0,
    val logs: List<PrintLogEntry> = emptyList(),
)

object PrintStateStore {
    private const val MAX_LOGS = 25
    private val _state = MutableStateFlow(BridgeStatus())
    val state: StateFlow<BridgeStatus> = _state.asStateFlow()

    @Volatile
    private var initialized = false
    private var nextLogId = 1L

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = PrintPreferences(context)
            _state.update {
                it.copy(
                    isServiceRunning = prefs.isServiceRunning,
                    statusKind = if (prefs.isServiceRunning) ServiceStatusKind.ACTIVE else ServiceStatusKind.STOPPED,
                    statusMessage = if (prefs.isServiceRunning) {
                        "Menghubungkan stream SSE real-time…"
                    } else {
                        "Service belum aktif"
                    },
                    lastPrintTime = prefs.lastPrintTime,
                    lastPrintSummary = prefs.lastPrintSummary,
                    lastPollTime = prefs.lastPollTime,
                    lastError = prefs.lastError,
                    printedCount = prefs.printedCount,
                )
            }
            initialized = true
        }
    }

    fun setServiceRunning(context: Context, running: Boolean, message: String? = null) {
        ensureInitialized(context)
        PrintPreferences(context).isServiceRunning = running
        _state.update {
            it.copy(
                isServiceRunning = running,
                statusKind = if (running) ServiceStatusKind.ACTIVE else ServiceStatusKind.STOPPED,
                statusMessage = message ?: if (running) {
                    "Menghubungkan stream SSE real-time…"
                } else {
                    "Service dihentikan"
                },
                pendingCount = if (running) it.pendingCount else 0,
            )
        }
        appendLog(
            message = if (running) {
                "Service diaktifkan (SSE real-time, hemat baterai)"
            } else {
                "Service dimatikan"
            },
            level = LogLevel.INFO,
        )
    }

    fun recordStreamConnected(context: Context) {
        ensureInitialized(context)
        val now = nowTime()
        PrintPreferences(context).lastPollTime = now
        _state.update {
            it.copy(
                lastPollTime = now,
                statusKind = if (it.isServiceRunning) ServiceStatusKind.ACTIVE else ServiceStatusKind.STOPPED,
                statusMessage = "SSE terhubung • Menunggu antrean real-time",
            )
        }
    }

    fun recordHeartbeat(context: Context) {
        ensureInitialized(context)
        val now = nowTime()
        PrintPreferences(context).lastPollTime = now
        _state.update {
            it.copy(
                lastPollTime = now,
                statusKind = if (it.isServiceRunning && it.statusKind != ServiceStatusKind.PRINTING) {
                    ServiceStatusKind.ACTIVE
                } else {
                    it.statusKind
                },
            )
        }
    }

    fun recordPollSuccess(context: Context, pendingCount: Int) {
        ensureInitialized(context)
        val now = nowTime()
        PrintPreferences(context).lastPollTime = now
        _state.update {
            it.copy(
                lastPollTime = now,
                pendingCount = pendingCount,
                statusKind = if (it.isServiceRunning) ServiceStatusKind.ACTIVE else ServiceStatusKind.STOPPED,
                statusMessage = if (pendingCount > 0) {
                    "$pendingCount antrean menunggu cetak"
                } else {
                    "SSE terhubung • Antrean kosong"
                },
            )
        }
    }

    fun setPendingCount(pendingCount: Int) {
        _state.update { it.copy(pendingCount = pendingCount.coerceAtLeast(0)) }
    }

    fun setPrinting(summary: String) {
        _state.update {
            it.copy(
                statusKind = ServiceStatusKind.PRINTING,
                statusMessage = "Mencetak: $summary",
            )
        }
    }

    fun recordPrintSuccess(context: Context, summary: String) {
        ensureInitialized(context)
        val now = nowDateTime()
        val prefs = PrintPreferences(context)
        val newCount = prefs.printedCount + 1
        prefs.printedCount = newCount
        prefs.lastPrintTime = now
        prefs.lastPrintSummary = summary
        prefs.lastError = ""

        _state.update {
            it.copy(
                lastPrintTime = now,
                lastPrintSummary = summary,
                lastError = "",
                printedCount = newCount,
                statusKind = if (it.isServiceRunning) ServiceStatusKind.ACTIVE else ServiceStatusKind.STOPPED,
                statusMessage = if (it.isServiceRunning) {
                    "Berhasil cetak • Memantau antrean"
                } else {
                    "Tes cetak berhasil"
                },
            )
        }
        appendLog("Cetak berhasil: $summary", LogLevel.SUCCESS)
    }

    fun recordError(context: Context, errorMessage: String) {
        ensureInitialized(context)
        val clean = errorMessage.trim().ifEmpty { "Kesalahan tidak diketahui" }
        val stamped = "[${nowTime()}] $clean"
        PrintPreferences(context).lastError = stamped
        _state.update {
            it.copy(
                lastError = stamped,
                statusKind = if (it.isServiceRunning) ServiceStatusKind.ERROR else it.statusKind,
                statusMessage = clean,
            )
        }
        appendLog(clean, LogLevel.ERROR)
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    fun appendLog(message: String, level: LogLevel) {
        val entry = PrintLogEntry(
            id = nextLogId++,
            timestamp = nowTime(),
            message = message,
            level = level,
        )
        _state.update { current ->
            val updated = (listOf(entry) + current.logs).take(MAX_LOGS)
            current.copy(logs = updated)
        }
    }

    private fun nowTime(): String {
        return SimpleDateFormat("HH:mm:ss", Locale("id", "ID")).format(Date())
    }

    private fun nowDateTime(): String {
        return SimpleDateFormat("dd/MM HH:mm:ss", Locale("id", "ID")).format(Date())
    }
}
