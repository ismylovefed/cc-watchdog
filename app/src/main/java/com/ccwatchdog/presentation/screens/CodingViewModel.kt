package com.ccwatchdog.presentation.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ccwatchdog.WatchdogApp
import com.ccwatchdog.data.OperationLog
import com.ccwatchdog.data.safeDb
import com.ccwatchdog.obd.Phase
import com.ccwatchdog.vag.BcmCodingReader
import com.ccwatchdog.vag.BcmCodingWriter
import com.ccwatchdog.vag.CodingBackup
import com.ccwatchdog.vag.CodingReader
import com.ccwatchdog.vag.RlsCoding
import com.ccwatchdog.vag.Tp20GroupReader
import com.ccwatchdog.vag.UdsClient
import com.ccwatchdog.vag.VagModules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CodingWriteRequest(
    val did: Int,
    val title: String,
    val description: String,
    val before: List<Int>,
    val target: List<Int>,
    val isRollback: Boolean = false,
)

data class CodingUi(
    val busy: Boolean = false,
    val bcmPart: String? = null,
    val errors: List<String> = emptyList(),
    val message: String? = null,
    val unknownAfterWrite: Boolean = false,
)

class CodingViewModel(app: Application) : AndroidViewModel(app) {
    private val wa = app as WatchdogApp
    private val _ui = MutableStateFlow(CodingUi())
    val ui: StateFlow<CodingUi> = _ui

    val backups: StateFlow<List<CodingBackup>> = combine(wa.coding.list, wa.vehicle.activeCarId) { _, _ ->
        wa.coding.forCar(wa.vehicle::belongsToActive)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, wa.coding.forCar(wa.vehicle::belongsToActive))

    val operations: StateFlow<List<OperationLog>> = combine(
        wa.database.diagnostics().observeOperations().safeDb(),
        wa.vehicle.activeCarId,
    ) { list, _ ->
        list.filter { wa.vehicle.belongsToActive(it.carId) && it.operation.contains("Кодирование") }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun readAll() {
        if (_ui.value.busy || wa.session.state.value.phase != Phase.READY) return
        val carId = wa.vehicle.activeCarId.value
        val modules = VagModules.ALL.filter { it.address in CodingReader.ALLOWED }
        viewModelScope.launch {
            _ui.value = _ui.value.copy(busy = true, errors = emptyList(), message = null, unknownAfterWrite = false)
            val errs = mutableListOf<String>()
            var part: String? = _ui.value.bcmPart
            val ok = wa.liveData.exclusive { proto ->
                modules.forEach { m ->
                    CodingReader(proto).read(m)
                        .onSuccess { wa.coding.add(CodingBackup(m.address, System.currentTimeMillis(), it, carId)) }
                        .onFailure { e -> errs += "${m.label}: ${e.message}" }
                }
                BcmCodingReader(proto, wa.exchangeLog).read()
                    .onSuccess { r ->
                        part = r.partNumber
                        if (r.partNumber != null && r.partNumber != BcmCodingReader.EXPECTED_PART) {
                            errs += "09: номер детали ${r.partNumber}, а не ${BcmCodingReader.EXPECTED_PART} — другой блок, копия сохранена, запись заблокирована"
                        }
                        wa.coding.add(CodingBackup(BcmCodingReader.VCDS_ADDRESS, System.currentTimeMillis(), r.bytes, carId, r.partNumber))
                    }
                    .onFailure { e -> errs += "09 Центральная электроника: ${e.message}" }
                BcmCodingReader(proto, wa.exchangeLog).readRls()
                    .onSuccess { r ->
                        if (r.partNumber != null) part = r.partNumber
                        wa.coding.add(CodingBackup(BcmCodingReader.RLS_STORAGE_ADDRESS, System.currentTimeMillis(), r.bytes, carId, r.partNumber))
                    }
                    .onFailure { e -> errs += "Датчик дождя (0612): ${e.message}" }
            }
            if (ok == null) errs += "нет связи с адаптером"
            _ui.value = _ui.value.copy(
                busy = false,
                bcmPart = part,
                errors = errs,
                message = if (errs.isEmpty()) "Кодирование 08, 17, 09 и подблок RLS (0612) прочитаны и сохранены в копию." else null,
            )
        }
    }

    fun readRls() {
        if (_ui.value.busy || wa.session.state.value.phase != Phase.READY) return
        val carId = wa.vehicle.activeCarId.value
        viewModelScope.launch {
            _ui.value = _ui.value.copy(busy = true, errors = emptyList(), message = null, unknownAfterWrite = false)
            val errs = mutableListOf<String>()
            var part: String? = _ui.value.bcmPart
            val ok = wa.liveData.exclusive { proto ->
                BcmCodingReader(proto, wa.exchangeLog).readRls()
                    .onSuccess { r ->
                        part = r.partNumber
                        wa.coding.add(CodingBackup(BcmCodingReader.RLS_STORAGE_ADDRESS, System.currentTimeMillis(), r.bytes, carId, r.partNumber))
                    }
                    .onFailure { e -> errs += "Датчик дождя (0612): ${e.message}" }
            }
            if (ok == null) errs += "нет связи с адаптером"
            _ui.value = _ui.value.copy(
                busy = false,
                bcmPart = part,
                errors = errs,
                message = if (errs.isEmpty()) "Подблок датчика дождя (0612) перечитан." else null,
            )
        }
    }

    fun write(req: CodingWriteRequest) {
        if (_ui.value.busy || wa.session.state.value.phase != Phase.READY) return
        val carId = wa.vehicle.activeCarId.value
        val storageAddress = if (req.did == RlsCoding.DID) BcmCodingReader.RLS_STORAGE_ADDRESS else BcmCodingReader.VCDS_ADDRESS
        // Гарантируем наличие копии «до» перед записью.
        wa.coding.add(CodingBackup(storageAddress, System.currentTimeMillis(), req.before, carId, _ui.value.bcmPart))

        viewModelScope.launch {
            _ui.value = _ui.value.copy(busy = true, errors = emptyList(), message = null, unknownAfterWrite = false)
            val outcome = wa.liveData.exclusive { proto ->
                BcmCodingWriter(proto, wa.exchangeLog).write(req.did, req.before, req.target)
            }
            val now = System.currentTimeMillis()
            val beforeHex = req.before.joinToString(" ") { "%02X".format(it) }
            val targetHex = req.target.joinToString(" ") { "%02X".format(it) }
            var afterHex: String? = null
            var resultText: String
            var errText: String? = null
            var unknown = false

            when (outcome) {
                null -> {
                    resultText = "не отправлено: нет связи с адаптером"
                    errText = resultText
                }
                is Tp20GroupReader.WriteOutcome.Refused -> {
                    resultText = "отменено до записи: ${outcome.reason}"
                    errText = outcome.reason
                }
                is Tp20GroupReader.WriteOutcome.Negative -> {
                    val txt = UdsClient.nrcText(outcome.nrc)
                    resultText = "отказ блока (7F 2E %02X): $txt".format(outcome.nrc)
                    errText = resultText
                }
                is Tp20GroupReader.WriteOutcome.UnknownAfterWrite -> {
                    unknown = true
                    resultText = "UNKNOWN_AFTER_WRITE: ${outcome.reason}"
                    errText = outcome.reason
                }
                is Tp20GroupReader.WriteOutcome.Done -> {
                    val rb = outcome.readBack
                    if (rb != null) {
                        afterHex = rb.joinToString(" ") { "%02X".format(it) }
                        wa.coding.add(CodingBackup(storageAddress, now, rb, carId, outcome.partNumber))
                        resultText = if (rb == req.target) "записано и подтверждено перечитыванием" else "записано, но перечиталось: $afterHex"
                    } else {
                        resultText = "ответ 6E получен, но перечитывание не удалось"
                    }
                    _ui.value = _ui.value.copy(bcmPart = outcome.partNumber ?: _ui.value.bcmPart)
                }
            }

            wa.database.diagnostics().insertOperation(
                OperationLog(
                    timestamp = now,
                    ecu = "09 Центральная электроника (TP2.0 20)",
                    operation = "Кодирование %04X: %s".format(req.did, req.title),
                    before = beforeHex,
                    after = afterHex ?: "цель: $targetHex",
                    result = resultText,
                    error = errText,
                    carId = carId,
                ),
            )
            wa.exchangeLog.info("кодирование %04X (%s): %s".format(req.did, req.title, resultText))
            _ui.value = _ui.value.copy(
                busy = false,
                errors = listOfNotNull(errText),
                message = if (errText == null) "${req.title}: $resultText." else null,
                unknownAfterWrite = unknown,
            )
        }
    }
}
