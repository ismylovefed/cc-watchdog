package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.data.safeDb
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CapabilityEntity
import com.ccwatchdog.data.OperationLog
import com.ccwatchdog.data.VagModuleEntity
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.vag.ClearOutcome
import com.ccwatchdog.vag.DtcClearAnswer
import com.ccwatchdog.vag.DtcClearer
import com.ccwatchdog.vag.ModuleScan
import com.ccwatchdog.vag.ModuleScanner
import com.ccwatchdog.vag.StoredDtc
import com.ccwatchdog.vag.VagModule
import com.ccwatchdog.vag.VagModules
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// TP2.0 через VIECAR работает с рецептом ELM (протокол B, сверено 24.10.2026) — по умолчанию включено.
data class VagUi(
    val scanning: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    val readDtc: Boolean = true,
    val tp20: Boolean = true,
    /** Адрес блока, у которого сейчас стираются ошибки. */
    val clearing: Int? = null,
    /** Итог последнего стирания по блокам — показывается на карточке. */
    val clearNotes: Map<Int, String> = emptyMap(),
    /** Исследование DID щитка (блок 17, UDS 22): идёт, прогресс, последний отчёт. */
    val probing: Boolean = false,
    val probeProgress: String? = null,
    val probeRange: String = "%04X–%04X".format(com.ccwatchdog.vag.DidProbe.DEFAULT_FROM, com.ccwatchdog.vag.DidProbe.DEFAULT_TO),
    val probeReport: com.ccwatchdog.vag.DidProbeReport? = null,
    val probeError: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class VagViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val dao = wa.database.vag()

    val modules: StateFlow<List<VagModuleEntity>> = wa.vehicle.activeCarId
        .flatMapLatest { carId -> dao.observeModules(carId).safeDb() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val capabilities: StateFlow<List<CapabilityEntity>> = wa.vehicle.activeCarId
        .flatMapLatest { carId -> dao.observeCapabilities(carId).safeDb() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _ui = MutableStateFlow(VagUi())
    val ui: StateFlow<VagUi> = _ui

    fun setReadDtc(v: Boolean) { _ui.value = _ui.value.copy(readDtc = v) }
    fun setTp20(v: Boolean) { _ui.value = _ui.value.copy(tp20 = v) }

    /** Обход согласованного списка блоков. Только чтение; опрос приборов на это время приостановлен. */
    fun scan() {
        if (_ui.value.scanning || wa.session.state.value.phase != Phase.READY) return
        val opts = _ui.value
        val carId = wa.vehicle.activeCarId.value
        viewModelScope.launch {
            _ui.value = opts.copy(scanning = true, progress = "подготовка…", error = null)
            val rep = wa.liveData.exclusive { proto ->
                ModuleScanner(proto, wa.exchangeLog).scan(VagModules.ALL, opts.readDtc, opts.tp20) { m, stage ->
                    _ui.value = _ui.value.copy(progress = "${m.label}: $stage")
                }
            }
            if (rep == null) {
                _ui.value = _ui.value.copy(scanning = false, progress = null, error = "нет связи с адаптером")
                return@launch
            }
            rep.results.forEach { save(carId, it) }
            saveAdapterCapabilities(carId, rep.results, opts.tp20)
            rep.monitor?.let { ev ->
                dao.upsertCapability(
                    CapabilityEntity(
                        "adapter.tp20_monitor", "Прослушивание шины после открытия TP2.0 (ATMA)",
                        if (ev.contains("ЕСТЬ кадры")) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name, ev, System.currentTimeMillis(), carId,
                    ),
                )
            }
            rep.rawCan?.let { (ok, ev) ->
                dao.upsertCapability(
                    CapabilityEntity(
                        "adapter.raw_can", "VIECAR: сырые кадры CAN (ATCAF0), самопроверка 02 01 00",
                        if (ok) SupportStatus.SUPPORTED.name else SupportStatus.UNSUPPORTED.name, ev, System.currentTimeMillis(), carId,
                    ),
                )
            }
            _ui.value = _ui.value.copy(
                scanning = false,
                progress = null,
                error = if (rep.disconnected) "связь потеряна во время сканирования — результаты неполные" else null,
            )
        }
    }

    fun setProbeRange(text: String) { _ui.value = _ui.value.copy(probeRange = text) }

    private var probeJob: kotlinx.coroutines.Job? = null

    /**
     * Исследование DID щитка (17): перебор `22 xxxx` в заданном диапазоне, только чтение (согласие владельца
     * 07.11.2026). Цель — найти температуру масла (датчик G266 на щитке). Опрос приборов на это время приостановлен.
     */
    fun probeDids() {
        val u = _ui.value
        if (u.probing || u.scanning || wa.session.state.value.phase != Phase.READY) return
        val range = com.ccwatchdog.vag.DidProbe.parseRange(u.probeRange)
        if (range == null) {
            _ui.value = u.copy(probeError = "диапазон — два шестнадцатеричных числа, например 2000–2FFF")
            return
        }
        val module = VagModules.ALL.first { it.address == 0x17 }
        probeJob = viewModelScope.launch {
            _ui.value = _ui.value.copy(probing = true, probeProgress = "открытие…", probeError = null)
            val rep = wa.liveData.exclusive { proto ->
                com.ccwatchdog.vag.DidProbe(proto, wa.exchangeLog).probe(module, range.first, range.second) { did, hits ->
                    _ui.value = _ui.value.copy(probeProgress = "DID %04X из %04X · ответили %d".format(did, range.second, hits))
                }
            }
            _ui.value = _ui.value.copy(
                probing = false, probeProgress = null, probeReport = rep ?: _ui.value.probeReport,
                probeError = when {
                    rep == null -> "нет связи с адаптером"
                    rep.disconnected -> "связь потеряна — список неполный"
                    rep.asked == 0 -> "адаптер не принял настройки UDS"
                    else -> null
                },
            )
        }
    }

    fun stopProbe() { probeJob?.cancel() }

    fun probeReportText(): Pair<String, String>? = _ui.value.probeReport?.let {
        "ccwatchdog-did17-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(it.startedAt)) + ".txt" to com.ccwatchdog.vag.DidProbe.report(it)
    }

    /**
     * Стирание ошибок блока — вызывается только из диалога с явным подтверждением. Без повторов.
     * Ошибки «до» и «после» — в журнал операций (ТЗ §15), карточка блока — по перечитанным.
     */
    fun clearDtcs(address: Int) {
        val s = _ui.value
        if (s.scanning || s.clearing != null || wa.session.state.value.phase != Phase.READY) return
        val m = VagModules.ALL.firstOrNull { it.address == address } ?: return
        val entity = modules.value.firstOrNull { it.address == address } ?: return
        if (!DtcClearer.allowed(address)) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(clearing = address, error = null)
            val out = wa.liveData.exclusive { proto -> DtcClearer(proto, wa.exchangeLog).clear(m, uds = entity.protocol == "UDS") }
            val note = when (out) {
                null, ClearOutcome.Disconnected -> "связь потеряна — стёрто ли, неизвестно; перечитайте ошибки сканированием"
                is ClearOutcome.NotSent -> "не стирали: ${out.reason}"
                is ClearOutcome.Done -> {
                    saveClear(wa.vehicle.activeCarId.value, m, entity, out)
                    DtcClearer.answerText(out.answer) + ". " + when {
                        out.after == null -> "Перечитать не удалось — состояние неизвестно."
                        out.after.isEmpty() -> "После перечитывания ошибок нет."
                        else -> "После перечитывания осталось ${out.after.size}: " + out.after.joinToString(", ") { StoredDtc.parse(address, it).code } +
                            " — неисправность есть сейчас."
                    }
                }
            }
            wa.exchangeLog.info("стирание ошибок ${m.label}: $note")
            _ui.value = _ui.value.copy(clearing = null, clearNotes = _ui.value.clearNotes + (address to note))
        }
    }

    private suspend fun saveClear(carId: String, m: VagModule, entity: VagModuleEntity, out: ClearOutcome.Done) {
        val now = System.currentTimeMillis()
        fun codes(l: List<String>?) = l?.let { it.joinToString(" ") { e -> StoredDtc.parse(m.address, e).code }.ifEmpty { "нет" } } ?: "перечитать не удалось"
        wa.database.diagnostics().insertOperation(
            OperationLog(
                timestamp = now,
                ecu = "${m.label} (${out.protocol})",
                operation = "Стирание ошибок (${out.request})",
                before = codes(out.before),
                after = codes(out.after),
                result = DtcClearer.answerText(out.answer),
                error = (out.answer as? DtcClearAnswer.NoAnswer)?.reason,
                carId = carId,
            ),
        )
        out.after?.let { dao.upsertModule(entity.copy(dtcs = it.joinToString(";"), checkedAt = now, lastOkAt = now)) }
        val status = when (val a = out.answer) {
            DtcClearAnswer.Ok -> SupportStatus.SUPPORTED
            is DtcClearAnswer.Negative -> if (a.code == 0x11 || a.code == 0x12) SupportStatus.UNSUPPORTED else SupportStatus.UNVERIFIED
            is DtcClearAnswer.NoAnswer -> SupportStatus.UNVERIFIED
        }
        dao.upsertCapability(CapabilityEntity("block.%02X.dtc_clear".format(m.address), m.label, status.name, "${out.request}: ${DtcClearer.answerText(out.answer)}", now, carId))
    }

    private suspend fun save(carId: String, r: ModuleScan) {
        val prev = dao.module(carId, r.module.address)
        val ok = r.status == SupportStatus.SUPPORTED
        dao.upsertModule(
            VagModuleEntity(
                address = r.module.address,
                name = r.module.name,
                protocol = r.protocol,
                status = r.status.name,
                partNumber = r.partNumber,
                swVersion = r.swVersion,
                systemName = r.systemName,
                identification = r.identification,
                // UDS: «код FTB|статус»; TP2.0: «K:номер|статус» (номер VAG, расшифровка зависит от блока).
                dtcs = if (r.dtcs == null && r.kwpDtcs == null) null else StoredDtc.entries(r.dtcs, r.kwpDtcs).joinToString(";"),
                notes = r.notes.joinToString("\n").ifEmpty { null },
                checkedAt = r.checkedAtMillis,
                lastOkAt = if (ok) r.checkedAtMillis else prev?.lastOkAt,
                carId = carId,
            ),
        )
        val evidence = (listOfNotNull(r.protocol?.let { "ответ по $it" }, r.partNumber, r.identification) + r.notes).joinToString("; ").ifEmpty { "нет ответа" }
        dao.upsertCapability(CapabilityEntity("block.%02X.identify".format(r.module.address), r.module.label, r.status.name, evidence, r.checkedAtMillis, carId))
        if (r.dtcs != null) {
            dao.upsertCapability(CapabilityEntity("block.%02X.uds_dtc_read".format(r.module.address), r.module.label, SupportStatus.SUPPORTED.name, "UDS 19 02: кодов ${r.dtcs.size}", r.checkedAtMillis, carId))
        }
        if (r.kwpDtcs != null) {
            dao.upsertCapability(CapabilityEntity("block.%02X.kwp_dtc_read".format(r.module.address), r.module.label, SupportStatus.SUPPORTED.name, "TP2.0 KWP 18: кодов ${r.kwpDtcs.size}", r.checkedAtMillis, carId))
        }
    }

    private suspend fun saveAdapterCapabilities(carId: String, results: List<ModuleScan>, tp20: Boolean) {
        val now = System.currentTimeMillis()
        val uds = results.count { it.protocol == "UDS" }
        dao.upsertCapability(
            CapabilityEntity(
                "adapter.uds_physical", "VIECAR: UDS по физическим адресам (ATSH/ATCRA/ATFCSH)",
                if (uds > 0) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name,
                "ответили по UDS: $uds из ${results.size}", now, carId,
            ),
        )
        if (tp20) {
            val t = results.count { it.protocol == "TP2.0" }
            val tried = results.count { it.notes.any { n -> n.startsWith("TP2.0") } }
            dao.upsertCapability(
                CapabilityEntity(
                    "adapter.tp20", "VIECAR: VW TP2.0 (ELM протокол B)",
                    if (t > 0) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name,
                    "каналов открыто: $t, попыток: $tried", now, carId,
                ),
            )
        }
    }

    fun report(): Pair<String, String> {
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val text = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — блоки VAG")
            appendLine("Адаптер: ${wa.session.state.value.device?.let { "${it.name} ${ExchangeLog.maskAddress(it.address)}" } ?: "—"}")
            appendLine("Адреса блоков — таблица сообщества, подтверждаются только ответом блока.")
            appendLine()
            modules.value.forEach { m ->
                appendLine("%02X %s — %s".format(m.address, m.name, statusText(m)))
                m.partNumber?.let { appendLine("  номер детали: $it") }
                m.swVersion?.let { appendLine("  версия ПО: $it") }
                m.systemName?.let { appendLine("  система: $it") }
                m.identification?.let { appendLine("  идентификация: $it") }
                when {
                    m.dtcs == null -> Unit
                    m.dtcs.isEmpty() -> appendLine("  ошибки: нет")
                    else -> m.dtcs.split(";").forEach { d ->
                        val v = StoredDtc.parse(m.address, d)
                        appendLine("  ошибка: ${v.code} — ${v.description?.text ?: "описание отсутствует"}; ${v.statusText}")
                    }
                }
                m.notes?.lines()?.forEach { appendLine("  · $it") }
                _ui.value.clearNotes[m.address]?.let { appendLine("  стирание ошибок: $it") }
                appendLine("  проверено: ${fmt.format(Date(m.checkedAt))}")
            }
            appendLine()
            appendLine("Реестр возможностей:")
            capabilities.value.forEach { appendLine("  ${it.id}: ${it.status} — ${it.evidence}") }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "ccwatchdog-vag-$stamp.txt" to text
    }

    companion object {
        fun statusText(m: VagModuleEntity) = when (m.status) {
            SupportStatus.SUPPORTED.name -> "отвечает (${m.protocol})"
            SupportStatus.UNVERIFIED.name -> "не ответил (это не значит, что блока нет)"
            SupportStatus.ERROR.name -> "ошибка проверки"
            else -> m.status
        }
    }
}
