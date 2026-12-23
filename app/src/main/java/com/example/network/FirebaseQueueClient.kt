package com.example.network

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

data class PrintJob(
    val key: String,
    val title: String?,
    val text: String,
)

sealed class QueueFetchResult {
    data class Success(val jobs: List<PrintJob>) : QueueFetchResult()
    data class Error(val message: String) : QueueFetchResult()
}

sealed class SseEvent {
    data object Connected : SseEvent()
    data object KeepAlive : SseEvent()
    data class JobsReceived(val jobs: List<PrintJob>) : SseEvent()
    data class StreamError(val message: String, val isAuthOrConfigError: Boolean = false) : SseEvent()
}

/**
 * Klien ringan Firebase Realtime Database REST API menggunakan HttpURLConnection
 * (tanpa SDK Firebase berat) dengan dukungan Server-Sent Events (SSE)
 * untuk pencetakan real-time & hemat baterai.
 */
class FirebaseQueueClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 10_000,
    // Firebase mengirim event keep-alive tiap ~30 detik; timeout 70 detik mendeteksi koneksi putus
    private val streamReadTimeoutMs: Int = 70_000,
) {
    private val activeStreamConnection = AtomicReference<HttpURLConnection?>(null)

    /**
     * Memutus koneksi SSE yang sedang berjalan secara instan agar service langsung berhenti
     * atau berpindah URL tanpa menunggu timeout.
     */
    fun cancelActiveStream() {
        val conn = activeStreamConnection.getAndSet(null)
        try {
            conn?.disconnect()
        } catch (_: Exception) {
            // Abaikan error disconnect
        }
    }

    /**
     * Membuka koneksi streaming SSE (`Accept: text/event-stream`) ke node Firebase.
     * Method ini blocking — jalankan di thread I/O (`Dispatchers.IO`).
     */
    fun listenStream(
        queueUrl: String,
        isActive: () -> Boolean,
        onEvent: (SseEvent) -> Unit,
    ) {
        if (queueUrl.isBlank()) {
            onEvent(SseEvent.StreamError("URL antrean Firebase belum dikonfigurasi", isAuthOrConfigError = true))
            return
        }

        var currentUrl = queueUrl
        var connection: HttpURLConnection? = null
        try {
            var redirects = 0
            while (isActive()) {
                val nextConn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = connectTimeoutMs
                    readTimeout = streamReadTimeoutMs
                    useCaches = false
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Connection", "keep-alive")
                }

                connection = nextConn
                activeStreamConnection.set(nextConn)

                val code = nextConn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == 307 ||
                    code == 308
                ) {
                    val location = nextConn.getHeaderField("Location")
                    nextConn.disconnect()
                    if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                        onEvent(SseEvent.StreamError("Terlalu banyak redirect dari Firebase (HTTP $code)"))
                        return
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }

                if (code !in 200..299) {
                    val errBody = nextConn.errorStream?.use { stream ->
                        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                    }.orEmpty().take(120)
                    val isConfigErr = code == 401 || code == 403 || code == 404
                    val suffix = if (errBody.isNotBlank()) " ($errBody)" else ""
                    onEvent(
                        SseEvent.StreamError(
                            message = "HTTP $code saat membuka SSE Firebase$suffix",
                            isAuthOrConfigError = isConfigErr,
                        ),
                    )
                    return
                }
                break
            }

            if (!isActive() || connection == null) return

            onEvent(SseEvent.Connected)

            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                var eventName = ""
                val dataBuilder = StringBuilder()

                while (isActive()) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> {
                            eventName = line.substring(6).trim()
                        }
                        line.startsWith("data:") -> {
                            if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                            dataBuilder.append(line.substring(5).trim())
                        }
                        line.isEmpty() -> {
                            if (eventName.isNotEmpty()) {
                                handleSseFrame(eventName, dataBuilder.toString(), onEvent)
                                eventName = ""
                                dataBuilder.clear()
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (isActive()) {
                onEvent(
                    SseEvent.StreamError(
                        "Koneksi SSE terputus: ${e.message ?: e.javaClass.simpleName}",
                    ),
                )
            }
        } finally {
            if (activeStreamConnection.get() === connection) {
                activeStreamConnection.set(null)
            }
            try {
                connection?.disconnect()
            } catch (_: Exception) {
                // Abaikan
            }
        }
    }

    internal fun handleSseFrame(
        eventName: String,
        rawData: String,
        onEvent: (SseEvent) -> Unit,
    ) {
        when (eventName.lowercase()) {
            "keep-alive" -> onEvent(SseEvent.KeepAlive)
            "cancel" -> onEvent(
                SseEvent.StreamError(
                    "Stream dibatalkan Firebase (periksa Rules database)",
                    isAuthOrConfigError = true,
                ),
            )
            "auth_revoked" -> onEvent(
                SseEvent.StreamError(
                    "Akses Firebase dicabut (auth_revoked)",
                    isAuthOrConfigError = true,
                ),
            )
            "put", "patch" -> {
                val jobs = parseSsePayload(rawData)
                if (jobs.isNotEmpty()) {
                    onEvent(SseEvent.JobsReceived(jobs))
                }
            }
        }
    }

    internal fun parseSsePayload(rawData: String): List<PrintJob> {
        val trimmed = rawData.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) {
            return emptyList()
        }

        val envelope = try {
            JSONObject(trimmed)
        } catch (_: Exception) {
            return emptyList()
        }

        val path = envelope.optString("path", "/")
        if (!envelope.has("data") || envelope.isNull("data")) {
            return emptyList()
        }

        val normalizedPath = path.trim('/')
        return when {
            normalizedPath.isEmpty() -> {
                // Snapshot awal atau patch di root node admin
                val dataObj = envelope.optJSONObject("data") ?: return emptyList()
                parseJobsFromObject(dataObj)
            }
            !normalizedPath.contains('/') -> {
                // Satu item baru masuk atau diperbarui pada /{key}
                val itemObj = envelope.optJSONObject("data")
                if (itemObj != null) {
                    parseSingleJob(normalizedPath, itemObj)?.let { listOf(it) } ?: emptyList()
                } else {
                    val rawText = envelope.optString("data", "")
                    if (rawText.isNotBlank() && !rawText.equals("null", ignoreCase = true)) {
                        listOf(PrintJob(key = normalizedPath, title = null, text = rawText))
                    } else {
                        emptyList()
                    }
                }
            }
            else -> {
                // Update parsial sub-field (mis. /{key}/teks); abaikan agar tidak mencetak potongan
                emptyList()
            }
        }
    }

    fun fetchQueue(queueUrl: String): QueueFetchResult {
        if (queueUrl.isBlank()) {
            return QueueFetchResult.Error("URL antrean Firebase belum dikonfigurasi")
        }

        var connection: HttpURLConnection? = null
        return try {
            val url = URL(queueUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                setRequestProperty("Accept", "application/json")
            }

            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                val errBody = connection.errorStream?.use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                }.orEmpty().take(120)
                val suffix = if (errBody.isNotBlank()) " ($errBody)" else ""
                return QueueFetchResult.Error("HTTP $statusCode saat cek antrean$suffix")
            }

            val responseBody = connection.inputStream.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
            }.trim()

            if (responseBody.isEmpty() || responseBody.equals("null", ignoreCase = true)) {
                return QueueFetchResult.Success(emptyList())
            }

            QueueFetchResult.Success(parseJobs(responseBody))
        } catch (e: Exception) {
            QueueFetchResult.Error(
                "Gagal koneksi Firebase: ${e.message ?: e.javaClass.simpleName}",
            )
        } finally {
            connection?.disconnect()
        }
    }

    fun deleteItem(itemUrl: String): Result<Unit> {
        if (itemUrl.isBlank()) {
            return Result.failure(IllegalArgumentException("URL item antrean kosong"))
        }

        var connection: HttpURLConnection? = null
        return try {
            val url = URL(itemUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
            }

            val statusCode = connection.responseCode
            if (statusCode in 200..299) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("HTTP $statusCode saat menghapus antrean"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    internal fun parseJobs(jsonString: String): List<PrintJob> {
        return parseJobsFromObject(JSONObject(jsonString))
    }

    private fun parseJobsFromObject(root: JSONObject): List<PrintJob> {
        val keys = mutableListOf<String>()
        val iterator = root.keys()
        while (iterator.hasNext()) {
            keys.add(iterator.next())
        }
        // Urutkan agar antrean Firebase push key dicetak secara FIFO
        keys.sort()

        val result = mutableListOf<PrintJob>()
        for (key in keys) {
            val itemObj = root.optJSONObject(key)
            if (itemObj != null) {
                parseSingleJob(key, itemObj)?.let(result::add)
            } else {
                val rawText = root.optString(key, "")
                if (rawText.isNotBlank() && !rawText.equals("null", ignoreCase = true)) {
                    result.add(PrintJob(key = key, title = null, text = rawText))
                }
            }
        }
        return result
    }

    private fun parseSingleJob(key: String, itemObj: JSONObject): PrintJob? {
        val text = when {
            itemObj.has("teks") && !itemObj.isNull("teks") -> itemObj.optString("teks")
            itemObj.has("text") && !itemObj.isNull("text") -> itemObj.optString("text")
            else -> ""
        }
        val title = when {
            itemObj.has("judul") && !itemObj.isNull("judul") -> itemObj.optString("judul")
            itemObj.has("title") && !itemObj.isNull("title") -> itemObj.optString("title")
            else -> null
        }?.takeIf { it.isNotBlank() }

        return if (text.isNotBlank() || !title.isNullOrBlank()) {
            PrintJob(key = key, title = title, text = text)
        } else {
            null
        }
    }

    companion object {
        private const val MAX_REDIRECTS = 5
    }
}
