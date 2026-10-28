package com.ccwatchdog.obd.elm

/**
 * Безопасная инициализация ELM327-совместимого адаптера.
 * Все команды — только настройка/идентификация адаптера и чтение Mode 01 PID 00.
 * Никаких команд записи, сброса ошибок (Mode 04) или активации исполнительных механизмов.
 */
class ElmAdapterProtocol(private val channel: ElmChannel) : AdapterProtocol {

    private data class Cmd(val command: String, val purpose: String, val timeoutMs: Long, val retries: Int = 1)

    companion object {
        /** ATZ — сброс адаптера (только адаптер, не автомобиль); ответ: строка версии. */
        private val RESET = Cmd("ATZ", "сброс адаптера и версия", 4000)
        /** Настройка формата обмена. Ошибка не фатальна — парсер терпит echo и переводы строк. */
        private val SETUP = listOf(
            Cmd("ATE0", "выключить echo", 2000),
            Cmd("ATL0", "выключить перевод строки", 2000),
            Cmd("ATH0", "выключить заголовки", 2000),
        )
        /** ATI — безопасная тест-команда: идентификация чипа. */
        private val IDENTIFY = Cmd("ATI", "идентификация (тест-команда)", 2000)
        /** AT@1 — описание устройства; у клонов часто отсутствует. */
        private val DESCRIBE = Cmd("AT@1", "описание устройства", 2000, retries = 0)
        /** ATRV — напряжение бортсети по входу адаптера. */
        private val VOLTAGE = Cmd("ATRV", "напряжение", 2000)
        /** ATSP0 — автоматический выбор протокола OBD. */
        private val AUTO_PROTOCOL = Cmd("ATSP0", "автовыбор протокола", 2000)
        /** 0100 — стандартный запрос поддерживаемых PID 01–20: только чтение, запускает поиск протокола. */
        private val ECU_PROBE = Cmd("0100", "запрос к ЭБУ (поддерживаемые PID 01–20)", 15000, retries = 0)
        /** ATDP / ATDPN — какой протокол выбран после поиска. */
        private val PROTOCOL = Cmd("ATDP", "протокол автомобиля", 2000)
        private val PROTOCOL_NUM = Cmd("ATDPN", "номер протокола", 2000)
    }

    override suspend fun send(command: String, timeoutMs: Long, retries: Int): AdapterResponse =
        channel.execute(command, timeoutMs, retries)

    override suspend fun sendNoWait(command: String, timeoutMs: Long): AdapterResponse =
        channel.executeInterrupting(command, timeoutMs)

    override suspend fun initialize(onStep: (InitStep) -> Unit): InitReport {
        val steps = mutableListOf<InitStep>()
        suspend fun run(c: Cmd): AdapterResponse {
            val r = channel.execute(c.command, c.timeoutMs, c.retries)
            InitStep(c.command, c.purpose, r).also { steps += it; onStep(it) }
            return r
        }

        val reset = run(RESET)
        if (reset.isConnectionLost()) return report(steps, false, null, null, false, null, false)
        SETUP.forEach { if (run(it).isConnectionLost()) return report(steps, reset is AdapterResponse.Lines, null, null, false, null, false) }

        val ati = run(IDENTIFY)
        val adapterResponds = reset is AdapterResponse.Lines || ati is AdapterResponse.Lines
        val adapterId = (ati as? AdapterResponse.Lines)?.lines?.joinToString(" ")
            ?: (reset as? AdapterResponse.Lines)?.lines?.lastOrNull()
        val testOk = ati is AdapterResponse.Lines
        if (!adapterResponds) return report(steps, false, null, null, false, null, false)

        run(DESCRIBE)
        val voltage = (run(VOLTAGE) as? AdapterResponse.Lines)?.lines?.firstOrNull()
        run(AUTO_PROTOCOL)

        val probe = run(ECU_PROBE)
        val ecuOk = probe is AdapterResponse.Lines && probe.lines.any { it.replace(" ", "").uppercase().contains("4100") }
        val protocol = if (ecuOk) {
            val dp = (run(PROTOCOL) as? AdapterResponse.Lines)?.lines?.firstOrNull()
            val dpn = (run(PROTOCOL_NUM) as? AdapterResponse.Lines)?.lines?.firstOrNull()
            listOfNotNull(dp, dpn?.let { "($it)" }).joinToString(" ").ifEmpty { null }
        } else null

        return report(steps, true, adapterId, voltage, testOk, protocol, ecuOk)
    }

    private fun report(
        steps: List<InitStep>, responds: Boolean, id: String?, voltage: String?,
        testOk: Boolean, protocol: String?, ecu: Boolean,
    ) = InitReport(steps.toList(), responds, id, voltage, testOk, protocol, ecu)

    private fun AdapterResponse.isConnectionLost() = this is AdapterResponse.Disconnected
}
