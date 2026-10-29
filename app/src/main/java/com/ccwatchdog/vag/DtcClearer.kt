package com.ccwatchdog.vag

import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.elm.AdapterProtocol
import com.ccwatchdog.obd.elm.AdapterResponse
import com.ccwatchdog.obd.protocol.Mode01Parser
import com.ccwatchdog.obd.protocol.Pids

/** Ответ блока на стирание ошибок (UDS 14 / KWP 14). */
sealed interface DtcClearAnswer {
    /** Положительный ответ 54. */
    data object Ok : DtcClearAnswer
    data class Negative(val code: Int) : DtcClearAnswer
    data class NoAnswer(val reason: String) : DtcClearAnswer
}

sealed interface ClearOutcome {
    /** Команда стирания в блок не отправлялась. */
    data class NotSent(val reason: String) : ClearOutcome
    /**
     * Стирание отправлено. [before]/[after] — записи в формате [StoredDtc] («код|статус», «K:номер|статус»);
     * [after] = null — перечитать не удалось, состояние неизвестно.
     */
    data class Done(
        val protocol: String,
        val request: String,
        val before: List<String>,
        val answer: DtcClearAnswer,
        val after: List<String>?,
        val trace: List<String>,
    ) : ClearOutcome
    data object Disconnected : ClearOutcome
}

/**
 * Стирание ошибок одного блока VAG (согласие владельца 29.10.2026: все блоки списка, кроме подушек 15).
 * Порядок (ТЗ §13): обороты = 0 (OBD 01 0C) → чтение ошибок «до» → одна команда стирания → перечитывание.
 * Нет оборотов, двигатель работает, ошибки «до» не прочитаны или их нет — стирание не отправляется.
 * UDS: `14 FF FF FF` без смены сессии; TP2.0: KWP `14 FF 00` ([Tp20GroupReader.clearDtcs]).
 * Адаптации, кодирование и обучение не затрагиваются.
 */
class DtcClearer(
    private val proto: AdapterProtocol,
    private val log: ExchangeLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** [uds] — блок отвечал по UDS при сканировании (08, 17), иначе TP2.0. */
    suspend fun clear(m: VagModule, uds: Boolean): ClearOutcome {
        if (!allowed(m.address)) return ClearOutcome.NotSent("стирание ошибок блока %02X не разрешено".format(m.address))
        val rpm = try { engineRpm() } catch (e: Tp20GroupReader.Disconnected) { return ClearOutcome.Disconnected }
            ?: return ClearOutcome.NotSent("обороты не прочитаны (OBD 01 0C) — включите зажигание")
        if (rpm > 0) return ClearOutcome.NotSent("двигатель работает (%.0f об/мин) — заглушите, зажигание оставьте включённым".format(rpm))
        log.info("СТИРАНИЕ ОШИБОК ${m.label} (${if (uds) "UDS" else "TP2.0"}) по подтверждению пользователя")
        return if (uds && m.udsRequest != VagModules.NO_UDS) clearUds(m) else clearTp20(m)
    }

    private suspend fun engineRpm(): Double? {
        proto.send("ATH1", 2000, 1)
        val r = proto.send("010C", 2000, 0)
        if (r is AdapterResponse.Disconnected) throw Tp20GroupReader.Disconnected()
        val lines = (r as? AdapterResponse.Lines)?.lines ?: return null
        val f = Mode01Parser.parse(lines, 0x0C).let { fs -> fs.firstOrNull { it.ecu == "7E8" } ?: fs.firstOrNull() } ?: return null
        return Pids.decode(Pids.all.getValue(0x0C), f.data)
    }

    private suspend fun clearUds(m: VagModule): ClearOutcome {
        val c = UdsClient(proto)
        try {
            if (!c.open(m)) return ClearOutcome.NotSent("адаптер не принял команды адресации UDS")
            val (r0, before) = c.readDtcs()
            when (r0) {
                UdsResult.Disconnected -> return ClearOutcome.Disconnected
                is UdsResult.Negative -> return ClearOutcome.NotSent("ошибки до стирания не прочитаны: ${UdsClient.nrcText(r0.nrc)}")
                is UdsResult.NoAnswer -> return ClearOutcome.NotSent("ошибки до стирания не прочитаны: ${r0.reason}")
                is UdsResult.Ok -> if (before.isEmpty()) return ClearOutcome.NotSent("ошибок нет — стирать нечего")
            }
            val answer = when (val r = c.clearDtcs()) {
                is UdsResult.Ok -> DtcClearAnswer.Ok
                is UdsResult.Negative -> DtcClearAnswer.Negative(r.nrc)
                is UdsResult.NoAnswer -> DtcClearAnswer.NoAnswer(r.reason)
                UdsResult.Disconnected -> DtcClearAnswer.NoAnswer("связь с адаптером потеряна")
            }
            val (r1, after) = c.readDtcs()
            return ClearOutcome.Done(
                "UDS", UDS_REQUEST, StoredDtc.entries(before, null), answer,
                if (r1 is UdsResult.Ok) StoredDtc.entries(after, null) else null, emptyList(),
            )
        } finally {
            c.close()
        }
    }

    private suspend fun clearTp20(m: VagModule): ClearOutcome {
        val reader = Tp20GroupReader(proto, log, clock)
        var before: List<KwpDtc> = emptyList()
        var answer: DtcClearAnswer? = null
        // Результат сеанса — причина, по которой стирание не отправлено (null — отправлено).
        val res = reader.session(m.address) { s ->
            when (val b = s.readDtcs()) {
                is KwpDtcRead.Ok -> if (b.codes.isEmpty()) "ошибок нет — стирать нечего" else {
                    before = b.codes
                    answer = s.clearDtcs()
                    null
                }
                is KwpDtcRead.Negative -> "ошибки до стирания не прочитаны: отказ %02X".format(b.code)
                is KwpDtcRead.Failed -> "ошибки до стирания не прочитаны: ${b.reason}"
            }
        }
        val ans = answer ?: return when {
            res.exceptionOrNull() is Tp20GroupReader.Disconnected -> ClearOutcome.Disconnected
            res.isFailure -> ClearOutcome.NotSent("канал TP2.0 не открылся: ${res.exceptionOrNull()?.message}")
            else -> ClearOutcome.NotSent(res.getOrNull() ?: "стирание не отправлено")
        }
        // Перечитывание — в новом канале: после стирания блок мог закрыть канал или ответ мог прийти не целиком.
        val again = Tp20GroupReader(proto, log, clock)
        val after = again.session(m.address) { it.readDtcs() }.getOrNull()
        return ClearOutcome.Done(
            "TP2.0", KWP_REQUEST, StoredDtc.entries(null, before), ans,
            (after as? KwpDtcRead.Ok)?.let { StoredDtc.entries(null, it.codes) },
            reader.trace + again.trace,
        )
    }

    companion object {
        /** Подушки безопасности — стирание исключено (решение владельца 29.10.2026). */
        val EXCLUDED = setOf(0x15)

        const val UDS_REQUEST = "UDS 14 FF FF FF"
        const val KWP_REQUEST = "KWP 14 FF 00"

        fun allowed(address: Int) = address !in EXCLUDED && VagModules.ALL.any { it.address == address }

        fun answerText(a: DtcClearAnswer) = when (a) {
            DtcClearAnswer.Ok -> "блок подтвердил стирание"
            is DtcClearAnswer.Negative -> "блок отказал: " + UdsClient.nrcText(a.code)
            is DtcClearAnswer.NoAnswer -> "нет подтверждения: ${a.reason}"
        }
    }
}
