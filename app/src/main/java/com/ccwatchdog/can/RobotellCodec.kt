package com.ccwatchdog.can

/** Кадр CAN с шины. [id] — 11 или 29 бит ([extended]). */
data class CanFrame(val id: Int, val extended: Boolean, val data: IntArray, val atMillis: Long) {
    val idHex: String get() = if (extended) "%08X".format(id) else "%03X".format(id)
    val dataHex: String get() = data.joinToString(" ") { "%02X".format(it) }

    override fun equals(other: Any?) =
        other is CanFrame && id == other.id && extended == other.extended && data.contentEquals(other.data) && atMillis == other.atMillis

    override fun hashCode() = 31 * id + data.contentHashCode()
}

/**
 * Протокол последовательного порта адаптера Robotell USB-CAN (описан в открытом проекте python-can):
 * пакет `AA AA <17 байт с экранированием> 55 55`; экран-байт `A5` ставится перед AA/55/A5.
 * 17 байт: ID (4, little-endian), данные (8), DLC, канал (FF — конфигурация), формат (1 — 29 бит),
 * тип (1 — remote), контрольная сумма = сумма байт 0–15 mod 256.
 * Здесь — только разбор входящих кадров. Отправка и настройка адаптера не реализуются (пассивный режим).
 */
class RobotellDecoder(private val clock: () -> Long = System::currentTimeMillis) {
    private val body = ArrayList<Int>(20)
    private var state = State.HUNT
    private var prev = -1
    var badChecksum = 0
        private set

    private enum class State { HUNT, BODY, ESCAPE }

    /** Подаёт байты из порта; возвращает собранные кадры данных (конфигурационные и битые — отбрасываются). */
    fun feed(bytes: ByteArray, count: Int = bytes.size): List<CanFrame> {
        val out = mutableListOf<CanFrame>()
        for (i in 0 until count) {
            val b = bytes[i].toInt() and 0xFF
            when (state) {
                State.HUNT -> {
                    if (prev == 0xAA && b == 0xAA) {
                        body.clear()
                        state = State.BODY
                        prev = -1
                        continue
                    }
                }
                State.ESCAPE -> {
                    body += b
                    state = State.BODY
                    prev = -1
                    continue
                }
                State.BODY -> when {
                    b == 0xA5 -> {
                        state = State.ESCAPE
                        continue
                    }
                    b == 0x55 && prev == 0x55 -> {
                        // Хвост 55 55: последний 55 уже лёг в тело — убираем его.
                        body.removeAt(body.lastIndex)
                        packet()?.let { out += it }
                        state = State.HUNT
                        prev = -1
                        continue
                    }
                    else -> {
                        body += b
                        if (body.size > 40) state = State.HUNT // мусор — ищем новый заголовок
                    }
                }
            }
            prev = b
        }
        return out
    }

    private fun packet(): CanFrame? {
        if (body.size != 17) return null
        val sum = (0 until 16).sumOf { body[it] } and 0xFF
        if (sum != body[16]) {
            badChecksum++
            return null
        }
        if (body[13] == 0xFF) return null // конфигурационный ответ адаптера
        if (body[15] == 1) return null // remote-кадр — данных нет
        val id = body[0] or (body[1] shl 8) or (body[2] shl 16) or (body[3] shl 24)
        val dlc = body[12].coerceIn(0, 8)
        return CanFrame(id, body[14] == 1, IntArray(dlc) { body[4 + it] }, clock())
    }

    companion object {
        /** Упаковка кадра — только для тестов разбора (приложение в адаптер ничего не пишет). */
        fun encodeForTest(id: Int, data: IntArray, extended: Boolean = false, channel: Int = 0): ByteArray {
            val raw = IntArray(17)
            for (i in 0..3) raw[i] = (id shr (8 * i)) and 0xFF
            data.forEachIndexed { i, v -> raw[4 + i] = v }
            raw[12] = data.size
            raw[13] = channel
            raw[14] = if (extended) 1 else 0
            raw[15] = 0
            raw[16] = (0 until 16).sumOf { raw[it] } and 0xFF
            val out = mutableListOf(0xAA, 0xAA)
            raw.forEach { if (it == 0xAA || it == 0x55 || it == 0xA5) out += 0xA5; out += it }
            out += listOf(0x55, 0x55)
            return ByteArray(out.size) { out[it].toByte() }
        }
    }
}
