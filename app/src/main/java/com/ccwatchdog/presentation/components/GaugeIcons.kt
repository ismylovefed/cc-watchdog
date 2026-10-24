package com.ccwatchdog.presentation.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.ccwatchdog.obd.protocol.CanPids
import com.ccwatchdog.obd.protocol.TpPids

/**
 * Иконки приборов: одна сетка 24×24, линия 1.8, скруглённые концы — все одного размера и веса.
 * Цвет задаётся tint'ом.
 */
object GaugeIcons {
    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }

    /** Точка — отрезок нулевой длины с круглым концом. */
    private fun PathBuilder.dot(x: Float, y: Float) {
        moveTo(x, y)
        lineTo(x, y + 0.01f)
    }

    /** Термометр: колба внизу в точке ([cx], [bottom] − 3). */
    private fun PathBuilder.thermometer(cx: Float, top: Float, bottom: Float) {
        moveTo(cx - 1.75f, bottom - 5.6f)
        verticalLineTo(top + 1.75f)
        arcToRelative(1.75f, 1.75f, 0f, false, true, 3.5f, 0f)
        verticalLineTo(bottom - 5.6f)
        arcToRelative(3.2f, 3.2f, 0f, true, true, -3.5f, 0f)
        close()
        moveTo(cx, bottom - 3.2f)
        verticalLineTo(top + 5f)
    }

    private fun PathBuilder.dialArc() {
        moveTo(4.6f, 18.4f)
        arcTo(9.2f, 9.2f, 0f, true, true, 19.4f, 18.4f)
    }

    val Speed = icon("speed") {
        dialArc()
        moveTo(12f, 13f); lineTo(16.2f, 8.6f)
        circle(12f, 13f, 1.2f)
        dot(12f, 6.2f); dot(6.6f, 10.4f); dot(17.4f, 10.4f)
    }

    val Rpm = icon("rpm") {
        dialArc()
        moveTo(12f, 13f); lineTo(7.8f, 9.2f)
        circle(12f, 13f, 1.2f)
        // красная зона
        moveTo(17.6f, 9.6f); lineTo(19.4f, 8.6f)
        moveTo(18.6f, 12.6f); lineTo(20.6f, 12.4f)
        dot(12f, 6.2f)
    }

    val Coolant = icon("coolant") {
        thermometer(12f, 2.5f, 18f)
        moveTo(2.5f, 21f)
        quadToRelative(1.6f, -1.6f, 3.2f, 0f); quadToRelative(1.6f, 1.6f, 3.2f, 0f)
        quadToRelative(1.6f, -1.6f, 3.2f, 0f); quadToRelative(1.6f, 1.6f, 3.2f, 0f)
        quadToRelative(1.6f, -1.6f, 3.2f, 0f); quadToRelative(1.6f, 1.6f, 3.2f, 0f)
        moveTo(3f, 15.5f); quadToRelative(1.25f, -1.3f, 2.5f, 0f); quadToRelative(1.25f, 1.3f, 2.5f, 0f)
        moveTo(16f, 15.5f); quadToRelative(1.25f, -1.3f, 2.5f, 0f); quadToRelative(1.25f, 1.3f, 2.5f, 0f)
    }

    val Oil = icon("oil") {
        // маслёнка
        moveTo(3f, 11f); horizontalLineTo(13f); lineTo(20.5f, 8f); lineTo(15f, 16.5f); horizontalLineTo(4.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f); close()
        moveTo(7.5f, 11f); verticalLineTo(8.5f)
        moveTo(5.5f, 8.5f); horizontalLineTo(9.5f)
        moveTo(3f, 12.5f); horizontalLineTo(1.8f)
        // капля
        moveTo(20.5f, 12.5f)
        curveToRelative(-0.9f, 1.2f, -1.4f, 2f, -1.4f, 2.6f)
        arcToRelative(1.4f, 1.4f, 0f, false, false, 2.8f, 0f)
        curveToRelative(0f, -0.6f, -0.5f, -1.4f, -1.4f, -2.6f)
        close()
    }

    val Boost = icon("boost") {
        // улитка турбины
        moveTo(11f, 13f)
        arcTo(1.5f, 1.5f, 0f, false, true, 14f, 13f)
        arcTo(3f, 3f, 0f, false, true, 8f, 13f)
        arcTo(4.5f, 4.5f, 0f, false, true, 17f, 13f)
        arcTo(6f, 6f, 0f, false, true, 5f, 13f)
        moveTo(12.5f, 8.5f); horizontalLineTo(21f); verticalLineTo(13f); horizontalLineTo(17f)
    }

    val Battery = icon("battery") {
        moveTo(4.5f, 7f); horizontalLineTo(19.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f); verticalLineTo(18f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, 1.5f); horizontalLineTo(4.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, -1.5f, -1.5f); verticalLineTo(8.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); close()
        moveTo(6.5f, 7f); verticalLineTo(4.5f); horizontalLineTo(9.5f); verticalLineTo(7f)
        moveTo(14.5f, 7f); verticalLineTo(4.5f); horizontalLineTo(17.5f); verticalLineTo(7f)
        moveTo(6.5f, 13.2f); horizontalLineTo(10f); moveTo(8.25f, 11.45f); verticalLineTo(14.95f)
        moveTo(14f, 13.2f); horizontalLineTo(17.5f)
    }

    val Outside = icon("outside") {
        thermometer(7.5f, 2.5f, 21f)
        // снежинка
        moveTo(17f, 4f); verticalLineTo(12f)
        moveTo(13.5f, 6f); lineTo(20.5f, 10f)
        moveTo(13.5f, 10f); lineTo(20.5f, 6f)
        moveTo(14f, 17f); horizontalLineTo(21f)
        moveTo(14f, 20.5f); horizontalLineTo(19f)
    }

    val IntakeAir = icon("intake_air") {
        thermometer(6.5f, 2.5f, 21f)
        moveTo(12.5f, 9f); horizontalLineTo(18.5f)
        arcToRelative(2f, 2f, 0f, true, false, -2f, -2f)
        moveTo(12.5f, 13f); horizontalLineTo(21f)
        moveTo(12.5f, 17f); horizontalLineTo(18f)
        arcToRelative(2f, 2f, 0f, true, true, -2f, 2f)
    }

    val Airflow = icon("airflow") {
        moveTo(3f, 8f); horizontalLineTo(15f)
        arcToRelative(2.5f, 2.5f, 0f, true, false, -2.5f, -2.5f)
        moveTo(3f, 12f); horizontalLineTo(19f)
        arcToRelative(2.5f, 2.5f, 0f, true, true, -2.5f, 2.5f)
        moveTo(3f, 16f); horizontalLineTo(10f)
        arcToRelative(2.5f, 2.5f, 0f, true, true, -2.5f, 2.5f)
    }

    val Engine = icon("engine") {
        moveTo(4f, 9f); horizontalLineTo(7f); verticalLineTo(7f); horizontalLineTo(13f); verticalLineTo(9f); horizontalLineTo(15f)
        lineTo(17f, 11f); horizontalLineTo(19f); verticalLineTo(9.5f); horizontalLineTo(21.5f); verticalLineTo(16.5f)
        horizontalLineTo(19f); verticalLineTo(15f); horizontalLineTo(17f); lineTo(15f, 17f); horizontalLineTo(6f); lineTo(4f, 15f); close()
        moveTo(8f, 4.5f); horizontalLineTo(12f); moveTo(10f, 4.5f); verticalLineTo(7f)
        moveTo(2f, 10.5f); verticalLineTo(14.5f); moveTo(2f, 12.5f); horizontalLineTo(4f)
    }

    val Throttle = icon("throttle") {
        circle(12f, 12f, 8.5f)
        moveTo(7f, 17f); lineTo(17f, 7f)
        circle(12f, 12f, 1.2f)
    }

    val Pedal = icon("pedal") {
        // наклонная площадка педали на рычаге
        moveTo(9.5f, 3f); horizontalLineTo(18f); lineTo(15f, 14f); horizontalLineTo(6.5f); close()
        moveTo(9.6f, 6.6f); horizontalLineTo(15.8f); moveTo(8.6f, 10.2f); horizontalLineTo(14.8f)
        moveTo(10.5f, 14f); lineTo(12.5f, 19.5f)
        moveTo(5f, 20.5f); horizontalLineTo(19f)
    }

    val Selector = icon("selector") {
        moveTo(6f, 6f); verticalLineTo(18f)
        moveTo(12f, 6f); verticalLineTo(18f)
        moveTo(18f, 6f); verticalLineTo(12f); horizontalLineTo(6f)
        circle(6f, 4.5f, 1.5f); circle(12f, 4.5f, 1.5f); circle(18f, 4.5f, 1.5f)
        circle(6f, 19.5f, 1.5f); circle(12f, 19.5f, 1.5f)
    }

    val Brake = icon("brake") {
        circle(12f, 12f, 6.2f)
        moveTo(4.6f, 6.6f); arcToRelative(8.5f, 8.5f, 0f, false, false, 0f, 10.8f)
        moveTo(19.4f, 6.6f); arcToRelative(8.5f, 8.5f, 0f, false, true, 0f, 10.8f)
        moveTo(12f, 8.6f); verticalLineTo(12.6f)
        dot(12f, 15.3f)
    }

    val Fuel = icon("fuel") {
        moveTo(5.5f, 3f); horizontalLineTo(11.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f); verticalLineTo(21f)
        horizontalLineTo(4f); verticalLineTo(4.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, -1.5f); close()
        moveTo(2.5f, 21f); horizontalLineTo(14.5f)
        moveTo(6.5f, 6f); horizontalLineTo(10.5f); verticalLineTo(10f); horizontalLineTo(6.5f); close()
        moveTo(13f, 12f); horizontalLineTo(14.5f)
        arcToRelative(1.5f, 1.5f, 0f, false, true, 1.5f, 1.5f); verticalLineTo(17f)
        arcToRelative(1.5f, 1.5f, 0f, false, false, 3f, 0f); verticalLineTo(8.5f); lineTo(16.5f, 6f)
    }

    val Road = icon("road") {
        moveTo(8f, 3f); lineTo(4.5f, 21f)
        moveTo(16f, 3f); lineTo(19.5f, 21f)
        moveTo(12f, 4.5f); verticalLineTo(7f)
        moveTo(12f, 10.75f); verticalLineTo(13.25f)
        moveTo(12f, 17f); verticalLineTo(19.5f)
    }

    val Door = icon("door") {
        moveTo(5f, 20f); verticalLineTo(9.5f); lineTo(10.5f, 4f); horizontalLineTo(18f)
        arcToRelative(1f, 1f, 0f, false, true, 1f, 1f); verticalLineTo(19f)
        arcToRelative(1f, 1f, 0f, false, true, -1f, 1f); close()
        moveTo(7.5f, 10.5f); lineTo(11.5f, 6.5f); horizontalLineTo(16.5f); verticalLineTo(10.5f); close()
        moveTo(13.5f, 13.5f); horizontalLineTo(16f)
    }

    val Steering = icon("steering") {
        circle(12f, 12f, 9f)
        circle(12f, 12f, 2.4f)
        moveTo(3.2f, 11f); lineTo(9.6f, 11.6f)
        moveTo(20.8f, 11f); lineTo(14.4f, 11.6f)
        moveTo(12f, 14.4f); verticalLineTo(21f)
    }

    val Spark = icon("spark") {
        moveTo(13.5f, 2.5f); lineTo(5f, 13.5f); horizontalLineTo(11f); lineTo(10.5f, 21.5f); lineTo(19f, 10.5f); horizontalLineTo(13f); close()
    }

    val Trim = icon("trim") {
        moveTo(4.5f, 7f); horizontalLineTo(10.5f); moveTo(7.5f, 4f); verticalLineTo(10f)
        moveTo(13.5f, 17f); horizontalLineTo(19.5f)
        moveTo(18f, 5f); lineTo(6f, 19f)
    }

    val Pressure = icon("pressure") {
        circle(12f, 12f, 9f)
        moveTo(12f, 12f); lineTo(15.5f, 8.5f)
        dot(12f, 6f); dot(6f, 12f); dot(18f, 12f); dot(7.8f, 7.8f)
        moveTo(9f, 16.5f); horizontalLineTo(15f)
    }

    val Lambda = icon("lambda") {
        moveTo(6f, 4f); curveTo(9f, 4f, 10f, 5.5f, 11.5f, 9.5f); lineTo(15.5f, 20f); horizontalLineTo(18.5f)
        moveTo(11.5f, 9.5f); lineTo(6f, 20f)
    }

    val Catalyst = icon("catalyst") {
        moveTo(5f, 7f); horizontalLineTo(19f)
        arcToRelative(2f, 2f, 0f, false, true, 2f, 2f); verticalLineTo(15f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, 2f); horizontalLineTo(5f)
        arcToRelative(2f, 2f, 0f, false, true, -2f, -2f); verticalLineTo(9f)
        arcToRelative(2f, 2f, 0f, false, true, 2f, -2f); close()
        moveTo(1f, 12f); horizontalLineTo(3f); moveTo(21f, 12f); horizontalLineTo(23f)
        moveTo(8f, 7f); verticalLineTo(17f); moveTo(12f, 7f); verticalLineTo(17f); moveTo(16f, 7f); verticalLineTo(17f)
    }

    val Clock = icon("clock") {
        circle(12f, 12f, 9f)
        moveTo(12f, 7f); verticalLineTo(12f); lineTo(15.5f, 14f)
    }

    val Loop = icon("loop") {
        moveTo(19.5f, 12f)
        arcTo(7.5f, 7.5f, 0f, true, true, 17.3f, 6.7f)
        moveTo(17.5f, 2.8f); verticalLineTo(6.9f); horizontalLineTo(13.4f)
    }

    /** Иконка для параметра; неизвестный — циферблат. */
    fun forPid(pid: Int): ImageVector = TpPids.group(pid)?.let { forGroup(it, TpPids.field(pid)) } ?: forObdOrCan(pid)

    /** Поля групп TP2.0 (см. [TpPids]). */
    private fun forGroup(group: Int, field: Int): ImageVector = when (group) {
        22 -> Selector
        11 -> Oil
        26 -> Selector
        20 -> Spark
        115 -> if (field == 1) Rpm else Boost
        3 -> if (field == 2) Airflow else Spark
        else -> Speed
    }

    private fun forObdOrCan(pid: Int): ImageVector = when (pid) {
        0x0C, CanPids.RPM -> Rpm
        0x0D, CanPids.SPEED -> Speed
        0x05, CanPids.COOLANT -> Coolant
        0x5C, CanPids.OIL -> Oil
        CanPids.BOOST -> Boost
        0x42, CanPids.VOLTAGE -> Battery
        0x46, CanPids.OUTSIDE -> Outside
        0x0F -> IntakeAir
        0x10 -> Airflow
        0x04, 0x43 -> Engine
        0x11, 0x45, 0x47, 0x4C -> Throttle
        0x49, 0x4A -> Pedal
        CanPids.SELECTOR -> Selector
        CanPids.BRAKE -> Brake
        0x2F, CanPids.FUEL -> Fuel
        0x21, 0x31, CanPids.ODOMETER -> Road
        CanPids.DOORS -> Door
        CanPids.STEERING -> Steering
        0x0E -> Spark
        0x06, 0x07 -> Trim
        0x0B, 0x33 -> Pressure
        0x14, 0x15, 0x24, 0x34, 0x44 -> Lambda
        0x3C -> Catalyst
        0x1F -> Clock
        0x03 -> Loop
        else -> Speed
    }
}
