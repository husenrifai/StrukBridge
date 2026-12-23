package com.example.printer

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

data class PairedPrinter(
    val name: String,
    val macAddress: String,
)

sealed class PrintResult {
    data object Success : PrintResult()
    data class Error(val message: String) : PrintResult()
}

/**
 * Klien Bluetooth RFCOMM SPP (UUID 00001101-0000-1000-8000-00805f9b34fb).
 * Selalu menutup socket setelah selesai mencetak agar printer tidak terkunci.
 */
class BluetoothPrinterClient(private val context: Context) {

    private val appContext = context.applicationContext

    private val bluetoothAdapter: BluetoothAdapter?
        get() {
            val manager = appContext.getSystemService(BluetoothManager::class.java)
            return manager?.adapter
        }

    fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isBluetoothSupported(): Boolean = bluetoothAdapter != null

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun getPairedPrinters(): List<PairedPrinter> {
        if (!hasConnectPermission()) return emptyList()
        val adapter = bluetoothAdapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return try {
            adapter.bondedDevices
                ?.map { device ->
                    PairedPrinter(
                        name = device.name?.takeIf { it.isNotBlank() } ?: "Perangkat Bluetooth",
                        macAddress = device.address,
                    )
                }
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    fun printBytes(macAddress: String, payload: ByteArray): PrintResult {
        val cleanMac = macAddress.trim().uppercase()
        if (cleanMac.isEmpty()) {
            return PrintResult.Error("MAC Address printer belum dipilih")
        }
        if (!hasConnectPermission()) {
            return PrintResult.Error("Izin BLUETOOTH_CONNECT belum diberikan")
        }
        val adapter = bluetoothAdapter
            ?: return PrintResult.Error("Perangkat tidak mendukung Bluetooth")
        if (!adapter.isEnabled) {
            return PrintResult.Error("Bluetooth dalam kondisi mati")
        }

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(cleanMac)
        } catch (_: IllegalArgumentException) {
            return PrintResult.Error("Format MAC Address tidak valid: $cleanMac")
        }

        var socket: BluetoothSocket? = null
        var outputStream: OutputStream? = null

        return try {
            // Hentikan discovery agar koneksi RFCOMM stabil & cepat
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.BLUETOOTH_SCAN,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                try {
                    adapter.cancelDiscovery()
                } catch (_: SecurityException) {
                    // Abaikan jika tidak memiliki izin scan
                }
            }

            socket = try {
                device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
            } catch (primaryError: IOException) {
                // Fallback insecure RFCOMM untuk beberapa printer thermal 58mm murah
                try {
                    device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                        .also { it.connect() }
                } catch (_: IOException) {
                    throw primaryError
                }
            }

            outputStream = socket.outputStream
            outputStream.write(payload)
            outputStream.flush()
            // Beri waktu singkat agar buffer printer selesai membaca byte terakhir sebelum socket ditutup
            try {
                Thread.sleep(350L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }

            PrintResult.Success
        } catch (_: SecurityException) {
            PrintResult.Error("Akses Bluetooth ditolak oleh sistem")
        } catch (e: IOException) {
            PrintResult.Error("Gagal terhubung ke printer ($cleanMac): ${e.message ?: "Bluetooth error"}")
        } catch (e: Exception) {
            PrintResult.Error("Kesalahan cetak: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            try {
                outputStream?.close()
            } catch (_: IOException) {
                // Abaikan error penutupan stream
            }
            try {
                socket?.close()
            } catch (_: IOException) {
                // Abaikan error penutupan socket
            }
        }
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    }
}
