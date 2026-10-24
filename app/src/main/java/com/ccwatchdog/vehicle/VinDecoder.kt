package com.ccwatchdog.vehicle

/**
 * Расшифровка VIN (ISO 3779) — только то, что надёжно: производитель (WMI), модельный год (10-й знак),
 * для VW/Audi/Škoda/SEAT — код модели (7–8-й знаки) и завод (11-й знак) по известным значениям.
 * Двигатель и коробка в европейском VIN группы VW не кодируются — берутся из блоков.
 */
object VinDecoder {
    data class Info(
        val vin: String,
        val make: String?,
        val model: String?,
        val modelYear: Int?,
        val plant: String?,
    )

    private val VALID = Regex("^[A-HJ-NPR-Z0-9]{17}$")

    fun isVin(s: String) = VALID.matches(s)

    /** Первый VIN в тексте (например, поле группы 81 двигателя «WVWZZZ3CZDE000001 VWZCZ…»). */
    fun find(text: String): String? = Regex("[A-HJ-NPR-Z0-9]{17}").findAll(text.uppercase()).map { it.value }.firstOrNull(::isVin)

    private val MAKES = mapOf(
        "WVW" to "Volkswagen", "WV1" to "Volkswagen (коммерческие)", "WV2" to "Volkswagen (автобусы)", "WVG" to "Volkswagen (внедорожники)",
        "WAU" to "Audi", "TMB" to "Škoda", "VSS" to "SEAT", "XW8" to "Volkswagen (Калуга)",
    )

    /** Код модели VW (7–8-й знаки). Подтверждено на этой машине: «3C» — Passat CC 2013. */
    private val VW_MODELS = mapOf(
        "3C" to "Passat / Passat CC",
        "1K" to "Golf V/Jetta", "5K" to "Golf VI", "AU" to "Golf VII", "6R" to "Polo V", "5N" to "Tiguan", "7P" to "Touareg",
    )

    private val VW_PLANTS = mapOf('E' to "Эмден", 'W' to "Вольфсбург", 'M' to "Пуэбла")

    /** 10-й знак: цикл 30 лет; для машин после 2009 берём 2010–2039. */
    fun modelYear(c: Char): Int? {
        val order = "ABCDEFGHJKLMNPRSTVWXY123456789"
        val i = order.indexOf(c)
        return if (i < 0) null else 2010 + i
    }

    fun decode(vin: String): Info? {
        val v = vin.trim().uppercase()
        if (!isVin(v)) return null
        val wmi = v.substring(0, 3)
        val vw = wmi.startsWith("WV") || wmi == "XW8"
        return Info(
            vin = v,
            make = MAKES[wmi],
            model = if (vw) VW_MODELS[v.substring(6, 8)] else null,
            modelYear = modelYear(v[9]),
            plant = if (vw) VW_PLANTS[v[10]] else null,
        )
    }
}
