package com.ccwatchdog.obd.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Сопряжённые устройства. Сопряжение VIECAR выполняется в системных настройках Bluetooth. */
object BondedDevices {
    @SuppressLint("MissingPermission") // проверено ниже
    fun list(context: Context): List<AdapterDevice> {
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
            .map { AdapterDevice(it.name, it.address, kindOf(it.type)) }
            .sortedWith(compareByDescending<AdapterDevice> { looksLikeObd(it.name) }.thenBy { it.name ?: "" })
    }

    fun kindOf(type: Int): TransportKind = when (type) {
        BluetoothDevice.DEVICE_TYPE_CLASSIC -> TransportKind.CLASSIC_SPP
        BluetoothDevice.DEVICE_TYPE_LE -> TransportKind.BLE
        BluetoothDevice.DEVICE_TYPE_DUAL -> TransportKind.DUAL
        else -> TransportKind.UNKNOWN
    }

    /** Только для сортировки списка: OBD-подобные имена выше. Ничего не утверждает о совместимости. */
    fun looksLikeObd(name: String?): Boolean {
        val n = name?.uppercase() ?: return false
        return listOf("OBD", "ELM", "VIECAR", "VLINK", "V-LINK").any { n.contains(it) }
    }
}
