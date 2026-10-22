package com.ccwatchdog.obd.elm

/** Обмен командами с ELM-совместимым адаптером. */
interface AdapterProtocol {
    /** Только безопасные команды идентификации; без записи и сброса ошибок. */
    suspend fun initialize(onStep: (InitStep) -> Unit = {}): InitReport
    suspend fun send(command: String, timeoutMs: Long, retries: Int = 0): AdapterResponse
}

sealed interface AdapterResponse {
    data class Lines(val lines: List<String>, val raw: String) : AdapterResponse
    data object NoData : AdapterResponse
    /** Нет prompt '>' за отведённое время. [partial] — что успело прийти. */
    data class Timeout(val partial: String) : AdapterResponse
    data class Error(val message: String, val raw: String?) : AdapterResponse
    /** Соединения нет или оно разорвано во время обмена. */
    data class Disconnected(val partial: String?) : AdapterResponse
}

data class InitStep(val command: String, val purpose: String, val response: AdapterResponse)

data class InitReport(
    val steps: List<InitStep>,
    /** Адаптер ответил на сброс/идентификацию. */
    val adapterResponds: Boolean,
    val adapterId: String?,
    val voltage: String?,
    /** Безопасная тест-команда (ATI) дала осмысленный ответ. */
    val testCommandOk: Boolean,
    val protocol: String?,
    /** ЭБУ ответил на 0100. */
    val ecuResponds: Boolean,
)
