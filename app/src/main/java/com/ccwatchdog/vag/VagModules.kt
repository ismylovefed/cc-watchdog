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
    /** ABS, подушки — критические системы: никаких записей (ТЗ §9); стирание ошибок — кроме подушек (29.10.2026). */
    val critical: Boolean = false,
) {
    val label: String get() = "%02X %s".format(address, name)
}

object VagModules {
    /** Нет известного CAN-адреса UDS: блок опрашивается только по TP2.0 (логический адрес = номер блока). */
    const val NO_UDS = 0

    /**
     * Блоки PQ46 (Passat CC) по адресам VAG-COM. Первые восемь — с 22.10.2026; остальные добавлены 27.10.2026
     * с согласия владельца читать ошибки всех блоков (только чтение). Какие из них стоят в машине — покажет скан.
     */
    val ALL = listOf(
        VagModule(0x01, "Двигатель", 0x7E0, 0x7E8),
        VagModule(0x02, "Коробка передач", 0x7E1, 0x7E9),
        VagModule(0x03, "ABS/ESP", 0x713, 0x77D, critical = true),
        VagModule(0x06, "Сиденье пассажира", NO_UDS, NO_UDS),
        VagModule(0x08, "Климат", 0x746, 0x7B0),
        VagModule(0x09, "Центральная электроника", 0x70E, 0x778),
        VagModule(0x10, "Помощь при парковке", NO_UDS, NO_UDS),
        VagModule(0x13, "Адаптивный круиз-контроль", NO_UDS, NO_UDS),
        VagModule(0x14, "Демпферы (DCC)", NO_UDS, NO_UDS),
        VagModule(0x15, "Подушки безопасности", 0x715, 0x77F, critical = true),
        VagModule(0x16, "Электроника рулевой колонки", NO_UDS, NO_UDS),
        VagModule(0x17, "Комбинация приборов", 0x714, 0x77E),
        VagModule(0x19, "Шлюз (диагностический интерфейс)", 0x710, 0x77A),
        VagModule(0x22, "Полный привод", NO_UDS, NO_UDS),
        VagModule(0x25, "Иммобилайзер", NO_UDS, NO_UDS),
        VagModule(0x36, "Сиденье водителя", NO_UDS, NO_UDS),
        VagModule(0x37, "Навигация", NO_UDS, NO_UDS),
        VagModule(0x3C, "Контроль смены полосы", NO_UDS, NO_UDS),
        VagModule(0x42, "Дверь водителя", NO_UDS, NO_UDS),
        VagModule(0x44, "Усилитель руля", NO_UDS, NO_UDS, critical = true),
        VagModule(0x46, "Центральный блок комфорта", NO_UDS, NO_UDS),
        VagModule(0x47, "Аудиосистема", NO_UDS, NO_UDS),
        VagModule(0x52, "Дверь пассажира", NO_UDS, NO_UDS),
        VagModule(0x53, "Стояночный тормоз", NO_UDS, NO_UDS, critical = true),
        VagModule(0x55, "Корректор фар", NO_UDS, NO_UDS),
        VagModule(0x56, "Радио", NO_UDS, NO_UDS),
        VagModule(0x5C, "Удержание полосы", NO_UDS, NO_UDS),
        VagModule(0x5F, "Информационная электроника", NO_UDS, NO_UDS),
        VagModule(0x62, "Задняя левая дверь", NO_UDS, NO_UDS),
        VagModule(0x65, "Давление в шинах", NO_UDS, NO_UDS),
        VagModule(0x69, "Прицеп", NO_UDS, NO_UDS),
        VagModule(0x6C, "Камера заднего вида", NO_UDS, NO_UDS),
        VagModule(0x72, "Задняя правая дверь", NO_UDS, NO_UDS),
        VagModule(0x76, "Парктроник", NO_UDS, NO_UDS),
        VagModule(0x77, "Телефон", NO_UDS, NO_UDS),
    )
}
