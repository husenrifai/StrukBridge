package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.ui.components.ActivityLogCard
import com.example.ui.components.ConfigCard
import com.example.ui.components.IncomingPrintDialog
import com.example.ui.components.ReceiptPreviewDialog
import com.example.ui.components.StatusHeroCard

@Composable
fun MainScreen(
    viewModel: PrintBridgeViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val bridgeStatus by viewModel.bridgeStatus.collectAsStateWithLifecycle()
    val formState by viewModel.formState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var lastSnackbarIsError by remember { mutableStateOf(false) }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    var missingPermissions by remember {
        mutableStateOf(
            requiredPermissions.any { perm ->
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
            },
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        missingPermissions = requiredPermissions.any { perm ->
            result[perm] != true &&
                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
        viewModel.refreshPrinters()
    }

    // Minta runtime permission otomatis saat aplikasi dibuka
    LaunchedEffect(Unit) {
        if (requiredPermissions.isNotEmpty() && missingPermissions) {
            permissionLauncher.launch(requiredPermissions.toTypedArray())
        }
    }

    // Segarkan daftar printer & status izin setiap kembali ke aplikasi
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                missingPermissions = requiredPermissions.any { perm ->
                    ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
                }
                viewModel.refreshPrinters()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Kumpulkan event snackbar
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.ShowMessage -> {
                    lastSnackbarIsError = event.isError
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    var copiedTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(copiedTrigger) {
        if (copiedTrigger > 0) {
            lastSnackbarIsError = false
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                context.getString(R.string.msg_url_copied),
            )
        }
    }

    val handleCopyUrl: (String) -> Unit = { url ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Firebase Queue URL", url))
        copiedTrigger++
    }

    if (formState.showReceiptDialog) {
        ReceiptPreviewDialog(
            receiptText = viewModel.buildPreviewText(),
            onDismiss = { viewModel.setReceiptDialogVisible(false) },
        )
    }

    formState.pendingIncomingPrint?.let { incomingPayload ->
        IncomingPrintDialog(
            payload = incomingPayload,
            targetPrinterLabel = formState.displayPrinterLabel,
            isPrinting = formState.isPrintingIncoming,
            onPrintNow = viewModel::confirmIncomingPrint,
            onDismiss = viewModel::dismissIncomingPrint,
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = if (lastSnackbarIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.inverseSurface
                    },
                    contentColor = if (lastSnackbarIsError) {
                        MaterialTheme.colorScheme.onError
                    } else {
                        MaterialTheme.colorScheme.inverseOnSurface
                    },
                    shape = RoundedCornerShape(14.dp),
                )
            }
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isWideScreen = maxWidth >= 720.dp
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = if (isWideScreen) 1040.dp else 600.dp),
                ) {
                    // Header Brand Row
                    BrandHeader(
                        onPreviewClick = { viewModel.setReceiptDialogVisible(true) },
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Permission warning banner (shown only when permissions are missing)
                    AnimatedVisibility(visible = missingPermissions) {
                        PermissionBanner(
                            onRequestPermission = {
                                permissionLauncher.launch(requiredPermissions.toTypedArray())
                            },
                            onOpenAppSettings = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier.padding(bottom = 14.dp),
                        )
                    }

                    if (isWideScreen) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                modifier = Modifier.weight(0.95f),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                StatusHeroCard(
                                    status = bridgeStatus,
                                    onToggleService = viewModel::toggleService,
                                )
                                ActivityLogCard(
                                    logs = bridgeStatus.logs,
                                    onClearLogs = viewModel::clearLogs,
                                    onOpenPreview = { viewModel.setReceiptDialogVisible(true) },
                                )
                            }
                            ConfigCard(
                                formState = formState,
                                onPrinterSelected = viewModel::onPrinterSelected,
                                onRefreshPrinters = viewModel::refreshPrinters,
                                onFirebaseUrlChanged = viewModel::onFirebaseUrlChanged,
                                onAdminIdChanged = viewModel::onAdminIdChanged,
                                onCopyUrl = handleCopyUrl,
                                onSaveSettings = { viewModel.saveSettings() },
                                onTestPrint = viewModel::testPrint,
                                onCheckQueueOnce = viewModel::checkQueueOnce,
                                modifier = Modifier.weight(1.05f),
                            )
                        }
                    } else {
                        StatusHeroCard(
                            status = bridgeStatus,
                            onToggleService = viewModel::toggleService,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        ConfigCard(
                            formState = formState,
                            onPrinterSelected = viewModel::onPrinterSelected,
                            onRefreshPrinters = viewModel::refreshPrinters,
                            onFirebaseUrlChanged = viewModel::onFirebaseUrlChanged,
                            onAdminIdChanged = viewModel::onAdminIdChanged,
                            onCopyUrl = handleCopyUrl,
                            onSaveSettings = { viewModel.saveSettings() },
                            onTestPrint = viewModel::testPrint,
                            onCheckQueueOnce = viewModel::checkQueueOnce,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        ActivityLogCard(
                            logs = bridgeStatus.logs,
                            onClearLogs = viewModel::clearLogs,
                            onOpenPreview = { viewModel.setReceiptDialogVisible(true) },
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))
                }
            }
        }
    }
}

@Composable
private fun BrandHeader(
    onPreviewClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Image(
                painter = painterResource(id = R.drawable.noor_print_logo_1798042133638),
                contentDescription = stringResource(R.string.cd_brand_logo),
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp)),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.app_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        IconButton(
            onClick = onPreviewClick,
            modifier = Modifier.testTag("header_preview_receipt_button"),
        ) {
            Icon(
                imageVector = Icons.Outlined.ReceiptLong,
                contentDescription = stringResource(R.string.cd_preview_receipt),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun PermissionBanner(
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.25f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Outlined.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.permission_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.permission_banner_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onOpenAppSettings,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                    modifier = Modifier.testTag("open_settings_button"),
                ) {
                    Text(stringResource(R.string.btn_open_settings))
                }
                TextButton(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                    modifier = Modifier.testTag("grant_permission_button"),
                ) {
                    Text(
                        text = stringResource(R.string.btn_grant_permission),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
