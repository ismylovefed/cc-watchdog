package com.ccwatchdog.vehicle

import com.ccwatchdog.data.VehicleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VinDecoderTest {
    /** VIN владельца — из группы 81 двигателя (24.10.2026). */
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

    @Test fun gearboxFromDsgText() {
        assertEquals("DSG DQ200 (0AM), 7 ступеней, сухие сцепления", VehicleStore.gearboxFromText("v069Q6630AM__getriebe_DSG_cDQ6"))
    }
}
