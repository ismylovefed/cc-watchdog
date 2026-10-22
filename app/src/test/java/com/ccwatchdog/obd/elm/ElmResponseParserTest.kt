package com.ccwatchdog.obd.elm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElmResponseParserTest {
    private fun lines(r: AdapterResponse) = (r as AdapterResponse.Lines).lines

    @Test fun plainResponseWithPrompt() =
        assertEquals(listOf("ELM327 v1.5"), lines(ElmResponseParser.parse("ELM327 v1.5\r\r>", "ATI")))

    @Test fun echoIsRemoved() =
        assertEquals(listOf("OK"), lines(ElmResponseParser.parse("ATE0\rOK\r\r>", "ATE0")))

    @Test fun echoWithSpacesAndCaseIsRemoved() =
        assertEquals(listOf("41 00 BE 3F A8 13"), lines(ElmResponseParser.parse("01 00\r41 00 BE 3F A8 13\r\r>", "0100")))

    @Test fun lineEndingsCrLfAndLf() {
        assertEquals(listOf("A", "B"), lines(ElmResponseParser.parse("A\r\nB\r\n>", "X")))
        assertEquals(listOf("A", "B"), lines(ElmResponseParser.parse("A\nB\n>", "X")))
    }

    @Test fun nulBytesAndSearchingAreDropped() =
        assertEquals(listOf("41 00 BE 3F A8 13"), lines(ElmResponseParser.parse("\u0000SEARCHING...\r41 00 BE 3F A8 13\r>", "0100")))

    @Test fun multipleEcuLines() =
        assertEquals(2, lines(ElmResponseParser.parse("41 00 BE 3F A8 13\r41 00 98 18 80 01\r\r>", "0100")).size)

    @Test fun noData() = assertEquals(AdapterResponse.NoData, ElmResponseParser.parse("NO DATA\r\r>", "0100"))

    @Test fun unknownCommand() {
        val r = ElmResponseParser.parse("?\r\r>", "AT@1")
        assertTrue(r is AdapterResponse.Error && r.message.contains("не распознана"))
    }

    @Test fun busErrors() {
        for (raw in listOf("UNABLE TO CONNECT", "CAN ERROR", "BUS INIT: ...ERROR", "ERR94", "STOPPED")) {
            assertTrue(raw, ElmResponseParser.parse("$raw\r\r>", "0100") is AdapterResponse.Error)
        }
    }

    @Test fun nonAsciiGarbageIsDropped() =
        assertEquals(listOf("ELM327 v1.5"), lines(ElmResponseParser.parse("ATZ\rÿ\r\rELM327 v1.5\r\r>", "ATZ")))

    @Test fun emptyResponseIsError() =
        assertTrue(ElmResponseParser.parse("\r\r>", "ATZ") is AdapterResponse.Error)

    @Test fun zeroValueIsNotNoData() {
        // «41 0D 00» — скорость 0 км/ч: это данные, а не их отсутствие.
        assertEquals(listOf("41 0D 00"), lines(ElmResponseParser.parse("41 0D 00\r\r>", "010D")))
    }
}
