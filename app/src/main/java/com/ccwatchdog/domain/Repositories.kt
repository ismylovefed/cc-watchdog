package com.ccwatchdog.domain

import kotlinx.coroutines.flow.Flow

/** Фактически проверенные возможности адаптера и блоков. Реализация — этап 5. */
interface CapabilityRepository {
    fun observe(): Flow<List<CapabilityRecord>>
    suspend fun record(capability: CapabilityRecord)
}

data class CapabilityRecord(
    val id: String,
    val target: String,
    val status: SupportStatus,
    val evidence: String,
    val checkedAtMillis: Long,
)

/** Хранение и чтение измерений. Реализация — этап 3. */
interface TelemetryRepository

/** Блоки, ошибки, диагностические отчёты. Реализация — этап 4. */
interface DiagnosticRepository

/** Чтение/запись параметров только через проверенные реализации. Реализация — этап 6. */
interface CodingRepository
