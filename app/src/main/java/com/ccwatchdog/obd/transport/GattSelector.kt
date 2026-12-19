package com.ccwatchdog.obd.transport

import java.util.Locale

/** Описание GATT-характеристики без Android-зависимостей (для выбора и тестов). */
data class GattCharInfo(val uuid: String, val properties: Int)

data class GattServiceInfo(val uuid: String, val characteristics: List<GattCharInfo>)

data class GattChoice(val service: String, val notify: String, val write: String)

/**
 * Выбор характеристик «последовательного порта» BLE-адаптера.
 * Профиль VIECAR не документирован — используем только чтение структуры GATT (discoverServices),
 * без записи в неизвестные характеристики. Пара: одна характеристика с NOTIFY/INDICATE
 * и одна с WRITE/WRITE_NO_RESPONSE в одном сервисе (может быть одна и та же).
 * Сначала проверяются распространённые UART-подобные сервисы, затем любые нестандартные.
 */
object GattSelector {
    // Значения BluetoothGattCharacteristic.PROPERTY_*
    const val PROP_WRITE_NO_RESPONSE = 0x04
    const val PROP_WRITE = 0x08
    const val PROP_NOTIFY = 0x10
    const val PROP_INDICATE = 0x20

    const val DEFAULT_CHUNK = 20
    const val MAX_CHUNK = 244
    const val PREFERRED_MTU = 247

    /** Для BLE-UART предпочтительна запись без ATT-ответа (меньше задержка на один интервал BLE); поток регулируется prompt '>' адаптера. */
    fun preferNoResponse(properties: Int): Boolean = properties and PROP_WRITE_NO_RESPONSE != 0

    /** Полезный размер ATT-пакета записи/уведомления по согласованному MTU (3 байта — заголовок ATT). */
    fun chunkForMtu(mtu: Int, success: Boolean): Int =
        if (success && mtu > 23) (mtu - 3).coerceIn(DEFAULT_CHUNK, MAX_CHUNK) else DEFAULT_CHUNK

    /** Распространённые сервисы BLE-UART у OBD-адаптеров. Порядок = приоритет. */
    val PREFERRED_SERVICES = listOf(
        "0000fff0-0000-1000-8000-00805f9b34fb",
        "0000ffe0-0000-1000-8000-00805f9b34fb",
        "000018f0-0000-1000-8000-00805f9b34fb",
        "6e400001-b5a3-f393-e0a9-e50e24dcca9e", // Nordic UART
    )

    /** Стандартные сервисы Bluetooth SIG (GAP, GATT, Device Information, Battery) — не порт. */
    private val STANDARD = setOf(
        "00001800-0000-1000-8000-00805f9b34fb",
        "00001801-0000-1000-8000-00805f9b34fb",
        "0000180a-0000-1000-8000-00805f9b34fb",
        "0000180f-0000-1000-8000-00805f9b34fb",
    )

    fun choose(services: List<GattServiceInfo>): GattChoice? {
        val norm = services.map { s -> s.copy(uuid = s.uuid.lowercase(Locale.US)) }
        val ordered = PREFERRED_SERVICES.mapNotNull { p -> norm.firstOrNull { it.uuid == p } } +
            norm.filter { it.uuid !in PREFERRED_SERVICES && it.uuid !in STANDARD }
        for (s in ordered) pick(s)?.let { return it }
        return null
    }

    private fun pick(s: GattServiceInfo): GattChoice? {
        val notify = s.characteristics.firstOrNull { it.properties and (PROP_NOTIFY or PROP_INDICATE) != 0 } ?: return null
        // Предпочитаем отдельную характеристику записи; иначе ту же (как FFE1).
        val write = s.characteristics.firstOrNull { it.uuid != notify.uuid && it.properties and (PROP_WRITE or PROP_WRITE_NO_RESPONSE) != 0 }
            ?: notify.takeIf { it.properties and (PROP_WRITE or PROP_WRITE_NO_RESPONSE) != 0 }
            ?: return null
        return GattChoice(s.uuid, notify.uuid.lowercase(Locale.US), write.uuid.lowercase(Locale.US))
    }

    fun describe(services: List<GattServiceInfo>): String = services.joinToString("; ") { s ->
        s.uuid + " [" + s.characteristics.joinToString(", ") { "${it.uuid.take(8)}:${propsText(it.properties)}" } + "]"
    }

    private fun propsText(p: Int) = buildList {
        if (p and 0x02 != 0) add("R")
        if (p and PROP_WRITE_NO_RESPONSE != 0) add("Wnr")
        if (p and PROP_WRITE != 0) add("W")
        if (p and PROP_NOTIFY != 0) add("N")
        if (p and PROP_INDICATE != 0) add("I")
    }.joinToString("")
}
