package com.ccwatchdog.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.ClusterPids
import com.ccwatchdog.obd.protocol.PollTarget
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.TpPids
import com.ccwatchdog.vag.MixedLiveSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun g(ecu: String, pid: Int) = GaugeConf(ecu, pid, GaugeStyle.NUMBER)
    private fun e(group: Int, field: Int) = g(TpPids.ENGINE, TpPids.pid(group, field))

    @Test fun freshInstallHasThreeThemedScreens() {
        val pages = DashboardStore(prefs).pages.value
        assertEquals(listOf("Двигатель", "Коробка", "Остальное"), pages.map { it.title })
        assertEquals(listOf(ScreenTheme.ENGINE, ScreenTheme.GEARBOX, ScreenTheme.OTHER), pages.map { it.theme })
        assertEquals(11, pages[0].gauges.size) // + пропуски зажигания (18.11.2026)
        assertTrue(pages[1].gauges.all { it.ecu == TpPids.GEARBOX })
        assertTrue(pages[2].gauges.all { it.ecu == CanPids.CAN_ECU })
    }

    @Test fun oldTabsAreReplacedOnceAndKeptAsBackup() {
        val old = DashboardStore.toJson(listOf(DashPage("x", "Мой экран", TpPids.ENGINE, listOf(e(115, 4)))))
        prefs.edit().putString("pages", old).commit()
        val pages = DashboardStore(prefs).pages.value
        assertEquals(listOf("engine", "gearbox", "other"), pages.map { it.id })
        assertEquals(old, prefs.getString("pages_before_three_screens", null))
    }

    @Test fun changesSurviveRestartAfterMigration() {
        val s = DashboardStore(prefs)
        s.remove("gearbox")
        val p = s.add("Мой", null, listOf(e(20, 1)))
        val again = DashboardStore(prefs).pages.value
        assertEquals(listOf("engine", "other", p.id), again.map { it.id })
        assertEquals(ScreenTheme.ENGINE, again[0].theme)
        assertNull(again[2].theme)
    }

    @Test fun lastPageCannotBeRemoved() {
        val s = DashboardStore(prefs)
        s.pages.value.toList().forEach { s.remove(it.id) }
        assertEquals(1, s.pages.value.size)
    }

    @Test fun pollSourceFollowsGauges() {
        fun target(vararg gauges: GaugeConf): PollTarget = DashPage("p", "p", null, gauges.toList()).target()
        val can = g(CanPids.CAN_ECU, CanPids.VOLTAGE)

        // Один источник — напрямую, шина на способ опроса не влияет.
        assertEquals(TpPids.ENGINE, target(e(115, 4), e(20, 1)).ecu)
        assertEquals(TpPids.ENGINE, target(e(115, 4), can).ecu)
        assertEquals("7E8", target(g("7E8", 0x05), can).ecu)
        assertEquals(ClusterPids.ECU, target(g(ClusterPids.ECU, ClusterPids.OIL)).ecu)
        assertEquals(CanPids.CAN_ECU, target(can).ecu)
        assertFalse(MixedLiveSource.isMixed(target(e(115, 4), can)))
        // Несколько источников — смешанный опрос.
        val mixed = target(e(115, 4), g("7E8", 0x05))
        assertNull(mixed.ecu)
        assertTrue(MixedLiveSource.isMixed(mixed))
        assertEquals(setOf(ReadKey(TpPids.ENGINE, TpPids.pid(115, 4)), ReadKey("7E8", 0x05)), mixed.keys)
        // Пустой экран и явно заданный источник.
        assertNull(target().ecu)
        assertEquals("7E8", DashPage("p", "p", "7E8", listOf(g("7E8", 0x05))).target().ecu)
    }

    @Test fun defaultScreensUseExpectedPolling() {
        val (engine, gearbox, other) = DashboardStore.threeScreens()
        assertTrue(MixedLiveSource.isMixed(engine.target()))
        assertEquals(TpPids.GEARBOX, gearbox.target().ecu)
        assertEquals(CanPids.CAN_ECU, other.target().ecu)
    }

    @Test fun sensorsSortedIntoThemes() {
        fun theme(ecu: String, pid: Int) = ScreenThemes.of(ReadKey(ecu, pid))
        assertEquals(ScreenTheme.ENGINE, theme(TpPids.ENGINE, TpPids.pid(20, 1)))
        assertEquals(ScreenTheme.ENGINE, theme(ClusterPids.ECU, ClusterPids.OIL))
        assertEquals(ScreenTheme.ENGINE, theme("7E8", 0x05))
        assertEquals(ScreenTheme.ENGINE, theme(CanPids.CAN_ECU, CanPids.BOOST))
        assertEquals(ScreenTheme.GEARBOX, theme(TpPids.GEARBOX, TpPids.pid(11, 1)))
        assertEquals(ScreenTheme.GEARBOX, theme(CanPids.CAN_ECU, CanPids.SELECTOR))
        assertEquals(ScreenTheme.OTHER, theme("7E8", 0x0D))
        assertEquals(ScreenTheme.OTHER, theme("7E8", 0x42))
        assertEquals(ScreenTheme.OTHER, theme(CanPids.CAN_ECU, CanPids.DOORS))
        assertEquals(ScreenTheme.OTHER, theme("7E9", 0x05))
    }

    @Test fun cycleEstimateGrowsWithSources() {
        val (engine, gearbox, other) = DashboardStore.threeScreens()
        // С приоритетами: быстрые группы (20, 115) каждый шаг, 114 через шаг, 14 + ОЖ + масло раз в 6 шагов.
        assertEquals(1.05, engine.cycleSeconds()!!, 0.01)
        assertEquals(0.44, gearbox.cycleSeconds()!!, 0.01) // 22 каждый шаг, 11 и 26 раз в 6 шагов
        assertNull(other.cycleSeconds())
        val twoBlocks = DashPage("p", "p", null, listOf(e(115, 4), g(TpPids.GEARBOX, TpPids.pid(11, 1))))
        assertTrue(twoBlocks.cycleSeconds()!! > 4.0)
    }

    @Test fun jsonKeepsTheme() {
        val pages = DashboardStore.threeScreens() + DashPage("x", "Без темы", null, emptyList())
        assertEquals(pages, DashboardStore.fromJson(DashboardStore.toJson(pages)))
    }
}
