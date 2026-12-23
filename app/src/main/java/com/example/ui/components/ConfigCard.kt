package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.printer.PairedPrinter
import com.example.ui.BridgeFormState
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigCard(
    formState: BridgeFormState,
    onPrinterSelected: (PairedPrinter) -> Unit,
    onRefreshPrinters: () -> Unit,
    onFirebaseUrlChanged: (String) -> Unit,
    onAdminIdChanged: (String) -> Unit,
    onCopyUrl: (String) -> Unit,
    onSaveSettings: () -> Unit,
    onTestPrint: () -> Unit,
    onCheckQueueOnce: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var printerExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.section_config),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                IconButton(
                    onClick = onRefreshPrinters,
                    modifier = Modifier.testTag("refresh_printers_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_printers),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Bluetooth paired printer dropdown
            ExposedDropdownMenuBox(
                expanded = printerExpanded,
                onExpandedChange = { printerExpanded = it },
            ) {
                OutlinedTextField(
                    value = formState.displayPrinterLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.field_printer)) },
                    placeholder = { Text(stringResource(R.string.field_printer_placeholder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Bluetooth,
                            contentDescription = stringResource(R.string.cd_printer_icon),
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = printerExpanded)
                    },
                    supportingText = {
                        val hint = when {
                            !formState.isBluetoothSupported ->
                                "Perangkat ini tidak memiliki modul Bluetooth"
                            !formState.hasBluetoothPermission ->
                                "Izinkan akses Bluetooth untuk melihat daftar printer"
                            !formState.isBluetoothEnabled ->
                                "Bluetooth HP sedang mati. Aktifkan lalu tekan Segarkan"
                            formState.pairedPrinters.isEmpty() ->
                                stringResource(R.string.field_printer_empty)
                            else -> "${formState.pairedPrinters.size} perangkat ter-pair ditemukan"
                        }
                        Text(text = hint, style = MaterialTheme.typography.bodySmall)
                    },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                        .testTag("printer_dropdown_field"),
                )

                ExposedDropdownMenu(
                    expanded = printerExpanded,
                    onDismissRequest = { printerExpanded = false },
                ) {
                    if (formState.pairedPrinters.isEmpty()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.field_printer_empty),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            onClick = {
                                printerExpanded = false
                                onRefreshPrinters()
                            },
                        )
                    } else {
                        formState.pairedPrinters.forEach { printer ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = printer.name,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                        )
                                        Text(
                                            text = printer.macAddress,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Print,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    onPrinterSelected(printer)
                                    printerExpanded = false
                                },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Firebase RTDB base URL field
            OutlinedTextField(
                value = formState.firebaseBaseUrl,
                onValueChange = onFirebaseUrlChanged,
                label = { Text(stringResource(R.string.field_firebase_url)) },
                placeholder = { Text(stringResource(R.string.field_firebase_hint)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.CloudQueue,
                        contentDescription = stringResource(R.string.cd_firebase_icon),
                        modifier = Modifier.size(20.dp),
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("firebase_url_input"),
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Admin / Device ID field
            OutlinedTextField(
                value = formState.adminId,
                onValueChange = onAdminIdChanged,
                label = { Text(stringResource(R.string.field_admin_id)) },
                placeholder = { Text(stringResource(R.string.field_admin_hint)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Badge,
                        contentDescription = stringResource(R.string.cd_admin_icon),
                        modifier = Modifier.size(20.dp),
                    )
                },
                supportingText = {
                    Text(
                        text = "Setiap HP hanya mencetak node miliknya sendiri (contoh: admin1, admin2)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                shape = RoundedCornerShape(14.dp),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_id_input"),
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Monitored URL live preview box
            val monitoredUrl = formState.monitoredUrl.ifBlank { "(lengkapi URL & ID Admin)" }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.field_monitored_url),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = monitoredUrl,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = {
                        if (formState.monitoredUrl.isNotBlank()) {
                            onCopyUrl(formState.monitoredUrl)
                        }
                    },
                    modifier = Modifier.testTag("copy_url_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_url),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Action buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onSaveSettings,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("save_settings_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Save,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.btn_save_settings),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                OutlinedButton(
                    onClick = onTestPrint,
                    enabled = !formState.isTestingPrint,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("test_print_button"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                ) {
                    if (formState.isTestingPrint) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Print,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.btn_test_print),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            TextButton(
                onClick = onCheckQueueOnce,
                enabled = !formState.isCheckingQueue,
                modifier = Modifier
                    .align(Alignment.End)
                    .testTag("check_queue_button"),
            ) {
                if (formState.isCheckingQueue) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.btn_check_queue))
            }
        }
    }
}
