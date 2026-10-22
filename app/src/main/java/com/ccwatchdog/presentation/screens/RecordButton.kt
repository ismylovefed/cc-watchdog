package com.ccwatchdog.presentation.screens

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.presentation.theme.LocalStatusColors
import kotlinx.coroutines.delay

/** Старт/стоп записи. Запись начинается только при живой связи с ЭБУ. */
@Composable
fun RecordButton(modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext as WatchdogApp
    val rec by app.recorder.state.collectAsStateWithLifecycle()
    val session by app.session.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rec.active) {
        while (rec.active) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    if (rec.active) {
        val sec = ((now - (rec.startedAtMillis ?: now)) / 1000).coerceAtLeast(0)
        Button(
            onClick = { app.recorder.stop() },
            colors = ButtonDefaults.buttonColors(containerColor = LocalStatusColors.current.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = modifier.heightIn(min = 56.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Stop, contentDescription = null)
                Text("Стоп · %d:%02d · %d изм.".format(sec / 60, sec % 60, rec.written), modifier = Modifier.padding(start = 8.dp))
            }
        }
    } else {
        OutlinedButton(
            onClick = { app.recorder.start() },
            enabled = session.phase == Phase.READY,
            modifier = modifier.heightIn(min = 56.dp),
        ) {
            Icon(Icons.Filled.FiberManualRecord, contentDescription = null, tint = LocalStatusColors.current.error)
            Text("Запись", modifier = Modifier.padding(start = 8.dp))
        }
    }
}
