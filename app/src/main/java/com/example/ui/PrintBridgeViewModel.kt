package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PrintConfig
import com.example.data.PrintPreferences
import com.example.network.FirebaseQueueClient
import com.example.network.QueueFetchResult
import com.example.printer.BluetoothPrinterClient
import com.example.printer.EscPosFormatter
import com.example.printer.IncomingParseResult
import com.example.printer.IncomingPrintKind
import com.example.printer.IncomingPrintParser
import com.example.printer.IncomingPrintPayload
import com.example.printer.PairedPrinter
import com.example.printer.PrintResult
import com.example.service.BridgeStatus
import com.example.service.LogLevel
import com.example.service.PrintService
import com.example.service.PrintStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BridgeFormState(
    val selectedMac: String = "",
    val selectedPrinterName: String = "",
    val firebaseBaseUrl: String = PrintConfig.DEFAULT_FIREBASE_BASE_URL,
    val adminId: String = PrintConfig.DEFAULT_ADMIN_ID,
    val pairedPrinters: List<PairedPrinter> = emptyList(),
    val isBluetoothSupported: Boolean = true,
    val isBluetoothEnabled: Boolean = false,
    val hasBluetoothPermission: Boolean = false,
    val isTestingPrint: Boolean = false,
    val isCheckingQueue: Boolean = false,
    val showReceiptDialog: Boolean = false,
    val pendingIncomingPrint: IncomingPrintPayload? = null,
    val isPrintingIncoming: Boolean = false,
) {
    val monitoredUrl: String
        get() = PrintConfig.buildQueueUrl(firebaseBaseUrl, adminId)

    val displayPrinterLabel: String
        get() = when {
            selectedMac.isBlank() -> ""
            selectedPrinterName.isNotBlank() -> "$selectedPrinterName ($selectedMac)"
            else -> selectedMac
        }
}

sealed class UiEvent {
    data class ShowMessage(val message: String, val isError: Boolean = false) : UiEvent()
}

class PrintBridgeViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val preferences = PrintPreferences(appContext)
    private val printerClient = BluetoothPrinterClient(appContext)
    private val queueClient = FirebaseQueueClient()

    val bridgeStatus: StateFlow<BridgeStatus> = PrintStateStore.state

    private val _formState = MutableStateFlow(BridgeFormState())
    val formState: StateFlow<BridgeFormState> = _formState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    init {
        PrintStateStore.ensureInitialized(appContext)
        val saved = preferences.loadConfig()
        _formState.update {
            it.copy(
                selectedMac = saved.printerMac,
                selectedPrinterName = saved.printerName,
                firebaseBaseUrl = saved.firebaseBaseUrl,
                adminId = saved.adminId,
            )
        }
        refreshPrinters()
    }

    fun refreshPrinters() {
        val supported = printerClient.isBluetoothSupported()
        val hasPerm = printerClient.hasConnectPermission()
        val enabled = printerClient.isBluetoothEnabled()
        val devices = if (hasPerm && enabled) printerClient.getPairedPrinters() else emptyList()

        _formState.update { current ->
            val matched = devices.firstOrNull { it.macAddress.equals(current.selectedMac, ignoreCase = true) }
            current.copy(
                isBluetoothSupported = supported,
                hasBluetoothPermission = hasPerm,
                isBluetoothEnabled = enabled,
                pairedPrinters = devices,
                selectedPrinterName = matched?.name ?: current.selectedPrinterName,
            )
        }
    }

    fun onPrinterSelected(printer: PairedPrinter) {
        _formState.update {
            it.copy(
                selectedMac = printer.macAddress,
                selectedPrinterName = printer.name,
            )
        }
    }

    fun onFirebaseUrlChanged(value: String) {
        _formState.update { it.copy(firebaseBaseUrl = value) }
    }

    fun onAdminIdChanged(value: String) {
        // Izinkan karakter aman untuk node Firebase Realtime Database
        val filtered = value.replace(Regex("[^a-zA-Z0-9_-]"), "")
        _formState.update { it.copy(adminId = filtered) }
    }

    fun setReceiptDialogVisible(visible: Boolean) {
        _formState.update { it.copy(showReceiptDialog = visible) }
    }

    fun clearLogs() {
        PrintStateStore.clearLogs()
    }

    fun saveSettings(silent: Boolean = false): Boolean {
        val current = _formState.value
        val cleanUrl = PrintConfig.cleanFirebaseBaseUrl(current.firebaseBaseUrl)
        val cleanAdmin = PrintConfig.cleanAdminIdValue(current.adminId)

        if (!PrintConfig.isValidHttpUrl(cleanUrl)) {
            emitMessage("URL Firebase harus diawali https:// atau http://", isError = true)
            return false
        }
        if (cleanAdmin.isEmpty()) {
            emitMessage("ID Admin / Device wajib diisi", isError = true)
            return false
        }

        val config = PrintConfig(
            printerMac = current.selectedMac.trim(),
            printerName = current.selectedPrinterName.trim(),
            firebaseBaseUrl = cleanUrl,
            adminId = cleanAdmin,
        )
        preferences.saveConfig(config)
        _formState.update {
            it.copy(
                firebaseBaseUrl = cleanUrl,
                adminId = cleanAdmin,
            )
        }
        PrintStateStore.appendLog("Pengaturan disimpan (Admin: $cleanAdmin)", LogLevel.INFO)
        if (bridgeStatus.value.isServiceRunning && !silent) {
            try {
                PrintService.reload(appContext)
            } catch (_: Exception) {
                // Service akan membaca konfigurasi terbaru pada siklus reconnect berikutnya
            }
        }
        if (!silent) {
            val suffix = if (bridgeStatus.value.isServiceRunning) " • Stream SSE diperbarui" else ""
            emitMessage("Pengaturan berhasil disimpan$suffix")
        }
        return true
    }

    fun toggleService() {
        val isRunning = bridgeStatus.value.isServiceRunning
        if (isRunning) {
            try {
                PrintService.stop(appContext)
            } catch (_: Exception) {
                appContext.stopService(Intent(appContext, PrintService::class.java))
                PrintStateStore.setServiceRunning(appContext, running = false)
            }
            emitMessage("Service dimatikan")
        } else {
            if (!saveSettings(silent = true)) return
            if (_formState.value.selectedMac.isBlank()) {
                emitMessage(
                    "Catatan: Pilih printer Bluetooth agar antrean bisa langsung tercetak",
                    isError = false,
                )
            }
            try {
                PrintService.start(appContext)
                emitMessage("Service diaktifkan — stream SSE real-time")
            } catch (e: Exception) {
                val msg = "Gagal memulai service: ${e.message ?: e.javaClass.simpleName}"
                PrintStateStore.recordError(appContext, msg)
                emitMessage(msg, isError = true)
            }
        }
    }

    fun testPrint() {
        val current = _formState.value
        if (current.isTestingPrint) return
        if (current.selectedMac.isBlank()) {
            emitMessage("Pilih printer Bluetooth terlebih dahulu", isError = true)
            return
        }

        // Simpan konfigurasi printer terakhir yang dipilih
        preferences.saveConfig(
            PrintConfig(
                printerMac = current.selectedMac,
                printerName = current.selectedPrinterName,
                firebaseBaseUrl = current.firebaseBaseUrl,
                adminId = current.adminId,
            ),
        )

        _formState.update { it.copy(isTestingPrint = true) }
        emitMessage("Mengirim struk tes STRUKBRIDGE…")

        viewModelScope.launch {
            val payload = EscPosFormatter.buildTestReceiptBytes(
                adminId = current.adminId.ifBlank { "admin1" },
                printerName = current.selectedPrinterName.ifBlank { "Thermal 58mm" },
            )
            val result = withContext(Dispatchers.IO) {
                printerClient.printBytes(current.selectedMac, payload)
            }
            _formState.update { it.copy(isTestingPrint = false) }
            when (result) {
                is PrintResult.Success -> {
                    PrintStateStore.recordPrintSuccess(appContext, "Tes Cetak STRUKBRIDGE")
                    emitMessage("Struk tes STRUKBRIDGE berhasil dicetak!")
                }
                is PrintResult.Error -> {
                    PrintStateStore.recordError(appContext, result.message)
                    emitMessage(result.message, isError = true)
                }
            }
        }
    }

    fun checkQueueOnce() {
        val current = _formState.value
        if (current.isCheckingQueue) return
        if (!saveSettings(silent = true)) return

        val url = current.monitoredUrl
        _formState.update { it.copy(isCheckingQueue = true) }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                queueClient.fetchQueue(url)
            }
            _formState.update { it.copy(isCheckingQueue = false) }
            when (result) {
                is QueueFetchResult.Success -> {
                    val count = result.jobs.size
                    PrintStateStore.recordPollSuccess(appContext, pendingCount = count)
                    val msg = if (count == 0) {
                        "Koneksi Firebase OK • Antrean kosong"
                    } else {
                        "Ditemukan $count antrean cetak"
                    }
                    PrintStateStore.appendLog(msg, LogLevel.INFO)
                    emitMessage(msg)
                }
                is QueueFetchResult.Error -> {
                    PrintStateStore.recordError(appContext, result.message)
                    emitMessage(result.message, isError = true)
                }
            }
        }
    }

    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null || !IncomingPrintParser.isSupportedAction(intent)) return

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                IncomingPrintParser.parse(appContext.contentResolver, intent)
            }
            when (result) {
                is IncomingParseResult.Success -> {
                    // Refresh paired printers & ensure saved printer info is current
                    refreshPrinters()
                    _formState.update {
                        it.copy(
                            pendingIncomingPrint = result.payload,
                            isPrintingIncoming = false,
                        )
                    }
                    val kindLabel = if (result.payload.kind == IncomingPrintKind.RAW_ESC_POS) {
                        "ESC/POS raw"
                    } else {
                        "teks"
                    }
                    PrintStateStore.appendLog(
                        "Diterima ($kindLabel): ${result.payload.displayName}",
                        LogLevel.INFO,
                    )
                }
                is IncomingParseResult.Error -> {
                    PrintStateStore.recordError(appContext, result.message)
                    emitMessage(result.message, isError = true)
                }
                IncomingParseResult.NotApplicable -> Unit
            }
        }
    }

    fun dismissIncomingPrint() {
        if (_formState.value.isPrintingIncoming) return
        _formState.update { it.copy(pendingIncomingPrint = null) }
    }

    fun confirmIncomingPrint() {
        val current = _formState.value
        val payload = current.pendingIncomingPrint ?: return
        if (current.isPrintingIncoming) return

        val savedMac = current.selectedMac.ifBlank { preferences.loadConfig().printerMac }
        if (savedMac.isBlank()) {
            emitMessage("Pilih printer Bluetooth terlebih dahulu", isError = true)
            return
        }

        _formState.update { it.copy(isPrintingIncoming = true) }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                // Kirim raw bytes langsung tanpa mengubah byte untuk file .bin/.prn
                printerClient.printBytes(savedMac, payload.rawBytes)
            }
            when (result) {
                is PrintResult.Success -> {
                    val label = if (payload.kind == IncomingPrintKind.RAW_ESC_POS) {
                        "File ESC/POS: ${payload.displayName}"
                    } else {
                        "Cetak Teks: ${payload.displayName}"
                    }
                    PrintStateStore.recordPrintSuccess(appContext, label)
                    _formState.update {
                        it.copy(
                            isPrintingIncoming = false,
                            pendingIncomingPrint = null,
                        )
                    }
                    emitMessage("Berhasil mencetak ${payload.displayName}")
                }
                is PrintResult.Error -> {
                    PrintStateStore.recordError(appContext, result.message)
                    _formState.update { it.copy(isPrintingIncoming = false) }
                    emitMessage(result.message, isError = true)
                }
            }
        }
    }

    fun buildPreviewText(): String {
        val current = _formState.value
        return EscPosFormatter.buildTestReceiptPreviewText(
            adminId = current.adminId.ifBlank { "admin1" },
            printerName = current.selectedPrinterName.ifBlank { "Thermal 58mm" },
        )
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        _events.tryEmit(UiEvent.ShowMessage(message, isError))
    }
}
