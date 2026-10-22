package com.ccwatchdog.obd.transport

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Test

class BluetoothPermissionsTest {
    @Test
    fun api31AndAboveRequiresConnectAndScan() {
        assertEquals(
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN),
            BluetoothPermissions.required(31),
        )
    }

    @Test
    fun api30AndBelowRequiresFineLocation() {
        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), BluetoothPermissions.required(30))
        assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), BluetoothPermissions.required(24))
    }
}
