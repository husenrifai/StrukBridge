package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.printer.IncomingPrintKind
import com.example.printer.IncomingPrintPayload
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PaperBorder
import com.example.ui.theme.PaperCream
import com.example.ui.theme.PaperInk

@Composable
fun IncomingPrintDialog(
    payload: IncomingPrintPayload,
    targetPrinterLabel: String,
    isPrinting: Boolean,
    onPrintNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isRawBinary = payload.kind == IncomingPrintKind.RAW_ESC_POS
    val hasPrinter = targetPrinterLabel.isNotBlank()

    AlertDialog(
        onDismissRequest = { if (!isPrinting) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = if (isRawBinary) Icons.Outlined.Memory else Icons.Outlined.Description,
                        contentDescription = stringResource(R.string.cd_incoming_file_icon),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(22.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.dialog_incoming_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(
                            text = if (isRawBinary) {
                                stringResource(R.string.dialog_incoming_badge_raw)
                            } else {
                                stringResource(R.string.dialog_incoming_badge_text)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column {
                    Text(
                        text = payload.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatByteSize(payload.byteCount),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (isRawBinary) {
                    Text(
                        text = stringResource(R.string.dialog_incoming_raw_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Pratinjau singkat (teks UTF-8 kertas thermal atau cuplikan hex ESC/POS)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = if (isRawBinary) MaterialTheme.colorScheme.surfaceVariant else PaperCream,
                    border = BorderStroke(
                        1.dp,
                        if (isRawBinary) MaterialTheme.colorScheme.outlineVariant else PaperBorder,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = if (isRawBinary) {
                                "HEX: ${payload.previewText}"
                            } else {
                                payload.previewText
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                            ),
                            color = if (isRawBinary) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                PaperInk
                            },
                            softWrap = isRawBinary,
                        )
                    }
                }

                // Info printer tujuan
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = if (hasPrinter) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (hasPrinter) Icons.Outlined.Print else Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = if (hasPrinter) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (hasPrinter) {
                                "${stringResource(R.string.dialog_incoming_target_printer)}: $targetPrinterLabel"
                            } else {
                                stringResource(R.string.dialog_incoming_no_printer)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasPrinter) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onPrintNow,
                enabled = hasPrinter && !isPrinting,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("incoming_print_now_button"),
            ) {
                if (isPrinting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Print,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.btn_print_now))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isPrinting,
                modifier = Modifier.testTag("incoming_print_cancel_button"),
            ) {
                Text(text = stringResource(R.string.btn_cancel))
            }
        },
    )
}

private fun formatByteSize(bytes: Int): String {
    return when {
        bytes < 1024 -> "$bytes byte"
        bytes < 1024 * 1024 -> "%.1f KB (%d byte)".format(bytes / 1024.0, bytes)
        else -> "%.2f MB (%d byte)".format(bytes / (1024.0 * 1024.0), bytes)
    }
}
