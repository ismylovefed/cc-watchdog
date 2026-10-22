package com.ccwatchdog.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ccwatchdog.obd.protocol.Discovery
import com.ccwatchdog.obd.protocol.ReadKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DashboardStoreTest {
    private val prefs get() = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("dash-test", Context.MODE_PRIVATE)

    @Before fun clean() = prefs.edit().clear().commit().let { }

    private val discovery = Discovery(
        done = true,
        ecus = mapOf(
            "7E8" to setOf(0x01, 0x04, 0x05, 0x06, 0x0C, 0x0D, 0x0E, 0x0F, 0x11, 0x20),
            "7E9" to setOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x11, 0x20),
        ),
        primaryEcu = "7E8",
    )

    @Test fun defaultEnginePageThenPagePerNewEcu() {
        val s = DashboardStore(prefs)
        assertEquals(listOf("Двигатель"), s.pages.value.map { it.title })
        s.ensureForDiscovery(discovery)
        val pages = s.pages.value
        assertEquals(2, pages.size)
        val second = pages[1]
        assertEquals("7E9", second.ecu)
        assertEquals("Блок 7E9", second.title)
        assertEquals(listOf(0x0C, 0x0D, 0x05, 0x04, 0x11), second.gauges.map { it.pid })
    }

    @Test fun deletedPageDoesNotComeBack() {
        val s = DashboardStore(prefs)
        s.ensureForDiscovery(discovery)
        s.remove(s.pages.value[1].id)
        s.ensureForDiscovery(discovery)
        assertEquals(1, s.pages.value.size)
    }

    @Test fun persistsAcrossInstances() {
        val s = DashboardStore(prefs)
        val p = s.add("Смешанный", null, listOf(GaugeConf("7E8", 0x0C, GaugeStyle.TREND), GaugeConf("7E9", 0x0C, GaugeStyle.NUMBER)))
        val again = DashboardStore(prefs).pages.value.first { it.id == p.id }
        assertNull(again.ecu)
        assertEquals(GaugeStyle.TREND, again.gauges[0].style)
        assertEquals(setOf(ReadKey("7E8", 0x0C), ReadKey("7E9", 0x0C)), again.target().keys)
    }

    @Test fun lastPageCannotBeRemoved() {
        val s = DashboardStore(prefs)
        s.remove("engine")
        assertTrue(s.pages.value.isNotEmpty())
    }
}
