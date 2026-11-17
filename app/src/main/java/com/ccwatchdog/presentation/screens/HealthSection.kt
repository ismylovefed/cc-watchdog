package com.ccwatchdog.presentation.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ReportExporter
import com.ccwatchdog.presentation.components.MarkingLine
import com.ccwatchdog.presentation.components.Panel
import com.ccwatchdog.presentation.components.StatusChip
import com.ccwatchdog.presentation.theme.GaugeFont
import com.ccwatchdog.presentation.theme.LocalStatusColors
import com.ccwatchdog.vag.HealthCheck
import com.ccwatchdog.vag.HealthDelta
import com.ccwatchdog.vag.HealthItem
import com.ccwatchdog.vag.HealthReport
import com.ccwatchdog.vag.Verdict
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val healthDate = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())

/** Проверка здоровья: двигатель и коробка по группам TP2.0, только чтение; сравнение с прошлой проверкой. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HealthSection(ready: Boolean, onOpenConnection: () -> Unit, vm: HealthViewModel = viewModel()) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val c = LocalStatusColors.current

    Panel(Modifier.fillMaxWidth()) {
        Text("Проверка здоровья", style = MaterialTheme.typography.titleLarge)
        Text(
            "Мотор заведён и прогрет (ОЖ от ${HealthCheck.MIN_COOLANT.toInt()} °C), холостые, селектор в P. Читаются группы двигателя " +
                "(${HealthCheck.ENGINE_REPEATS} прохода) и коробки, ошибки обоих блоков. Только чтение, около минуты, приборы на это время на паузе. " +
                "Растяжение цепи и пропуски видны по изменению от проверки к проверке — проверяйте раз в 1–2 тыс. км.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                ui.running -> OutlinedButton(onClick = vm::stop, modifier = Modifier.heightIn(min = 56.dp)) { Text("Стоп") }
                ready -> Button(onClick = vm::run, modifier = Modifier.heightIn(min = 56.dp)) { Text("Проверить") }
                else -> OutlinedButton(onClick = onOpenConnection, modifier = Modifier.heightIn(min = 56.dp)) { Text("Подключить адаптер") }
            }
        }
        ui.progress?.let { StatusChip(it, c.unverified, pulse = true) }
        ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.error) }
    }

    ui.shown?.let { r ->
        val prev = vm.previousOf(r)
        val deltas = HealthCheck.compare(r, prev)
        Panel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Проверка ${healthDate.format(Date(r.at))}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (!r.comparable) StatusChip("Не для сравнения", c.unverified)
            }
            MarkingLine(
                listOf(
                    "Обороты" to (r.rpm?.let { "%.0f".format(it) } ?: "—"),
                    "ОЖ" to (r.coolant?.let { "%.0f °C".format(it) } ?: "—"),
                    "Сравнение" to (prev?.let { healthDate.format(Date(it.at)) } ?: "нет"),
                ),
            )
            r.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = c.unverified) }
            for (sys in listOf(HealthCheck.ENGINE, HealthCheck.GEARBOX)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(sys.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                r.items.filter { it.system == sys }.forEach { HealthRow(it, deltas[it.key]) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                "«Не сверено» — формула из открытой таблицы, а подпись поля по VCDS/SSP; на этой машине не сравнивали. " +
                    "Оценка «норма/внимание» — только у сцеплений (Škoda SSP 94), у остального смотрите изменение.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report() ?: return@OutlinedButton
                        runCatching { context.startActivity(ReportExporter.shareIntent(context, name, text, "text/plain", "Отправить проверку")) }
                            .onFailure { Toast.makeText(context, "Нет приложения для отправки", Toast.LENGTH_LONG).show() }
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("Отправить отчёт") }
                OutlinedButton(
                    onClick = {
                        val (name, text) = vm.report() ?: return@OutlinedButton
                        val msg = runCatching { "Сохранено: " + ReportExporter.saveToDownloads(context, name, text) }.getOrElse { "Не удалось сохранить: ${it.message}" }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                ) { Text("В «Загрузки»") }
            }
        }
    }

    if (history.size > 1) {
        Panel(Modifier.fillMaxWidth()) {
            Text("Прошлые проверки", style = MaterialTheme.typography.titleLarge)
            history.forEach { h -> HistoryRow(h, selected = h.at == ui.shown?.at) { vm.show(h) } }
        }
    }
}

@Composable
private fun HealthRow(i: HealthItem, d: HealthDelta?) {
    val c = LocalStatusColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(i.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                listOfNotNull(i.source, i.raw?.let { "[$it]" }, i.note).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (i.value == null && i.raw != null) i.raw else i.display,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = GaugeFont),
                textAlign = TextAlign.End,
            )
            deltaText(i, d)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val (text, color) = when {
                i.verdict == Verdict.OK -> "Норма" to c.ok
                i.verdict == Verdict.ATTENTION -> "Внимание" to c.error
                i.status == SupportStatus.SUPPORTED -> "Сверено" to c.ok
                i.status == SupportStatus.ERROR -> "Не прочиталось" to c.error
                else -> "Не сверено" to c.unverified
            }
            StatusChip(text, color)
        }
    }
}

private fun deltaText(i: HealthItem, d: HealthDelta?): String? = when {
    d == null -> null
    d.diff != null -> if (d.diff == 0.0) "как в прошлый раз" else (if (d.diff > 0) "▲ " else "▼ ") + "%+.${i.decimals}f".format(d.diff)
    d.rawChanged -> "было [${d.previous.raw}]"
    i.value == null && i.raw != null -> "как в прошлый раз"
    else -> null
}

@Composable
private fun HistoryRow(h: HealthReport, selected: Boolean, onClick: () -> Unit) {
    val c = LocalStatusColors.current
    val attention = h.items.count { it.verdict == Verdict.ATTENTION }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            healthDate.format(Date(h.at)),
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        h.item("chain")?.raw?.let { Text("цепь [$it]", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        when {
            !h.comparable -> StatusChip("Не прогрет", c.unverified)
            attention > 0 -> StatusChip("Внимание: $attention", c.error)
            else -> StatusChip("Сравнима", c.ok)
        }
    }
}
