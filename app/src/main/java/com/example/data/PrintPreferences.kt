package com.example.data

import android.content.Context
import android.content.SharedPreferences
import java.net.URI
import java.net.URLEncoder

data class PrintConfig(
    val printerMac: String = "",
    val printerName: String = "",
    val firebaseBaseUrl: String = DEFAULT_FIREBASE_BASE_URL,
    val adminId: String = DEFAULT_ADMIN_ID,
) {
    val cleanBaseUrl: String
        get() = cleanFirebaseBaseUrl(firebaseBaseUrl)

    val cleanAdminId: String
        get() = cleanAdminIdValue(adminId)

    val monitoredUrl: String
        get() = buildQueueUrl(firebaseBaseUrl, adminId)

    companion object {
        const val DEFAULT_FIREBASE_BASE_URL =
            "https://nama-project.firebasedatabase.app/antrean_print"
        const val DEFAULT_ADMIN_ID = "admin1"

        fun cleanFirebaseBaseUrl(raw: String): String {
            var value = raw.trim()
            while (value.endsWith("/")) {
                value = value.dropLast(1)
            }
            if (value.endsWith(".json", ignoreCase = true)) {
                value = value.dropLast(5)
            }
            while (value.endsWith("/")) {
                value = value.dropLast(1)
            }
            return value
        }

        fun cleanAdminIdValue(raw: String): String {
            return raw.trim()
                .trim('/')
                .replace(Regex("[^a-zA-Z0-9_-]"), "")
        }

        fun buildQueueUrl(baseUrl: String, adminId: String): String {
            val cleanBase = cleanFirebaseBaseUrl(baseUrl)
            val cleanAdmin = cleanAdminIdValue(adminId)
            if (cleanBase.isEmpty() || cleanAdmin.isEmpty()) return ""
            return "$cleanBase/$cleanAdmin.json"
        }

        fun buildItemUrl(baseUrl: String, adminId: String, key: String): String {
            val cleanBase = cleanFirebaseBaseUrl(baseUrl)
            val cleanAdmin = cleanAdminIdValue(adminId)
            if (cleanBase.isEmpty() || cleanAdmin.isEmpty() || key.isBlank()) return ""
            val encodedKey = URLEncoder.encode(key, Charsets.UTF_8.name())
                .replace("+", "%20")
            return "$cleanBase/$cleanAdmin/$encodedKey.json"
        }

        fun isValidHttpUrl(raw: String): Boolean {
            val cleaned = cleanFirebaseBaseUrl(raw)
            if (!cleaned.startsWith("https://", ignoreCase = true) &&
                !cleaned.startsWith("http://", ignoreCase = true)
            ) {
                return false
            }
            return try {
                val uri = URI(cleaned)
                !uri.host.isNullOrBlank()
            } catch (_: Exception) {
                false
            }
        }
    }
}

class PrintPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): PrintConfig {
        return PrintConfig(
            printerMac = prefs.getString(KEY_PRINTER_MAC, "") ?: "",
            printerName = prefs.getString(KEY_PRINTER_NAME, "") ?: "",
            firebaseBaseUrl = prefs.getString(
                KEY_FIREBASE_BASE_URL,
                PrintConfig.DEFAULT_FIREBASE_BASE_URL,
            ) ?: PrintConfig.DEFAULT_FIREBASE_BASE_URL,
            adminId = prefs.getString(KEY_ADMIN_ID, PrintConfig.DEFAULT_ADMIN_ID)
                ?: PrintConfig.DEFAULT_ADMIN_ID,
        )
    }

    fun saveConfig(config: PrintConfig) {
        prefs.edit()
            .putString(KEY_PRINTER_MAC, config.printerMac.trim())
            .putString(KEY_PRINTER_NAME, config.printerName.trim())
            .putString(KEY_FIREBASE_BASE_URL, PrintConfig.cleanFirebaseBaseUrl(config.firebaseBaseUrl))
            .putString(KEY_ADMIN_ID, PrintConfig.cleanAdminIdValue(config.adminId))
            .apply()
    }

    var isServiceRunning: Boolean
        get() = prefs.getBoolean(KEY_SERVICE_RUNNING, false)
        set(value) = prefs.edit().putBoolean(KEY_SERVICE_RUNNING, value).apply()

    var lastPrintTime: String
        get() = prefs.getString(KEY_LAST_PRINT_TIME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_PRINT_TIME, value).apply()

    var lastPrintSummary: String
        get() = prefs.getString(KEY_LAST_PRINT_SUMMARY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_PRINT_SUMMARY, value).apply()

    var lastError: String
        get() = prefs.getString(KEY_LAST_ERROR, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_ERROR, value).apply()

    var lastPollTime: String
        get() = prefs.getString(KEY_LAST_POLL_TIME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_POLL_TIME, value).apply()

    var printedCount: Int
        get() = prefs.getInt(KEY_PRINTED_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_PRINTED_COUNT, value).apply()

    companion object {
        const val PREFS_NAME = "strukbridge_prefs"
        private const val KEY_PRINTER_MAC = "printer_mac"
        private const val KEY_PRINTER_NAME = "printer_name"
        private const val KEY_FIREBASE_BASE_URL = "firebase_base_url"
        private const val KEY_ADMIN_ID = "admin_id"
        private const val KEY_SERVICE_RUNNING = "service_running"
        private const val KEY_LAST_PRINT_TIME = "last_print_time"
        private const val KEY_LAST_PRINT_SUMMARY = "last_print_summary"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_LAST_POLL_TIME = "last_poll_time"
        private const val KEY_PRINTED_COUNT = "printed_count"
    }
}
