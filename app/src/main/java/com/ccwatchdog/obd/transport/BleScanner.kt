package com.ccwatchdog.obd.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class BleHit(val device: AdapterDevice, val rssi: Int)

/**
 * Поиск BLE-устройств (только приём рекламных пакетов — ничего не отправляет).
 * На Android ≤ 11 для результатов нужна включённая геолокация.
 */
class BleScanner(private val context: Context) {
    @SuppressLint("MissingPermission") // разрешения проверяются вызывающим экраном
    fun scan(): Flow<BleHit> = callbackFlow {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("BLE-поиск недоступен (Bluetooth выключен?)"))
            return@callbackFlow
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                val name = r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull()
                trySend(BleHit(AdapterDevice(name, r.device.address, TransportKind.BLE), r.rssi))
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("ошибка BLE-поиска, код $errorCode"))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(null, settings, cb) }.onFailure { close(it) }
        awaitClose { runCatching { scanner.stopScan(cb) } }
    }
}
