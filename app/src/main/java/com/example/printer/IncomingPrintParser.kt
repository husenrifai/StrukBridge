package com.example.printer

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.io.InputStream

enum class IncomingPrintKind {
    RAW_ESC_POS,
    PLAIN_TEXT,
}

data class IncomingPrintPayload(
    val displayName: String,
    val kind: IncomingPrintKind,
    val rawBytes: ByteArray,
    val previewText: String,
    val byteCount: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IncomingPrintPayload) return false
        return displayName == other.displayName &&
            kind == other.kind &&
            rawBytes.contentEquals(other.rawBytes) &&
            previewText == other.previewText &&
            byteCount == other.byteCount
    }

    override fun hashCode(): Int {
        var result = displayName.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + rawBytes.contentHashCode()
        result = 31 * result + previewText.hashCode()
        result = 31 * result + byteCount
        return result
    }
}

sealed class IncomingParseResult {
    data object NotApplicable : IncomingParseResult()
    data class Success(val payload: IncomingPrintPayload) : IncomingParseResult()
    data class Error(val message: String) : IncomingParseResult()
}

/**
 * Membaca dan menyiapkan data cetak dari Intent ACTION_SEND (Bagikan ke)
 * maupun ACTION_VIEW (Buka dengan) untuk file .bin/.prn (raw ESC/POS),
 * file .txt, dan teks biasa (EXTRA_TEXT).
 */
object IncomingPrintParser {
    private const val MAX_BINARY_BYTES = 5 * 1024 * 1024 // 5 MB
    private const val MAX_TEXT_BYTES = 1 * 1024 * 1024 // 1 MB
    private const val PREVIEW_MAX_CHARS = 320

    fun isSupportedAction(intent: Intent?): Boolean {
        return when (intent?.action) {
            Intent.ACTION_SEND, Intent.ACTION_VIEW -> true
            else -> false
        }
    }

    fun parse(contentResolver: ContentResolver, intent: Intent): IncomingParseResult {
        return when (intent.action) {
            Intent.ACTION_SEND -> parseSendIntent(contentResolver, intent)
            Intent.ACTION_VIEW -> parseViewIntent(contentResolver, intent)
            else -> IncomingParseResult.NotApplicable
        }
    }

    private fun parseSendIntent(contentResolver: ContentResolver, intent: Intent): IncomingParseResult {
        val streamUri: Uri? =
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

        if (streamUri != null) {
            return parseUri(contentResolver, streamUri, intent.type)
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

        if (!sharedText.isNullOrBlank()) {
            val formattedBytes = EscPosFormatter.buildReceiptBytes(
                title = null,
                bodyText = sharedText,
            )
            return IncomingParseResult.Success(
                IncomingPrintPayload(
                    displayName = "Teks yang dibagikan",
                    kind = IncomingPrintKind.PLAIN_TEXT,
                    rawBytes = formattedBytes,
                    previewText = buildShortPreview(sharedText),
                    byteCount = formattedBytes.size,
                ),
            )
        }

        return IncomingParseResult.Error("Tidak ada teks atau file yang bisa dicetak")
    }

    private fun parseViewIntent(contentResolver: ContentResolver, intent: Intent): IncomingParseResult {
        val uri = intent.data ?: return IncomingParseResult.Error("URI file tidak ditemukan")
        return parseUri(contentResolver, uri, intent.type)
    }

    private fun parseUri(
        contentResolver: ContentResolver,
        uri: Uri,
        intentMimeType: String?,
    ): IncomingParseResult {
        val fileName = resolveDisplayName(contentResolver, uri)
        val mimeType = (intentMimeType ?: contentResolver.getType(uri)).orEmpty().lowercase()
        val lowerName = fileName.lowercase()

        val isRawBinary = when {
            lowerName.endsWith(".bin") || lowerName.endsWith(".prn") -> true
            lowerName.endsWith(".txt") -> false
            mimeType == "application/octet-stream" -> true
            mimeType.startsWith("text/") -> false
            else -> true
        }

        return try {
            val inputStream = contentResolver.openInputStream(uri)
                ?: return IncomingParseResult.Error("Tidak dapat membuka file: $fileName")

            inputStream.use { stream ->
                if (isRawBinary) {
                    val bytes = readBytesWithLimit(stream, MAX_BINARY_BYTES)
                        ?: return IncomingParseResult.Error("Ukuran file terlalu besar (maks 5 MB)")
                    if (bytes.isEmpty()) {
                        return IncomingParseResult.Error("File kosong: $fileName")
                    }
                    IncomingParseResult.Success(
                        IncomingPrintPayload(
                            displayName = fileName,
                            kind = IncomingPrintKind.RAW_ESC_POS,
                            rawBytes = bytes,
                            previewText = buildHexPreview(bytes),
                            byteCount = bytes.size,
                        ),
                    )
                } else {
                    val bytes = readBytesWithLimit(stream, MAX_TEXT_BYTES)
                        ?: return IncomingParseResult.Error("Ukuran file teks terlalu besar (maks 1 MB)")
                    val text = String(bytes, Charsets.UTF_8)
                    if (text.isBlank()) {
                        return IncomingParseResult.Error("Isi file teks kosong: $fileName")
                    }
                    val formattedBytes = EscPosFormatter.buildReceiptBytes(
                        title = null,
                        bodyText = text,
                    )
                    IncomingParseResult.Success(
                        IncomingPrintPayload(
                            displayName = fileName,
                            kind = IncomingPrintKind.PLAIN_TEXT,
                            rawBytes = formattedBytes,
                            previewText = buildShortPreview(text),
                            byteCount = formattedBytes.size,
                        ),
                    )
                }
            }
        } catch (e: SecurityException) {
            IncomingParseResult.Error("Izin baca file ditolak: ${e.message ?: "akses dibatasi"}")
        } catch (e: Exception) {
            IncomingParseResult.Error("Gagal membaca file ($fileName): ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun resolveDisplayName(contentResolver: ContentResolver, uri: Uri): String {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            try {
                contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && cursor.moveToFirst()) {
                        val name = cursor.getString(nameIndex)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            } catch (_: Exception) {
                // Fallback ke lastPathSegment
            }
        }
        return uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: "file_cetak"
    }

    private fun readBytesWithLimit(inputStream: InputStream, maxBytes: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = inputStream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun buildShortPreview(text: String): String {
        val clean = text.replace("\r\n", "\n").replace("\r", "\n").trim()
        return if (clean.length <= PREVIEW_MAX_CHARS) {
            clean
        } else {
            clean.take(PREVIEW_MAX_CHARS).trimEnd() + "\n…"
        }
    }

    private fun buildHexPreview(bytes: ByteArray): String {
        val sampleCount = bytes.size.coerceAtMost(24)
        val hex = (0 until sampleCount).joinToString(" ") { idx ->
            "%02X".format(bytes[idx].toInt() and 0xFF)
        }
        return if (bytes.size > sampleCount) "$hex …" else hex
    }
}
