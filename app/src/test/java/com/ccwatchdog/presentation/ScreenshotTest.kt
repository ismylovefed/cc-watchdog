package com.ccwatchdog.presentation

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.Modifier
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ccwatchdog.presentation.theme.WatchdogTheme
import com.ccwatchdog.presentation.screens.DashboardPageView
import com.ccwatchdog.data.DashPage
import com.ccwatchdog.data.GaugeConf
import com.ccwatchdog.data.GaugeStyle
import com.ccwatchdog.domain.ChartPoint
import com.ccwatchdog.obd.protocol.Discovery
import com.ccwatchdog.obd.protocol.LiveState
import com.ccwatchdog.obd.protocol.ReadKey
import com.ccwatchdog.obd.protocol.Reading
import com.ccwatchdog.obd.protocol.ReadingStatus
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Рендер экранов для визуальной проверки без устройства. Результат: app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Robolectric сбрасывает окружение между тестами — подписки на базу и фоновые задачи надо остановить. */
    @org.junit.After
    fun tearDown() {
        rule.activity.viewModelStore.clear()
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<com.ccwatchdog.WatchdogApp>()
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.delay(50) }
        app.appScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        runCatching { app.database.close() }
    }

    private fun shoot(name: String, width: WindowWidthSizeClass, d: Destination) {
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AppScaffold(width, d)
                }
            }
        }
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shootDashboard(name: String, palette: com.ccwatchdog.presentation.theme.Palette = com.ccwatchdog.presentation.theme.Palettes.RUBBER) {
        val now = 100_000L
        val gauges = listOf(
            GaugeConf("7E8", 0x0C, GaugeStyle.DIAL), GaugeConf("7E8", 0x0D, GaugeStyle.DIAL),
            GaugeConf("7E8", 0x05, GaugeStyle.BAR), GaugeConf("7E8", 0x04, GaugeStyle.BAR),
            GaugeConf("7E8", 0x0F, GaugeStyle.NUMBER), GaugeConf("7E8", 0x0E, GaugeStyle.TREND),
        )
        val values = mapOf(0x0C to 2350.0, 0x0D to 64.0, 0x05 to 88.0, 0x04 to 37.6, 0x0F to 27.0, 0x0E to 12.5)
        val readings = values.map { (pid, v) -> ReadKey("7E8", pid) to Reading(pid, v, now - 200, ReadingStatus.OK, now - 200, null, "7E8") }.toMap() +
            (ReadKey("7E8", 0x0F) to Reading(0x0F, 27.0, now - 9_000, ReadingStatus.NO_DATA, now - 300, null, "7E8"))
        val history = mapOf(ReadKey("7E8", 0x0E) to (0 until 40).map { ChartPoint(now - 40_000 + it * 1000L, 8.0 + (it % 9) * 1.3) })
        val live = LiveState(Discovery(done = true, ecus = mapOf("7E8" to values.keys), primaryEcu = "7E8"), readings, history, polling = true, addressing = "7E8 напрямую")
        rule.setContent {
            WatchdogTheme(palette) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    DashboardPageView(DashPage("t", "Двигатель", "7E8", gauges), live, now) {}
                }
            }
        }
        save(name)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val v = rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesDashboard() = shootDashboard("teyes_dashboard")

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesDashboardVw() = shootDashboard("teyes_dashboard_vw")

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesDashboardAudi() = shootDashboard("teyes_dashboard_audi")

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesDashboardSkoda() = shootDashboard("teyes_dashboard_skoda")

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesDsg() = shoot("teyes_dsg", WindowWidthSizeClass.Expanded, Destination.Dsg)

    /** Все силуэты на одном листе — проверка пропорций. */
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun silhouettes() {
        rule.setContent {
            WatchdogTheme {
                androidx.compose.foundation.layout.Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    com.ccwatchdog.vehicle.CarModel.entries.chunked(3).forEach { row ->
                        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                            row.forEach { m ->
                                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                    com.ccwatchdog.presentation.components.CarSilhouette(m, active = m == com.ccwatchdog.vehicle.CarModel.PASSAT_CC,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(4.2f), animate = false)
                                    androidx.compose.material3.Text(m.title, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
        save("silhouettes")
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneSettings() = shoot("phone_settings", WindowWidthSizeClass.Compact, Destination.Settings)

    /** Все иконки приборов на одном листе — проверка единого размера и читаемости. */
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun gaugeIcons() {
        val pids = com.ccwatchdog.obd.protocol.Pids.all.keys.sorted()
        rule.setContent {
            WatchdogTheme {
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    pids.forEach { pid ->
                        Box(
                            Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceContainer, androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            androidx.compose.material3.Icon(com.ccwatchdog.presentation.components.GaugeIcons.forPid(pid), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }
        }
        save("gauge_icons")
    }

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesTpDashboard() {
        val now = 100_000L
        val T = com.ccwatchdog.obd.protocol.TpPids
        val gauges = listOf(
            GaugeConf(T.GEARBOX, T.pid(22, 2), GaugeStyle.NUMBER), GaugeConf(T.GEARBOX, T.pid(22, 1), GaugeStyle.NUMBER),
            GaugeConf(T.GEARBOX, T.pid(11, 1), GaugeStyle.BAR),
        )
        val values = mapOf(T.pid(22, 2) to '3'.code.toDouble(), T.pid(22, 1) to 'D'.code.toDouble(), T.pid(11, 1) to 62.0)
        val readings = values.map { (pid, v) -> ReadKey(T.GEARBOX, pid) to Reading(pid, v, now - 200, ReadingStatus.OK, now - 200, null, T.GEARBOX) }.toMap()
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    DashboardPageView(DashPage("g", "Коробка", T.GEARBOX, gauges), LiveState(Discovery(), readings), now) {}
                }
            }
        }
        save("teyes_tp_dashboard")
    }

    /** Экран «Двигатель» из трёх экранов: группы, OBD и щиток на одной странице. */
    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesEngineScreen() {
        val now = 100_000L
        val T = com.ccwatchdog.obd.protocol.TpPids
        val page = com.ccwatchdog.data.DashboardStore.threeScreens()[0]
        val values = mapOf(
            T.pid(115, 1) to 3240.0, T.pid(115, 3) to 1900.0, T.pid(115, 4) to 1870.0, T.pid(114, 4) to 78.0,
            T.pid(20, 1) to 0.0, T.pid(20, 2) to 0.0, T.pid(20, 3) to -1.5, T.pid(20, 4) to 0.0,
            0x05 to 88.0, com.ccwatchdog.obd.protocol.ClusterPids.OIL to 96.0, T.pid(14, 3) to 0.0,
        )
        val readings = page.gauges.associate { g ->
            ReadKey(g.ecu, g.pid) to Reading(g.pid, values.getValue(g.pid), now - 200, ReadingStatus.OK, now - 200, null, g.ecu)
        }
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    DashboardPageView(page, LiveState(Discovery(), readings), now) {}
                }
            }
        }
        save("teyes_engine_screen")
    }

    /** Выбор датчиков: у одного показателя видно, откуда он берётся. */
    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesSensorPicker() {
        val T = com.ccwatchdog.obd.protocol.TpPids
        val C = com.ccwatchdog.obd.protocol.CanPids
        val prefs = rule.activity.getSharedPreferences("shot-picker", android.content.Context.MODE_PRIVATE)
        val store = com.ccwatchdog.data.DashboardStore(prefs)
        val page = store.pages.value[0]
        val keys = listOf(
            ReadKey(T.ENGINE, T.pid(115, 1)), ReadKey("7E8", 0x0C), ReadKey(C.CAN_ECU, C.RPM),
            ReadKey(com.ccwatchdog.obd.protocol.ClusterPids.ECU, com.ccwatchdog.obd.protocol.ClusterPids.OIL),
            ReadKey(C.CAN_ECU, C.OIL),
        )
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(24.dp)) {
                    androidx.compose.foundation.layout.Column { com.ccwatchdog.presentation.screens.SensorList(page, keys, store) }
                }
            }
        }
        save("teyes_sensor_picker")
    }

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesKnockPeaks() {
        val now = 100_000L
        val T = com.ccwatchdog.obd.protocol.TpPids
        val gauges = (1..4).map { GaugeConf(T.ENGINE, T.pid(20, it), GaugeStyle.NUMBER) }
        val readings = (1..4).associate { c -> ReadKey(T.ENGINE, T.pid(20, c)) to Reading(T.pid(20, c), 0.0, now - 200, ReadingStatus.OK, now - 200, null, T.ENGINE) }
        val peaks = mapOf(ReadKey(T.ENGINE, T.pid(20, 2)) to com.ccwatchdog.data.Peak(-3.0, 0.0), ReadKey(T.ENGINE, T.pid(20, 3)) to com.ccwatchdog.data.Peak(-4.5, 0.0))
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    DashboardPageView(DashPage("k", "Откаты", T.ENGINE, gauges), LiveState(Discovery(), readings), now, peaks) {}
                }
            }
        }
        save("teyes_knock_peaks")
    }

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesCanDashboard() {
        val now = 100_000L
        val P = com.ccwatchdog.obd.protocol.CanPids
        val gauges = listOf(
            P.RPM to GaugeStyle.DIAL, P.SPEED to GaugeStyle.DIAL, P.SELECTOR to GaugeStyle.NUMBER,
            P.OIL to GaugeStyle.BAR, P.BOOST to GaugeStyle.TREND, P.DOORS to GaugeStyle.NUMBER,
        ).map { (pid, st) -> GaugeConf(P.CAN_ECU, pid, st) }
        val values = mapOf(P.RPM to 2350.0, P.SPEED to 64.0, P.SELECTOR to 5.0, P.OIL to 95.0, P.BOOST to 1.32, P.DOORS to 0.0)
        val readings = values.map { (pid, v) -> ReadKey(P.CAN_ECU, pid) to Reading(pid, v, now - 200, ReadingStatus.OK, now - 200, null, P.CAN_ECU) }.toMap()
        val history = mapOf(ReadKey(P.CAN_ECU, P.BOOST) to (0 until 40).map { ChartPoint(now - 40_000 + it * 1000L, 1.0 + (it % 9) * 0.08) })
        val live = LiveState(Discovery(), readings, history, polling = true, addressing = null)
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    DashboardPageView(DashPage("c", "Шина CAN", P.CAN_ECU, gauges), live, now) {}
                }
            }
        }
        save("teyes_can_dashboard")
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneDashboard() = shootDashboard("phone_dashboard")

    // Teyes CC3 2K: 2000×1200 px; плотность не подтверждена — берём пессимистичную hdpi (≈833×500 dp).
    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesHome() = shoot("teyes_home", WindowWidthSizeClass.Expanded, Destination.Home)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesHomeIdentified() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<com.ccwatchdog.WatchdogApp>()
        app.vehicle.setVin("WVWZZZ3CZDE567893", "блок 01, группа 81")
        app.vehicle.setGearbox("DSG DQ200 (0AM), 7 ступеней, сухие сцепления")
        shoot("teyes_home_identified", WindowWidthSizeClass.Expanded, Destination.Home)
    }

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesGauges() = shoot("teyes_gauges", WindowWidthSizeClass.Expanded, Destination.Gauges)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesConnection() = shoot("teyes_connection", WindowWidthSizeClass.Expanded, Destination.Connection)

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletDsg() = shoot("tablet_dsg", WindowWidthSizeClass.Expanded, Destination.Dsg)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesCoding() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<com.ccwatchdog.WatchdogApp>()
        app.coding.add(com.ccwatchdog.vag.CodingBackup(0x17, 1_700_000_000_000, listOf(0x01, 0x0C, 0x00, 0x8A, 0x10)))
        shoot("teyes_coding", WindowWidthSizeClass.Expanded, Destination.Coding)
    }

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesSettings() = shoot("teyes_settings", WindowWidthSizeClass.Expanded, Destination.Settings)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesTrips() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<com.ccwatchdog.WatchdogApp>()
        app.refuels.add(com.ccwatchdog.data.Refuel(1_700_000_000_000, 40.0, 60.0, 187_000.0, true))
        app.refuels.add(com.ccwatchdog.data.Refuel(1_700_900_000_000, 45.0, 62.5, 187_600.0, true))
        shoot("teyes_trips", WindowWidthSizeClass.Expanded, Destination.Trips)
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneDiagnostics() = shoot("phone_diagnostics", WindowWidthSizeClass.Compact, Destination.Diagnostics)

    @Test @Config(qualifiers = "w833dp-h500dp-land-hdpi")
    fun teyesDiagnostics() = shoot("teyes_diagnostics", WindowWidthSizeClass.Expanded, Destination.Diagnostics)

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneMileage() {
        val marks = com.ccwatchdog.vag.MileageCheckTest.sampleMarks()
        val r = com.ccwatchdog.vag.MileageReport(1_792_840_000_000, 187_410, "3C8920880M", null, marks, emptyList())
        rule.setContent {
            WatchdogTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                    com.ccwatchdog.presentation.screens.MileageResult(r, 187_405)
                }
            }
        }
        save("phone_mileage")
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneHome() = shoot("phone_home", WindowWidthSizeClass.Compact, Destination.Home)

    @Test @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    fun phoneConnection() = shoot("phone_connection", WindowWidthSizeClass.Compact, Destination.Connection)
}
