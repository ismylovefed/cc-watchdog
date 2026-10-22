package com.ccwatchdog.obd.transport

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Транспорт к адаптеру. UI и use cases не знают, SPP это или BLE. */
interface ObdTransport {
    val state: StateFlow<TransportState>
    suspend fun connect(device: AdapterDevice)
    suspend fun disconnect()
    suspend fun write(bytes: ByteArray)
    fun incoming(): Flow<ByteArray>
}

/** Тип транспорта VIECAR пока не подтверждён (ТЗ §19.2). Определяется по типу сопряжённого устройства. */
enum class TransportKind { CLASSIC_SPP, BLE, DUAL, UNKNOWN }

data class AdapterDevice(
    val name: String?,
    val address: String,
    val kind: TransportKind,
)

sealed interface TransportState {
    data object Disconnected : TransportState
    data object Connecting : TransportState
    data class Connected(val device: AdapterDevice) : TransportState
    data class Failed(val reason: String, val atMillis: Long) : TransportState
}
