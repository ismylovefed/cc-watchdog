package com.ccwatchdog.obd.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * BLE (GATT) транспорт для адаптеров вроде VIECAR, которые не сопрягаются через системные настройки.
 * Порядок: connectGatt → discoverServices → выбор пары характеристик ([GattSelector]) → включение
 * уведомлений (CCCD 0x2902) → обмен. Запись — кусками по 20 байт (MTU по умолчанию).
 * Профиль конкретного VIECAR не документирован: структура GATT пишется в журнал.
 */
@SuppressLint("MissingPermission") // разрешение проверяется в connect()
class BleGattTransport(
    private val context: Context,
    private val onInfo: (String) -> Unit = {},
) : ObdTransport {

    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state: StateFlow<TransportState> = _state

    private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
    @Volatile private var chunkSize = GattSelector.DEFAULT_CHUNK

    @Volatile private var linkUp: CompletableDeferred<Int>? = null
    @Volatile private var servicesDone: CompletableDeferred<Int>? = null
    @Volatile private var descriptorDone: CompletableDeferred<Int>? = null
    @Volatile private var mtuDone: CompletableDeferred<Pair<Int, Int>>? = null
    @Volatile private var writeDone: CompletableDeferred<Int>? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                linkUp?.complete(status)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                linkUp?.complete(if (status == BluetoothGatt.GATT_SUCCESS) -1 else status)
                failPending()
                fail("BLE: соединение разорвано (status $status)")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { servicesDone?.complete(status) }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { descriptorDone?.complete(status) }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { mtuDone?.complete(mtu to status) }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeDone?.complete(status) }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            inbox.trySend(value.copyOf())
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            // На API 33+ система вызывает обе версии — данные берём только из новой.
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) c.value?.let { inbox.trySend(it.copyOf()) }
        }
    }

    override suspend fun connect(device: AdapterDevice) = withContext(Dispatchers.IO) {
        _state.value = TransportState.Connecting
        try {
            if (!hasPermission()) throw IOException("нет разрешения BLUETOOTH_CONNECT")
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw IOException("Bluetooth-модуль не найден")
            if (!adapter.isEnabled) throw IOException("Bluetooth выключен")
            val remote = adapter.getRemoteDevice(device.address)

            // Status 133 — частая временная ошибка стека Android: одна повторная попытка.
            var status = openLink(remote)
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onInfo("BLE: подключение не удалось (status $status), повтор")
                closeGatt()
                status = openLink(remote)
            }
            if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("BLE: подключение не удалось (status $status)")
            onInfo("BLE: соединение установлено, поиск сервисов")

            val g = gatt ?: throw IOException("BLE: нет GATT")
            chunkSize = GattSelector.DEFAULT_CHUNK
            // Минимальный интервал соединения BLE (7,5–15 мс вместо 30–50 мс BALANCED) — ускоряет каждый запрос/ответ.
            val prioOk = runCatching { g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }.getOrDefault(false)
            onInfo("BLE: высокий приоритет соединения = $prioOk")
            servicesDone = CompletableDeferred()
            if (!g.discoverServices()) throw IOException("BLE: discoverServices не запущен")
            val sd = withTimeoutOrNull(10_000) { servicesDone!!.await() } ?: throw IOException("BLE: тайм-аут поиска сервисов")
            if (sd != BluetoothGatt.GATT_SUCCESS) throw IOException("BLE: ошибка поиска сервисов (status $sd)")

            val infos = g.services.map { s ->
                GattServiceInfo(s.uuid.toString(), s.characteristics.map { GattCharInfo(it.uuid.toString(), it.properties) })
            }
            onInfo("BLE GATT: ${GattSelector.describe(infos)}")
            val choice = GattSelector.choose(infos) ?: throw IOException("BLE: не найдена пара характеристик notify/write")
            onInfo("BLE: сервис ${choice.service}, notify ${choice.notify}, write ${choice.write}")

            val service = g.getService(UUID.fromString(choice.service))
            val notify = service.getCharacteristic(UUID.fromString(choice.notify))
            val write = service.getCharacteristic(UUID.fromString(choice.write))
            writeType = if (GattSelector.preferNoResponse(write.properties)) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            writeChar = write
            enableNotifications(g, notify)
            negotiateMtu(g)

            _state.value = TransportState.Connected(device)
        } catch (e: Exception) {
            closeGatt()
            _state.value = TransportState.Failed(e.message ?: e.javaClass.simpleName, System.currentTimeMillis())
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }

    private suspend fun openLink(remote: BluetoothDevice): Int {
        val d = CompletableDeferred<Int>()
        linkUp = d
        gatt = remote.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("BLE: connectGatt вернул null")
        return withTimeoutOrNull(15_000) { d.await() } ?: -2
    }

    private suspend fun enableNotifications(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
        if (!g.setCharacteristicNotification(c, true)) throw IOException("BLE: уведомления не включены")
        val cccd = c.getDescriptor(CCCD) ?: run {
            onInfo("BLE: у характеристики нет CCCD — продолжаю без записи дескриптора")
            return
        }
        val value = if (c.properties and GattSelector.PROP_NOTIFY != 0) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        val done = CompletableDeferred<Int>().also { descriptorDone = it }
        val started = if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            cccd.value = value
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
        if (!started) throw IOException("BLE: запись CCCD не запущена")
        val st = withTimeoutOrNull(5_000) { done.await() } ?: throw IOException("BLE: тайм-аут включения уведомлений")
        if (st != BluetoothGatt.GATT_SUCCESS) throw IOException("BLE: ошибка включения уведомлений (status $st)")
    }

    private suspend fun negotiateMtu(g: BluetoothGatt) {
        val done = CompletableDeferred<Pair<Int, Int>>().also { mtuDone = it }
        val started = runCatching { g.requestMtu(GattSelector.PREFERRED_MTU) }.getOrDefault(false)
        if (!started) return
        val res = withTimeoutOrNull(1_500) { runCatching { done.await() }.getOrNull() } ?: return
        chunkSize = GattSelector.chunkForMtu(res.first, res.second == BluetoothGatt.GATT_SUCCESS)
        onInfo("BLE: MTU ${res.first} (status ${res.second}), пакет $chunkSize байт")
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val g = gatt ?: throw IOException("нет соединения")
        val c = writeChar ?: throw IOException("нет соединения")
        val chunk = chunkSize
        for (start in bytes.indices step chunk) {
            val part = bytes.copyOfRange(start, minOf(start + chunk, bytes.size))
            // Предыдущая запись могла остаться в стеке GATT (её ожидание отменили при смене экрана): пока она не
            // завершена, новая не запустится — ждём, иначе все команды возврата адаптера пропадают за 20 мс
            // (журнал 07.11.2026 23:40:53: «запись не запущена» ×13, адаптер остался в TP2.0, приборы без данных).
            writeDone?.takeIf { !it.isCompleted }?.let { prev -> withTimeoutOrNull(1_000) { prev.await() } }
            val done = CompletableDeferred<Int>().also { writeDone = it }
            var started = false
            for (attempt in 0 until 4) {
                started = if (Build.VERSION.SDK_INT >= 33) {
                    g.writeCharacteristic(c, part, writeType) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    c.writeType = writeType
                    @Suppress("DEPRECATION")
                    c.value = part
                    @Suppress("DEPRECATION")
                    g.writeCharacteristic(c)
                }
                if (started) break
                kotlinx.coroutines.delay(120)
            }
            if (!started) throw IOException("BLE: запись не запущена")
            val st = withTimeoutOrNull(3_000) { done.await() } ?: throw IOException("BLE: тайм-аут записи")
            if (st != BluetoothGatt.GATT_SUCCESS) throw IOException("BLE: ошибка записи (status $st)")
        }
    }

    override fun incoming(): Flow<ByteArray> = inbox.receiveAsFlow()

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        closeGatt()
        inbox.close()
        _state.value = TransportState.Disconnected
    }

    private fun fail(reason: String) {
        if (_state.value is TransportState.Connected) {
            _state.value = TransportState.Failed(reason, System.currentTimeMillis())
            inbox.close()
            closeGatt()
        }
    }

    private fun failPending() {
        val e = IOException("BLE: соединение разорвано")
        servicesDone?.completeExceptionally(e)
        descriptorDone?.completeExceptionally(e)
        mtuDone?.completeExceptionally(e)
        writeDone?.completeExceptionally(e)
    }

    private fun closeGatt() {
        gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }
        gatt = null
        writeChar = null
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
