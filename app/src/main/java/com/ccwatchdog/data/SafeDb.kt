package com.ccwatchdog.data

import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

/** Ошибка чтения базы не должна ронять экран: поток просто перестаёт обновляться, ошибка — в системный лог. */
fun <T> Flow<T>.safeDb(): Flow<T> = catch { Log.w("CCWatchdog", "ошибка чтения базы", it) }
