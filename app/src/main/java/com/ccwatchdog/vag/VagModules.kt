package com.ccwatchdog.vag

/**
 * Блок VAG: адрес (номер блока), имя, CAN-идентификаторы UDS.
 * ИСТОЧНИК идентификаторов — общедоступные таблицы сообщества (не документация VW).
 * Таблица — только гипотеза: каждый адрес подтверждается или опровергается сканированием,
 * результат хранится в реестре возможностей. Согласовано с пользователем 2026-10-22.
 */
data class VagModule(
    val address: Int,
    val name: String,
    val udsRequest: Int,
    val udsResponse: Int,
    /** ABS, подушки — критические системы: только чтение, никаких записей (ТЗ §9). */
    val critical: Boolean = false,
) {
    val label: String get() = "%02X %s".format(address, name)
}

object VagModules {
    val ALL = listOf(
        VagModule(0x01, "Двигатель", 0x7E0, 0x7E8),
        VagModule(0x02, "Коробка передач", 0x7E1, 0x7E9),
        VagModule(0x03, "ABS/ESP", 0x713, 0x77D, critical = true),
        VagModule(0x08, "Климат", 0x746, 0x7B0),
        VagModule(0x09, "Центральная электроника", 0x70E, 0x778),
        VagModule(0x15, "Подушки безопасности", 0x715, 0x77F, critical = true),
        VagModule(0x17, "Комбинация приборов", 0x714, 0x77E),
        VagModule(0x19, "Шлюз (диагностический интерфейс)", 0x710, 0x77A),
    )
}
