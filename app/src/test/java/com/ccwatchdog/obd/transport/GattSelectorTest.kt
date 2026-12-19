package com.ccwatchdog.obd.transport

import com.ccwatchdog.obd.transport.GattSelector.PROP_INDICATE
import com.ccwatchdog.obd.transport.GattSelector.PROP_NOTIFY
import com.ccwatchdog.obd.transport.GattSelector.PROP_WRITE
import com.ccwatchdog.obd.transport.GattSelector.PROP_WRITE_NO_RESPONSE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GattSelectorTest {
    private fun u(short: String) = "0000$short-0000-1000-8000-00805f9b34fb"
    private val gap = GattServiceInfo(u("1800"), listOf(GattCharInfo(u("2a00"), 0x02)))
    private val devInfo = GattServiceInfo(u("180a"), listOf(GattCharInfo(u("2a29"), 0x02 or PROP_NOTIFY or PROP_WRITE)))

    @Test fun fff0WithSeparateNotifyAndWrite() {
        val s = GattServiceInfo(u("fff0"), listOf(GattCharInfo(u("fff1"), PROP_NOTIFY), GattCharInfo(u("fff2"), PROP_WRITE_NO_RESPONSE)))
        assertEquals(GattChoice(u("fff0"), u("fff1"), u("fff2")), GattSelector.choose(listOf(gap, s)))
    }

    @Test fun ffe0SingleCharacteristicBothWays() {
        val s = GattServiceInfo(u("ffe0"), listOf(GattCharInfo(u("ffe1"), PROP_NOTIFY or PROP_WRITE_NO_RESPONSE)))
        assertEquals(GattChoice(u("ffe0"), u("ffe1"), u("ffe1")), GattSelector.choose(listOf(s)))
    }

    @Test fun preferredServiceWinsOverUnknown() {
        val unknown = GattServiceInfo("12345678-0000-1000-8000-00805f9b34fb", listOf(GattCharInfo("aaaa", PROP_NOTIFY or PROP_WRITE)))
        val fff0 = GattServiceInfo(u("FFF0"), listOf(GattCharInfo(u("fff1"), PROP_INDICATE), GattCharInfo(u("fff2"), PROP_WRITE)))
        assertEquals(u("fff0"), GattSelector.choose(listOf(unknown, fff0))!!.service)
    }

    @Test fun standardServicesAreIgnored() = assertNull(GattSelector.choose(listOf(gap, devInfo)))

    @Test fun serviceWithoutWritableCharIsSkipped() {
        val s = GattServiceInfo(u("fff0"), listOf(GattCharInfo(u("fff1"), PROP_NOTIFY)))
        assertNull(GattSelector.choose(listOf(s)))
    }

    @Test fun prefersWriteWithoutResponseAndComputesMtuChunk() {
        org.junit.Assert.assertTrue(GattSelector.preferNoResponse(PROP_WRITE or PROP_WRITE_NO_RESPONSE))
        org.junit.Assert.assertTrue(GattSelector.preferNoResponse(PROP_WRITE_NO_RESPONSE))
        org.junit.Assert.assertFalse(GattSelector.preferNoResponse(PROP_WRITE))
        assertEquals(244, GattSelector.chunkForMtu(247, true))
        assertEquals(182, GattSelector.chunkForMtu(185, true))
        assertEquals(20, GattSelector.chunkForMtu(23, true))
        assertEquals(20, GattSelector.chunkForMtu(247, false))
    }
}
