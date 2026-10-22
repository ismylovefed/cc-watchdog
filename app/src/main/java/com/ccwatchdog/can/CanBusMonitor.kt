package com.ccwatchdog.can

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.ccwatchdog.logging.ExchangeLog
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class UsbDeviceInfo(val name: String, val label: String, val vid: Int, val pid: Int, val knownDriver: Boolean, val hasPermission: Boolean)

/** Статистика по одному CAN ID: сколько кадров, последние данные, какие байты менялись. */
data class IdStats(
    val id: String,
    val count: Int,
    val lastData: IntArray,
    /** Бит i = байт i менялся за последние ~2 с. */
    val changedMask: Int,
    val changedAt: LongArray,
    val firstAtMillis: Long,
    val lastAtMillis: Long,
) {
    val ratePerSec: Double get() = if (lastAtMillis > firstAtMillis) (count - 1) * 1000.0 / (lastAtMillis - firstAtMillis) else 0.0
}

data class CanBusState(
    val open: Boolean = false,
    val device: String? = null,
    val error: String? = null,
    val frames: Long = 0,
    val badChecksum: Int = 0,
    val ids: List<IdStats> = emptyList(),
    val capturing: Boolean = false,
    val captureFrames: Int = 0,
    val lastCapture: File? = null,
    /** Сколько байт пришло из порта вообще — чтобы отличить «адаптер молчит» от «формат не тот». */
    val bytesIn: Long = 0,
    /** Последние полученные байты в hex. */
    val rawPreview: String? = null,
    /** Время последнего полученного байта — для предупреждения «поток прекратился». */
    val lastByteAtMillis: Long? = null,
)

/**
 * Пассивное чтение шины CAN через USB-адаптер Robotell, установленный за магнитолой.
 * ТОЛЬКО ПРИЁМ: в адаптер ничего не пишется — ни настройки скорости, ни сброс, ни кадры.
 * У Robotell нет режима «только слушать», поэтому любая передача на неверной скорости могла бы мешать шине.
 * Скорость шины — та, что уже установлена в адаптере (VAGLauncher). Порт: 115200 бод (по умолчанию у Robotell).
 * Адаптер одновременно может использовать только одно приложение.
 */
class CanBusMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val log: ExchangeLog,
    /** Подтверждённые сигналы (псевдо-PID, значение, время, кадр) — не чаще 4 раз в секунду на сигнал. */
    private val onSignal: (Int, Double, Long, String) -> Unit = { _, _, _, _ -> },
) {
    private val signals = CanSignals()
    private val lastSignalAt = HashMap<Int, Long>()
    private val usb = context.getSystemService(UsbManager::class.java)
    private val _state = MutableStateFlow(CanBusState())
    val state: StateFlow<CanBusState> = _state

    private var port: UsbSerialPort? = null
    private var reader: Job? = null
    private val stats = LinkedHashMap<String, IdStats>()
    private var capture: MutableList<CanFrame>? = null
    private var captureRaw: java.io.ByteArrayOutputStream? = null
    private var captureUntil = 0L
    /** Номер текущей записи: таймер завершает только «свою» запись, а не следующую. */
    private var captureToken = 0
    private var bytesIn = 0L
    private var lastByteAt: Long? = null
    private val recent = ArrayDeque<Int>()

    fun devices(): List<UsbDeviceInfo> {
        val known = UsbSerialProber.getDefaultProber().findAllDrivers(usb).map { it.device.deviceName }.toSet()
        return usb.deviceList.values.map { d ->
            UsbDeviceInfo(
                d.deviceName,
                listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifEmpty { "USB-устройство" },
                d.vendorId, d.productId, d.deviceName in known, usb.hasPermission(d),
            )
        }
    }

    fun requestPermission(name: String, onResult: () -> Unit) {
        val d = usb.deviceList[name] ?: return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                runCatching { context.unregisterReceiver(this) }
                onResult()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(d, PendingIntent.getBroadcast(context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags))
    }

    fun open(name: String) {
        if (_state.value.open) return
        val d: UsbDevice = usb.deviceList[name] ?: return fail("устройство отключено")
        if (!usb.hasPermission(d)) return fail("нет разрешения на USB-устройство")
        val driver = UsbSerialProber.getDefaultProber().probeDevice(d) ?: CdcAcmSerialDriver(d)
        val conn = usb.openDevice(d) ?: return fail("не удалось открыть устройство (занято другим приложением?)")
        val p = driver.ports.firstOrNull() ?: return fail("у устройства нет последовательного порта")
        try {
            p.open(conn)
            p.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        } catch (e: Exception) {
            runCatching { p.close() }
            return fail("порт не открылся: ${e.message}")
        }
        port = p
        stats.clear()
        bytesIn = 0
        recent.clear()
        _state.value = CanBusState(open = true, device = "%04X:%04X %s".format(d.vendorId, d.productId, d.productName ?: ""))
        log.info("шина CAN: открыт ${_state.value.device} (только приём)")
        val decoder = RobotellDecoder()
        reader = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(4096)
            var lastPublish = 0L
            var total = 0L
            while (isActive) {
                val n = try {
                    p.read(buf, 200)
                } catch (e: Exception) {
                    fail("чтение прервано: ${e.message}")
                    break
                }
                if (n <= 0) {
                    // Без данных тоже обновляем экран и завершаем запись по времени.
                    val now = System.currentTimeMillis()
                    if (now - lastPublish > 300) {
                        lastPublish = now
                        publish(total, decoder.badChecksum, now)
                    }
                    continue
                }
                rawIn(buf, n)
                val frames = decoder.feed(buf, n)
                total += frames.size
                frames.forEach { account(it) }
                for (fr in frames) {
                    for ((pid, v) in signals.decode(fr)) {
                        val last = lastSignalAt[pid] ?: 0L
                        if (fr.atMillis - last >= SIGNAL_MS) {
                            lastSignalAt[pid] = fr.atMillis
                            onSignal(pid, v, fr.atMillis, "${fr.idHex} ${fr.dataHex}")
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (now - lastPublish > 300) {
                    lastPublish = now
                    publish(total, decoder.badChecksum, now)
                }
            }
        }
    }

    fun close() {
        reader?.cancel()
        reader = null
        runCatching { port?.close() }
        port = null
        finishCapture()
        _state.update { it.copy(open = false) }
        log.info("шина CAN: закрыто")
    }

    /** Записать все кадры за [seconds] секунд в файл (для разбора, какие ID что означают). */
    @Synchronized
    fun startCapture(seconds: Int) {
        if (!_state.value.open || capture != null) return
        val token = ++captureToken
        capture = mutableListOf()
        captureRaw = java.io.ByteArrayOutputStream()
        captureUntil = System.currentTimeMillis() + seconds * 1000L
        _state.update { it.copy(capturing = true, captureFrames = 0) }
        // Завершение по таймеру — даже если с шины не пришло ни одного кадра.
        scope.launch {
            kotlinx.coroutines.delay(seconds * 1000L + 200)
            finishCapture(token)
        }
    }

    @Synchronized
    private fun rawIn(buf: ByteArray, n: Int) {
        bytesIn += n
        lastByteAt = System.currentTimeMillis()
        for (i in 0 until n) {
            recent.addLast(buf[i].toInt() and 0xFF)
            if (recent.size > 48) recent.removeFirst()
        }
        captureRaw?.let { if (it.size() < 512 * 1024) it.write(buf, 0, n) }
    }

    @Synchronized
    private fun account(f: CanFrame) {
        val key = f.idHex
        val prev = stats[key]
        val changedAt = prev?.changedAt?.copyOf(8) ?: LongArray(8)
        if (prev != null) {
            for (i in f.data.indices) if (i >= prev.lastData.size || prev.lastData[i] != f.data[i]) changedAt[i] = f.atMillis
        }
        var mask = 0
        for (i in 0 until 8) if (f.atMillis - changedAt[i] < 2000 && changedAt[i] > 0) mask = mask or (1 shl i)
        stats[key] = IdStats(key, (prev?.count ?: 0) + 1, f.data, mask, changedAt, prev?.firstAtMillis ?: f.atMillis, f.atMillis)
        capture?.let { c ->
            c += f
            if (f.atMillis >= captureUntil) finishCapture()
        }
    }

    @Synchronized
    private fun publish(total: Long, bad: Int, now: Long) {
        val list = stats.values.sortedBy { it.id }
        _state.update {
            it.copy(
                frames = total, badChecksum = bad, ids = list, captureFrames = capture?.size ?: it.captureFrames,
                bytesIn = bytesIn, rawPreview = recent.joinToString(" ") { b -> "%02X".format(b) }.ifEmpty { null },
                lastByteAtMillis = lastByteAt,
            )
        }
        if (capture != null && now >= captureUntil) finishCapture()
    }

    @Synchronized
    private fun finishCapture(token: Int? = null) {
        if (token != null && token != captureToken) return
        val c = capture ?: return
        capture = null
        val raw = captureRaw?.toByteArray()
        captureRaw = null
        val dir = File(context.filesDir, "can").apply { mkdirs() }
        val f = File(dir, "can-dump-%d.csv".format(System.currentTimeMillis()))
        val t0 = c.firstOrNull()?.atMillis ?: 0L
        f.writeText(buildString {
            // epoch_ms — для сопоставления с записью OBD-II по времени. Кадры с VIN (65F) скрыты.
            appendLine("t_ms,epoch_ms,id,ext,dlc,data")
            c.forEach {
                val data = if (!it.extended && it.id in REDACTED_IDS) "скрыто" else it.dataHex
                appendLine("${it.atMillis - t0},${it.atMillis},${it.idHex},${if (it.extended) 1 else 0},${it.data.size},$data")
            }
            // Сырые байты порта — для разбора, если формат адаптера не совпал с ожидаемым.
            if (raw != null && c.isEmpty()) { // сырые байты — только если кадры не распознаны
                appendLine("# raw_bytes=${raw.size}")
                raw.toList().chunked(32).forEach { line -> appendLine("# " + line.joinToString(" ") { b -> "%02X".format(b.toInt() and 0xFF) }) }
            }
        })
        log.info("шина CAN: записано кадров ${c.size}, байт ${raw?.size ?: 0} → ${f.name}")
        _state.update { it.copy(capturing = false, captureFrames = c.size, lastCapture = f) }
    }

    private fun fail(msg: String) {
        log.error("шина CAN: $msg")
        _state.update { it.copy(error = msg, open = false) }
    }

    companion object {
        private const val ACTION_PERMISSION = "com.ccwatchdog.USB_PERMISSION"

        /** Минимальный интервал выдачи одного сигнала в приборы и запись. */
        const val SIGNAL_MS = 250L

        /** Нет байт дольше этого — поток считается остановленным (адаптер забрало другое приложение?). */
        const val STALL_MS = 3_000L

        /** 0x65F на шине комфорта PQ передаёт VIN по частям — в экспорт не попадает (ТЗ §14). */
        val REDACTED_IDS = setOf(0x65F)
    }
}
