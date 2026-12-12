package com.ccwatchdog.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.presentation.screens.ClutchRecord
import com.ccwatchdog.vag.CodingBackup
import com.ccwatchdog.vag.CodingStore
import com.ccwatchdog.vag.DsgOilCalibration
import com.ccwatchdog.vag.HealthCheck
import com.ccwatchdog.vag.HealthReport
import com.ccwatchdog.vehicle.CarModel
import com.ccwatchdog.vehicle.ObdVehicleId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VehicleIsolationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun vehicleStoreIsolatesCarsAndMigratesLegacy() {
        val prefs = ctx.getSharedPreferences("veh_test_1", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("vin", "WVWZZZ3CZDE123456")
            .putString("vin_source", "OBD 09 02")
            .putString("gearbox", "DSG DQ200 (0AM), 7 ступеней, сухие сцепления")
            .putString("body_model", CarModel.PASSAT_CC.name)
            .commit()

        val store = VehicleStore(prefs, clock = { 100L })
        assertEquals("WVWZZZ3CZDE123456", store.activeCarId.value)
        assertTrue(store.isLegacyCar("WVWZZZ3CZDE123456"))

        // Подключился Passat B7 — коробка и модель от CC не переносятся.
        val b7Id = store.apply(ObdVehicleId("WVWZZZ3CZBE999999", mapOf("7E8" to "CALB7"), mapOf("7E8" to "ECM")))
        assertEquals("WVWZZZ3CZBE999999", b7Id)
        assertNull(store.info.value.gearbox)
        assertFalse(store.isLegacyCar(b7Id))
        store.chooseModel(CarModel.PASSAT_B6)

        // Подключилась неопознанная машина — профиль пустой, не подставляет данные CC или B7.
        val unk = store.apply(ObdVehicleId(null, emptyMap(), emptyMap()))
        assertEquals(VehicleStore.UNIDENTIFIED, unk)
        assertNull(store.info.value.vin)
        assertNull(store.info.value.gearbox)

        // Возврат к CC — его коробка и модель сохранены.
        store.selectCar("WVWZZZ3CZDE123456")
        assertEquals("DSG DQ200 (0AM), 7 ступеней, сухие сцепления", store.info.value.gearbox)
        assertEquals(CarModel.PASSAT_CC, store.info.value.model)
    }

    @Test fun dsgOilStoreSeparatesCalibrationsPerCar() {
        val saved = DsgOilCalibration.current
        try {
            val prefs = ctx.getSharedPreferences("oil_test_1", Context.MODE_PRIVATE)
            val ccVin = "WVWZZZ3CZDE123456"
            val b7Vin = "WVWZZZ3CZBE999999"
            val store = DsgOilStore(prefs, ExchangeLog(clock = { 0L }), isLegacyCar = { it == ccVin }, initialCarId = ccVin)

            // Для CC сохраняется SEED со сдвигом +23.1.
            assertEquals(DsgOilCalibration.Kind.OFFSET, DsgOilCalibration.current.kind)

            // Переключаемся на B7 — формула табличная, сдвига CC нет.
            store.setActiveCar(b7Vin)
            assertEquals(DsgOilCalibration.Kind.TABLE, DsgOilCalibration.current.kind)

            // Точка холодного пуска от B7 остаётся только в B7, а неопознанная машина игнорируется.
            assertFalse(store.add(DsgOilCalibration.Point(5_000_000_000L, -100, 10.0, "неизвестно"), VehicleStore.UNIDENTIFIED))
            assertTrue(store.add(DsgOilCalibration.Point(5_000_000_000L, -100, 10.0, "B7"), b7Vin))
            assertEquals(1, store.points.value.size)

            store.setActiveCar(ccVin)
            assertEquals(1, store.points.value.size) // только SEED CC
            assertEquals(-0.5, DsgOilCalibration.current.of(-236), 1e-9)
        } finally {
            DsgOilCalibration.current = saved
        }
    }

    @Test fun healthCheckPreviousForNeverCrossesCarId() {
        fun rep(at: Long, car: String?) = HealthReport(at, 750.0, 90.0, 0, 0, emptyList(), emptyList(), carId = car)
        val b7 = rep(2000L, "B7")
        val cc1 = rep(1000L, "CC")
        val cc2 = rep(3000L, "CC")
        assertNull(HealthCheck.previousFor(b7, listOf(cc1)))
        assertEquals(cc1, HealthCheck.previousFor(cc2, listOf(b7, cc1)))
    }

    @Test fun codingAndClutchRoundTripKeepCarId() {
        val prefs = ctx.getSharedPreferences("coding_test_1", Context.MODE_PRIVATE)
        val store = CodingStore(prefs)
        store.add(CodingBackup(0x09, 100L, listOf(1, 2), carId = "CC", partNumber = "3AA937087R"))
        store.add(CodingBackup(0x09, 200L, listOf(3, 4), carId = "B7", partNumber = "3AA937087H"))
        assertEquals(listOf(listOf(1, 2)), store.forCar { it == "CC" }.map { it.bytes })
        assertEquals(listOf(listOf(3, 4)), store.forCar { it == "B7" }.map { it.bytes })

        val clutch = listOf(ClutchRecord(100L, 4.5, 2.0, 7.1, 9.8, carId = "CC"))
        assertEquals(clutch, ClutchRecord.fromJson(ClutchRecord.toJson(clutch)))
    }
}
