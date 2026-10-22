package com.ccwatchdog.obd.transport

import android.Manifest

/**
 * Runtime-разрешения Bluetooth зависят от версии Android (версия Teyes пока не подтверждена):
 * - API 31+: BLUETOOTH_CONNECT (сопряжённые устройства, соединение) и BLUETOOTH_SCAN (поиск);
 * - API ≤ 30: BLUETOOTH/BLUETOOTH_ADMIN выдаются при установке, для поиска нужна ACCESS_FINE_LOCATION.
 */
object BluetoothPermissions {
    fun required(sdkInt: Int): List<String> =
        if (sdkInt >= 31) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
}
