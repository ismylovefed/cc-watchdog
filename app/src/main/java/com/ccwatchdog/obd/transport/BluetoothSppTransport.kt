package com.ccwatchdog.obd.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Bluetooth Classic / SPP (RFCOMM). Стандартный профиль последовательного порта,
 * используемый большинством ELM327-адаптеров. Для VIECAR не подтверждён — проверить на Teyes.
 * Порядок: защищённый сокет, затем незащищённый (часть адаптеров принимает только его).
 */
@SuppressLint("MissingPermission") // разрешения проверяются в hasConnectPermission()
class BluetoothSppTransport(
    private val context: Context,
    private val onInfo: (String) -> Unit = {},
) : ObdTransport {

    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state: StateFlow<TransportState> = _state

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null

    override suspend fun connect(device: AdapterDevice) = withContext(Dispatchers.IO) {
        _state.value = TransportState.Connecting
        try {
            if (!hasConnectPermission()) throw IOException("нет разрешения BLUETOOTH_CONNECT")
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw IOException("Bluetooth-модуль не найден")
            if (!adapter.isEnabled) throw IOException("Bluetooth выключен")
            val remote = adapter.getRemoteDevice(device.address)
            // Поиск устройств замедляет и срывает RFCOMM-соединение.
            runCatching { adapter.cancelDiscovery() }

            val s = try {
                onInfo("RFCOMM: защищённый сокет SPP")
                remote.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
            } catch (e: IOException) {
                onInfo("защищённый сокет не подключился: ${e.message}; пробую незащищённый")
                remote.createInsecureRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
            }
            socket = s
            input = s.inputStream
            output = s.outputStream
            _state.value = TransportState.Connected(device)
        } catch (e: Exception) {
            closeQuietly()
            _state.value = TransportState.Failed(e.message ?: e.javaClass.simpleName, System.currentTimeMillis())
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        closeQuietly()
        _state.value = TransportState.Disconnected
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val out = output ?: throw IOException("нет соединения")
        try {
            out.write(bytes)
            out.flush()
        } catch (e: IOException) {
            fail("ошибка записи: ${e.message}")
            throw e
        }
    }

    override fun incoming(): Flow<ByteArray> = flow {
        val ins = input ?: return@flow
        val buf = ByteArray(1024)
        while (true) {
            val n = try {
                ins.read(buf)
            } catch (e: IOException) {
                fail("связь потеряна: ${e.message}")
                break
            }
            if (n < 0) {
                fail("адаптер закрыл соединение")
                break
            }
            if (n > 0) emit(buf.copyOf(n))
        }
    }.flowOn(Dispatchers.IO)

    private fun fail(reason: String) {
        if (_state.value is TransportState.Connected) {
            _state.value = TransportState.Failed(reason, System.currentTimeMillis())
        }
        closeQuietly()
    }

    private fun closeQuietly() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** Стандартный UUID Serial Port Profile. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
