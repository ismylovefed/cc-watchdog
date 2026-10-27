package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.data.safeDb
import com.ccwatchdog.BuildConfig
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.CapabilityEntity
import com.ccwatchdog.data.VagModuleEntity
import com.ccwatchdog.domain.SupportStatus
import com.ccwatchdog.logging.ExchangeLog
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.vag.ModuleScan
import com.ccwatchdog.vag.ModuleScanner
import com.ccwatchdog.vag.StoredDtc
import com.ccwatchdog.vag.VagModules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// TP2.0 через VIECAR работает с рецептом ELM (протокол B, сверено 24.10.2026) — по умолчанию включено.
data class VagUi(val scanning: Boolean = false, val progress: String? = null, val error: String? = null, val readDtc: Boolean = true, val tp20: Boolean = true)

class VagViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val dao = wa.database.vag()

    val modules: StateFlow<List<VagModuleEntity>> = dao.observeModules().safeDb().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val capabilities: StateFlow<List<CapabilityEntity>> = dao.observeCapabilities().safeDb().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _ui = MutableStateFlow(VagUi())
    val ui: StateFlow<VagUi> = _ui

    fun setReadDtc(v: Boolean) { _ui.value = _ui.value.copy(readDtc = v) }
    fun setTp20(v: Boolean) { _ui.value = _ui.value.copy(tp20 = v) }

    /** Обход согласованного списка блоков. Только чтение; опрос приборов на это время приостановлен. */
    fun scan() {
        if (_ui.value.scanning || wa.session.state.value.phase != Phase.READY) return
        val opts = _ui.value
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
            rep.results.forEach { save(it) }
            saveAdapterCapabilities(rep.results, opts.tp20)
            rep.monitor?.let { ev ->
                dao.upsertCapability(
                    CapabilityEntity(
                        "adapter.tp20_monitor", "Прослушивание шины после открытия TP2.0 (ATMA)",
                        if (ev.contains("ЕСТЬ кадры")) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name, ev, System.currentTimeMillis(),
                    ),
                )
            }
            rep.rawCan?.let { (ok, ev) ->
                dao.upsertCapability(
                    CapabilityEntity(
                        "adapter.raw_can", "VIECAR: сырые кадры CAN (ATCAF0), самопроверка 02 01 00",
                        if (ok) SupportStatus.SUPPORTED.name else SupportStatus.UNSUPPORTED.name, ev, System.currentTimeMillis(),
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

    private suspend fun save(r: ModuleScan) {
        val prev = dao.module(r.module.address)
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
                dtcs = if (r.dtcs == null && r.kwpDtcs == null) null
                else (r.dtcs.orEmpty().map { "${it.display}|${it.status}" } + r.kwpDtcs.orEmpty().map { "K:${it.vag}|${it.status}" }).joinToString(";"),
                notes = r.notes.joinToString("\n").ifEmpty { null },
                checkedAt = r.checkedAtMillis,
                lastOkAt = if (ok) r.checkedAtMillis else prev?.lastOkAt,
            ),
        )
        val evidence = (listOfNotNull(r.protocol?.let { "ответ по $it" }, r.partNumber, r.identification) + r.notes).joinToString("; ").ifEmpty { "нет ответа" }
        dao.upsertCapability(CapabilityEntity("block.%02X.identify".format(r.module.address), r.module.label, r.status.name, evidence, r.checkedAtMillis))
        if (r.dtcs != null) {
            dao.upsertCapability(CapabilityEntity("block.%02X.uds_dtc_read".format(r.module.address), r.module.label, SupportStatus.SUPPORTED.name, "UDS 19 02: кодов ${r.dtcs.size}", r.checkedAtMillis))
        }
        if (r.kwpDtcs != null) {
            dao.upsertCapability(CapabilityEntity("block.%02X.kwp_dtc_read".format(r.module.address), r.module.label, SupportStatus.SUPPORTED.name, "TP2.0 KWP 18: кодов ${r.kwpDtcs.size}", r.checkedAtMillis))
        }
    }

    private suspend fun saveAdapterCapabilities(results: List<ModuleScan>, tp20: Boolean) {
        val now = System.currentTimeMillis()
        val uds = results.count { it.protocol == "UDS" }
        dao.upsertCapability(
            CapabilityEntity(
                "adapter.uds_physical", "VIECAR: UDS по физическим адресам (ATSH/ATCRA/ATFCSH)",
                if (uds > 0) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name,
                "ответили по UDS: $uds из ${results.size}", now,
            ),
        )
        if (tp20) {
            val t = results.count { it.protocol == "TP2.0" }
            val tried = results.count { it.notes.any { n -> n.startsWith("TP2.0") } }
            dao.upsertCapability(
                CapabilityEntity(
                    "adapter.tp20", "VIECAR: VW TP2.0 (ELM протокол B)",
                    if (t > 0) SupportStatus.SUPPORTED.name else SupportStatus.UNVERIFIED.name,
                    "каналов открыто: $t, попыток: $tried", now,
                ),
            )
        }
    }

    fun report(): Pair<String, String> {
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val text = buildString {
            appendLine("CC Watchdog ${BuildConfig.VERSION_NAME} — блоки VAG (только чтение)")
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
