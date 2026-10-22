package com.ccwatchdog.domain

/** Точка временного ряда: [value] == null — измерения нет (разрыв линии). */
data class ChartPoint(val t: Long, val value: Double?)
