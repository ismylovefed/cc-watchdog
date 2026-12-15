package com.ccwatchdog.vehicle

import com.ccwatchdog.data.VehicleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VinDecoderTest {
    /** Тестовый VIN для проверки разбора 2013 Passat CC (Эмден). */
    @Test fun decodesOwnersPassatCc() {
        val i = VinDecoder.decode("WVWZZZ3CZDE000001")!!
        assertEquals("Volkswagen", i.make)
        assertEquals("Passat / Passat CC", i.model)
        assertEquals(2013, i.modelYear)
        assertEquals("Эмден", i.plant)
    }

    @Test fun findsVinInGroupText() {
        assertEquals("WVWZZZ3CZDE000001", VinDecoder.find("WVWZZZ3CZDE000001 VWZCZ00000000 < >"))
        assertNull(VinDecoder.find("v069Q6630AM getriebe DSG"))
        assertNull(VinDecoder.decode("WVWZZZ3CZDE00000O")) // O в VIN не бывает
    }

    /** Ответ ELM на 09 02 (ATH1, CAN 11 бит): первый кадр + 2 продолжения. */
    @Test fun vinFromObdService09() {
        val lines = listOf(
            "7E8 10 14 49 02 01 57 56 57",
            "7E8 21 5A 5A 5A 33 43 5A 44",
            "7E8 22 45 30 30 30 30 30 31",
        )
        val payload = com.ccwatchdog.obd.protocol.IsoTp.assemble(lines).getValue("7E8").first()
        assertEquals("WVWZZZ3CZDE000001", VehicleIdReader.parseVin(payload))
        assertEquals("ECM-EngineControl", VehicleIdReader.parseText(intArrayOf(0x49, 0x0A, 0x01) + "ECM-EngineControl".map { it.code }.toIntArray() + intArrayOf(0, 0, 0)))
    }

    @Test fun gearboxFromDsgText() {
        assertEquals("DSG DQ200 (0AM), 7 ступеней, сухие сцепления", VehicleStore.gearboxFromText("v069Q6630AM__getriebe_DSG_cDQ6"))
    }
}
