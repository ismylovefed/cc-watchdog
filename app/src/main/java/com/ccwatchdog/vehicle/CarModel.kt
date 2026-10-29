package com.ccwatchdog.vehicle

/** Форма задней части кузова — от неё зависит линия крыши и окон. */
enum class Rear { SEDAN, FASTBACK, HATCH, WAGON, SUV }

/**
 * Пропорции кузова сбоку по паспортным размерам (м). Доли — по длине от переднего бампера:
 * [cowl] — основание лобового стекла, [roofStart]/[roofEnd] — плоская часть крыши, [deck] — начало крышки багажника.
 * Высоты — доли полной высоты: [nose] — передний край капота, [belt] — линия окон, [deckH] — крышка багажника.
 */
data class BodySpec(
    val length: Double, val wheelbase: Double, val frontOverhang: Double, val height: Double, val wheel: Double,
    val rear: Rear,
    val cowl: Double, val roofStart: Double, val roofEnd: Double, val deck: Double = 0.82,
    val nose: Double = 0.48, val belt: Double = 0.66, val deckH: Double = 0.68,
)

/**
 * Модели для силуэта на главной: платформы PQ46, PQ35, PQ25 (решение владельца 29.10.2026).
 * Размеры — паспортные (округлённо), силуэт — стилизация, не чертёж. [vinCodes] — 7–8-й знаки VIN;
 * на машине подтверждён только «3C» (Passat CC 2013). «3C» общий для Passat B6/B7 и CC — выбор уточняется вручную.
 */
enum class CarModel(val title: String, val platform: String, val vinCodes: Set<String>, val spec: BodySpec) {
    PASSAT_CC("Volkswagen Passat CC", "PQ46", setOf("3C", "35"),
        BodySpec(4.80, 2.71, 0.93, 1.42, 0.33, Rear.FASTBACK, cowl = 0.30, roofStart = 0.52, roofEnd = 0.64, deckH = 0.64, nose = 0.46)),
    PASSAT_B6("Volkswagen Passat B6/B7 седан", "PQ46", emptySet(),
        BodySpec(4.77, 2.71, 0.93, 1.47, 0.32, Rear.SEDAN, cowl = 0.30, roofStart = 0.47, roofEnd = 0.66, deck = 0.80)),
    PASSAT_VARIANT("Volkswagen Passat B6/B7 Variant", "PQ46", emptySet(),
        BodySpec(4.77, 2.71, 0.93, 1.52, 0.32, Rear.WAGON, cowl = 0.30, roofStart = 0.47, roofEnd = 0.93)),
    GOLF("Volkswagen Golf V/VI", "PQ35", setOf("1K", "5K", "AJ"),
        BodySpec(4.20, 2.58, 0.85, 1.48, 0.32, Rear.HATCH, cowl = 0.29, roofStart = 0.47, roofEnd = 0.79)),
    JETTA("Volkswagen Jetta V/VI", "PQ35", setOf("16"),
        BodySpec(4.56, 2.65, 0.88, 1.45, 0.32, Rear.SEDAN, cowl = 0.30, roofStart = 0.47, roofEnd = 0.67, deck = 0.81)),
    TIGUAN("Volkswagen Tiguan I", "PQ35", setOf("5N"),
        BodySpec(4.43, 2.60, 0.90, 1.69, 0.35, Rear.SUV, cowl = 0.28, roofStart = 0.43, roofEnd = 0.90, nose = 0.55, belt = 0.62)),
    OCTAVIA("Škoda Octavia A5", "PQ35", setOf("1Z"),
        BodySpec(4.57, 2.58, 0.88, 1.46, 0.32, Rear.SEDAN, cowl = 0.30, roofStart = 0.47, roofEnd = 0.69, deck = 0.84, deckH = 0.71)),
    SUPERB("Škoda Superb II", "PQ46", setOf("3T"),
        BodySpec(4.84, 2.76, 0.90, 1.46, 0.33, Rear.SEDAN, cowl = 0.30, roofStart = 0.46, roofEnd = 0.68, deck = 0.83, deckH = 0.70)),
    YETI("Škoda Yeti", "PQ35", setOf("5L"),
        BodySpec(4.22, 2.58, 0.85, 1.69, 0.35, Rear.SUV, cowl = 0.27, roofStart = 0.40, roofEnd = 0.94, nose = 0.56, belt = 0.62)),
    AUDI_A3("Audi A3 8P Sportback", "PQ35", setOf("8P"),
        BodySpec(4.29, 2.58, 0.85, 1.42, 0.32, Rear.HATCH, cowl = 0.30, roofStart = 0.49, roofEnd = 0.80, nose = 0.46)),
    POLO_SEDAN("Volkswagen Polo Sedan", "PQ25", setOf("61", "6R"),
        BodySpec(4.39, 2.55, 0.80, 1.47, 0.31, Rear.SEDAN, cowl = 0.30, roofStart = 0.46, roofEnd = 0.66, deck = 0.80, deckH = 0.70)),
    RAPID("Škoda Rapid", "PQ25", setOf("NH"),
        BodySpec(4.48, 2.60, 0.80, 1.46, 0.31, Rear.FASTBACK, cowl = 0.30, roofStart = 0.47, roofEnd = 0.63, deckH = 0.68)),
    ;

    companion object {
        /** Предположение по VIN (7–8-й знаки); null — код неизвестен, выбирать вручную. */
        fun fromVin(vin: String?): CarModel? {
            val v = vin?.trim()?.uppercase() ?: return null
            if (!VinDecoder.isVin(v)) return null
            val code = v.substring(6, 8)
            return entries.firstOrNull { code in it.vinCodes }
        }
    }
}
