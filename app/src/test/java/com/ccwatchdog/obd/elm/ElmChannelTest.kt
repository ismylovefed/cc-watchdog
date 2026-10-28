package com.ccwatchdog.obd.elm

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.fake.FakeReply
import com.ccwatchdog.obd.fake.FakeTransport
import com.ccwatchdog.obd.fake.reply
import com.ccwatchdog.obd.transport.AdapterDevice
import com.ccwatchdog.obd.transport.TransportKind
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElmChannelTest {
    private val device = AdapterDevice("OBDII", "00:11:22:33:44:55", TransportKind.CLASSIC_SPP)

    private suspend fun TestScope.open(responder: (String) -> FakeReply): Pair<FakeTransport, ElmChannel> {
        val t = FakeTransport(responder = responder)
        t.connect(device)
        val ch = ElmChannel(t, ExchangeLog(clock = { 0L }))
        ch.attach(backgroundScope)
        return t to ch
    }

    @Test fun normalResponse() = runTest {
        val (_, ch) = open { reply("ELM327 v1.5\r\r>") }
        assertEquals(listOf("ELM327 v1.5"), (ch.execute("ATI", 1000) as AdapterResponse.Lines).lines)
    }

    @Test fun partialChunksAreAssembled() = runTest {
        val (_, ch) = open { reply("41 00 BE", " 3F A8 13\r", "\r>") }
        assertEquals(listOf("41 00 BE 3F A8 13"), (ch.execute("0100", 1000) as AdapterResponse.Lines).lines)
    }

    /** Подтверждение TP2.0 без ожидания: пробел прерывает ATST, кадр блока, успевший прийти, остаётся. */
    @Test fun interruptingCommandStopsWaitAndKeepsFrames() = runTest {
        val (t, ch) = open { cmd -> if (cmd == " ") reply("300 A3\rSTOPPED\r\r>") else FakeReply.Silent }
        assertEquals(listOf("300 A3"), (ch.executeInterrupting("B41", 1000) as AdapterResponse.Lines).lines)
        assertEquals(listOf("B41", " "), t.written)
    }

    @Test fun silenceGivesTimeout() = runTest {
        val (_, ch) = open { FakeReply.Silent }
        assertEquals(AdapterResponse.Timeout(""), ch.execute("ATZ", 1000))
    }

    @Test fun invalidDataWithoutPromptGivesTimeoutWithPartial() = runTest {
        val (_, ch) = open { reply("\u0001GARBAGE") }
        assertEquals(AdapterResponse.Timeout("\u0001GARBAGE"), ch.execute("ATI", 500))
    }

    @Test fun retriesOnlyOnTimeoutAndLimited() = runTest {
        var n = 0
        val (t, ch) = open { n++; if (n < 3) FakeReply.Silent else reply("OK\r>") }
        assertTrue(ch.execute("ATE0", 500, retries = 1) is AdapterResponse.Timeout)
        assertEquals(2, t.written.size)
        assertTrue(ch.execute("ATE0", 500, retries = 1) is AdapterResponse.Lines)
    }

    @Test fun noRetryOnNoData() = runTest {
        val (t, ch) = open { reply("NO DATA\r>") }
        assertEquals(AdapterResponse.NoData, ch.execute("0105", 500, retries = 3))
        assertEquals(1, t.written.size)
    }

    @Test fun disconnectDuringRead() = runTest {
        val (_, ch) = open { FakeReply.DropAfter("41 0") }
        assertTrue(ch.execute("0100", 1000) is AdapterResponse.Disconnected)
        // Новые запросы после разрыва сразу отклоняются.
        assertTrue(ch.execute("ATI", 1000) is AdapterResponse.Disconnected)
    }

    @Test fun lateDataFromTimedOutCommandIsDiscarded() = runTest {
        val (t, ch) = open { cmd -> if (cmd == "0100") FakeReply.Silent else reply("ELM327 v1.5\r>") }
        assertTrue(ch.execute("0100", 500) is AdapterResponse.Timeout)
        t.push("41 00 BE 3F A8 13\r>")
        runCurrent()
        assertEquals(listOf("ELM327 v1.5"), (ch.execute("ATI", 500) as AdapterResponse.Lines).lines)
    }

    /** Ответ пришёл после нашего тайм-аута (адаптер ждал дольше) — не должен достаться следующей команде. */
    @Test fun lateAnswerAfterTimeoutIsResynced() = runTest {
        val (t, ch) = open { cmd -> if (cmd == "22F187") FakeReply.Silent else reply("OK\r>") }
        launch {
            kotlinx.coroutines.delay(1_500)
            t.push("NO DATA\r\r>")
        }
        assertTrue(ch.execute("22F187", 1_000) is AdapterResponse.Timeout)
        assertEquals(listOf("OK"), (ch.execute("ATFCSM0", 1_000) as AdapterResponse.Lines).lines)
    }

    @Test fun concurrentCommandsAreSerialized() = runTest {
        val (t, ch) = open { cmd -> reply("R-$cmd\r", ">") }
        val a = async { ch.execute("A", 1000) }
        val b = async { ch.execute("B", 1000) }
        assertEquals(listOf("R-A"), (a.await() as AdapterResponse.Lines).lines)
        assertEquals(listOf("R-B"), (b.await() as AdapterResponse.Lines).lines)
        assertEquals(listOf("A", "B"), t.written)
    }

    @Test fun cancelledCommandReleasesQueue() = runTest {
        val (_, ch) = open { cmd -> if (cmd == "SLOW") FakeReply.Silent else reply("OK\r>") }
        val job = launch { ch.execute("SLOW", 60_000) }
        runCurrent()
        job.cancel()
        assertTrue(ch.execute("ATI", 500) is AdapterResponse.Lines)
    }
}
