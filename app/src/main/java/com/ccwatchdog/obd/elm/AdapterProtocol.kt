package com.ccwatchdog.obd.elm

/** Обмен командами с ELM-совместимым адаптером. Реализация — этап 1. */
interface AdapterProtocol {
    /** Только безопасные команды идентификации; без записи и сброса ошибок. */
    suspend fun initialize(): AdapterResponse
    suspend fun send(command: String, timeoutMs: Long): AdapterResponse
}

sealed interface AdapterResponse {
    data class Lines(val lines: List<String>, val raw: String) : AdapterResponse
    data object NoData : AdapterResponse
    data object Timeout : AdapterResponse
    data class Error(val message: String, val raw: String?) : AdapterResponse
}
