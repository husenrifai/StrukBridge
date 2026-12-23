package com.example.printer

import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ESC/POS formatter khusus printer thermal Bluetooth 58mm (32 karakter/baris).
 */
object EscPosFormatter {
    const val LINE_WIDTH = 32

    private val CMD_INIT = byteArrayOf(0x1B, 0x40) // ESC @ - Reset printer
    private val CMD_ALIGN_LEFT = byteArrayOf(0x1B, 0x61, 0x00) // ESC a 0
    private val CMD_ALIGN_CENTER = byteArrayOf(0x1B, 0x61, 0x01) // ESC a 1
    private val CMD_BOLD_OFF = byteArrayOf(0x1B, 0x45, 0x00) // ESC E 0
    private val CMD_BOLD_ON = byteArrayOf(0x1B, 0x45, 0x01) // ESC E 1
    private val CMD_SIZE_NORMAL = byteArrayOf(0x1D, 0x21, 0x00) // GS ! 0
    private val CMD_FEED_3_LINES = byteArrayOf(0x1B, 0x64, 0x03) // ESC d 3
    private val LINE_BREAK = byteArrayOf(0x0A)

    fun buildReceiptBytes(
        title: String? = null,
        bodyText: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(CMD_INIT)
        out.write(CMD_SIZE_NORMAL)

        val cleanTitle = title?.trim().orEmpty()
        if (cleanTitle.isNotEmpty()) {
            out.write(CMD_ALIGN_CENTER)
            out.write(CMD_BOLD_ON)
            cleanTitle.lines().forEach { line ->
                val wrapped = wrapLine(line, LINE_WIDTH)
                out.write(wrapped.toByteArray(Charsets.UTF_8))
                out.write(LINE_BREAK)
            }
            out.write(CMD_BOLD_OFF)
            out.write(CMD_ALIGN_LEFT)
            out.write(divider('-').toByteArray(Charsets.UTF_8))
            out.write(LINE_BREAK)
        } else {
            out.write(CMD_ALIGN_LEFT)
            out.write(CMD_BOLD_OFF)
        }

        val normalizedBody = bodyText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        out.write(normalizedBody.toByteArray(Charsets.UTF_8))
        if (!normalizedBody.endsWith("\n")) {
            out.write(LINE_BREAK)
        }

        // Feed 3 baris kertas di akhir agar mudah disobek
        out.write(LINE_BREAK)
        out.write(LINE_BREAK)
        out.write(LINE_BREAK)
        out.write(CMD_FEED_3_LINES)

        return out.toByteArray()
    }

    fun buildTestReceiptBytes(
        adminId: String,
        printerName: String,
        now: Date = Date(),
    ): ByteArray {
        val preview = buildTestReceiptBody(adminId, printerName, now)
        return buildReceiptBytes(
            title = "STRUKBRIDGE",
            bodyText = preview,
        )
    }

    fun buildTestReceiptPreviewText(
        adminId: String,
        printerName: String,
        now: Date = Date(),
    ): String {
        val header = buildString {
            appendLine(centerText("STRUKBRIDGE"))
            appendLine(divider('-'))
        }
        return header + buildTestReceiptBody(adminId, printerName, now)
    }

    private fun buildTestReceiptBody(
        adminId: String,
        printerName: String,
        now: Date,
    ): String {
        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("id", "ID"))
        val safeAdmin = adminId.ifBlank { "-" }
        val safePrinter = printerName.ifBlank { "Thermal 58mm" }.take(20)

        return buildString {
            appendLine(centerText("TES CETAK PRINTER 58MM"))
            appendLine(divider('='))
            appendLine(twoColumn("Tanggal", dateFormat.format(now)))
            appendLine(twoColumn("Admin ID", safeAdmin))
            appendLine(twoColumn("Printer", safePrinter))
            appendLine(twoColumn("Lebar", "$LINE_WIDTH karakter/baris"))
            appendLine(divider('-'))
            appendLine(twoColumn("Beras 5kg", "Rp 72.000"))
            appendLine(twoColumn("Minyak Goreng 2L", "Rp 36.000"))
            appendLine(twoColumn("Gula Pasir 1kg", "Rp 18.000"))
            appendLine(divider('-'))
            appendLine(twoColumn("TOTAL TES", "Rp 126.000"))
            appendLine(divider('='))
            appendLine(centerText("Koneksi Bluetooth RFCOMM OK"))
            appendLine(centerText("StrukBridge Siap!"))
        }
    }

    fun divider(char: Char = '-'): String = char.toString().repeat(LINE_WIDTH)

    fun centerText(text: String, width: Int = LINE_WIDTH): String {
        val trimmed = text.trim()
        if (trimmed.length >= width) return trimmed.take(width)
        val leftPad = (width - trimmed.length) / 2
        return " ".repeat(leftPad) + trimmed
    }

    fun twoColumn(left: String, right: String, width: Int = LINE_WIDTH): String {
        val cleanRight = right.trim()
        val maxLeft = (width - cleanRight.length - 1).coerceAtLeast(1)
        val cleanLeft = left.trim().take(maxLeft)
        val spaces = (width - cleanLeft.length - cleanRight.length).coerceAtLeast(1)
        return cleanLeft + " ".repeat(spaces) + cleanRight
    }

    fun wrapLine(text: String, width: Int = LINE_WIDTH): String {
        val trimmed = text.trimEnd()
        if (trimmed.length <= width) return trimmed
        val result = mutableListOf<String>()
        var remaining = trimmed
        while (remaining.length > width) {
            val splitIndex = remaining.lastIndexOf(' ', width).let { if (it <= 0) width else it }
            result.add(remaining.substring(0, splitIndex).trimEnd())
            remaining = remaining.substring(splitIndex).trimStart()
        }
        if (remaining.isNotEmpty()) {
            result.add(remaining)
        }
        return result.joinToString("\n")
    }
}
