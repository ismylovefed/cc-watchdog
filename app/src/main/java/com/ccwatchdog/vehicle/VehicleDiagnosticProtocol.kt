package com.ccwatchdog.vehicle

import com.ccwatchdog.domain.SupportStatus

/** Доступные операции с автомобилем. Стандартный OBD-II — этап 2, VAG — этап 5. */
interface VehicleDiagnosticProtocol {
    suspend fun availableOperations(): Map<String, SupportStatus>
}
