package ir.example.hooma.ai

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

private val HOOMA_SPP_UUID: UUID =
    UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

data class HoomaBluetoothState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val deviceName: String = "HOOMA-ESP32",
    val status: String = "بلوتوث هنوز متصل نشده است.",
    val lastCommand: String = "—",
    val lastResponse: String = "هنوز پاسخی دریافت نشده است.",
    val relay1State: Boolean? = null,
    val relay2State: Boolean? = null,
    val connectedAt: Long = 0L,
    val lastResponseAt: Long = 0L
)

/**
 * Bluetooth SPP controller for the existing HOOMA-ESP32 line protocol.
 * Commands are deliberately allow-listed; arbitrary AI-generated text is never sent.
 */
class HoomaBluetoothController(context: Context) {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? by lazy<BluetoothAdapter?> {
        appContext.getSystemService(BluetoothManager::class.java)?.adapter
            ?: BluetoothAdapter.getDefaultAdapter()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private val _state = MutableStateFlow(HoomaBluetoothState())
    val state: StateFlow<HoomaBluetoothState> = _state.asStateFlow()

    @Volatile
    private var socket: BluetoothSocket? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null

    fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun connect(): String {
        if (!hasConnectPermission()) {
            throw SecurityException("مجوز BLUETOOTH_CONNECT داده نشده است.")
        }

        val btAdapter = adapter ?: throw IOException("بلوتوث در این گوشی در دسترس نیست.")
        if (!btAdapter.isEnabled) {
            throw IOException("بلوتوث گوشی خاموش است. ابتدا آن را روشن کن.")
        }

        val current = socket
        if (current?.isConnected == true) {
            return "اتصال Bluetooth از قبل برقرار است."
        }

        _state.update {
            it.copy(
                connecting = true,
                connected = false,
                status = "در حال اتصال به HOOMA-ESP32..."
            )
        }

        try {
            val pairedDevice = withContext(Dispatchers.IO) {
                btAdapter.bondedDevices.firstOrNull {
                    runCatching { it.name.equals("HOOMA-ESP32", ignoreCase = true) }
                        .getOrDefault(false)
                }
            } ?: throw IOException(
                "دستگاه جفت‌شده HOOMA-ESP32 پیدا نشد. ابتدا ماژول را در تنظیمات Bluetooth گوشی Pair کن."
            )

            val connectedSocket = openSocket(pairedDevice)
            socket = connectedSocket
            val now = System.currentTimeMillis()
            _state.update {
                it.copy(
                    connected = true,
                    connecting = false,
                    deviceName = runCatching { pairedDevice.name }.getOrNull() ?: "HOOMA-ESP32",
                    status = "اتصال برقرار شد؛ در انتظار پاسخ ESP32...",
                    connectedAt = now,
                    lastResponseAt = now,
                    relay1State = null,
                    relay2State = null
                )
            }

            startReader(connectedSocket)
            startHeartbeat(connectedSocket)
            return "اتصال Bluetooth به HOOMA-ESP32 برقرار شد."
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    connected = false,
                    connecting = false,
                    status = "اتصال ناموفق بود: ${error.message ?: "خطای ناشناخته"}"
                )
            }
            throw error
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openSocket(device: BluetoothDevice): BluetoothSocket =
        withContext(Dispatchers.IO) {
            var secureError: Exception? = null
            try {
                device.createRfcommSocketToServiceRecord(HOOMA_SPP_UUID).also { candidate ->
                    candidate.connect()
                    if (!candidate.isConnected) throw IOException("سوکت امن متصل نشد.")
                }
            } catch (error: Exception) {
                secureError = error
                try {
                    device.createInsecureRfcommSocketToServiceRecord(HOOMA_SPP_UUID).also { candidate ->
                        candidate.connect()
                        if (!candidate.isConnected) throw IOException("سوکت غیرامن متصل نشد.")
                    }
                } catch (fallbackError: Exception) {
                    throw IOException(
                        "اتصال Bluetooth ناموفق بود. خطای اول: ${secureError?.message}؛ خطای دوم: ${fallbackError.message}",
                        fallbackError
                    )
                }
            }
        }

    /** Sends only commands supported by the ESP32 sketch shown in the conversation. */
    suspend fun sendCommand(command: String, updateUi: Boolean = true) {
        require(isAllowedCommand(command)) { "فرمان در پروتکل HOOMA مجاز نیست: $command" }

        val activeSocket = socket
        if (activeSocket == null || !activeSocket.isConnected || !_state.value.connected) {
            throw IOException("Bluetooth به HOOMA-ESP32 متصل نیست؛ فرمان ارسال نشد.")
        }

        try {
            writeMutex.withLock {
                withContext(Dispatchers.IO) {
                    if (socket !== activeSocket || !activeSocket.isConnected) {
                        throw IOException("سوکت Bluetooth دیگر متصل نیست.")
                    }
                    val payload = "$command\n".toByteArray(Charsets.UTF_8)
                    activeSocket.outputStream.write(payload)
                    activeSocket.outputStream.flush()
                }
            }
            if (updateUi) {
                _state.update {
                    it.copy(lastCommand = command, status = "فرمان $command از طریق Bluetooth ارسال شد.")
                }
            }
        } catch (error: Exception) {
            disconnectWithStatus("ارسال فرمان ناموفق بود: ${error.message}", activeSocket)
            throw error
        }
    }

    suspend fun requestStatus() = sendCommand("s")

    fun disconnect() {
        val oldSocket = socket
        socket = null
        readerJob?.cancel()
        readerJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        scope.launch { runCatching { oldSocket?.close() } }
        _state.update {
            it.copy(
                connected = false,
                connecting = false,
                status = "اتصال Bluetooth قطع شد.",
                relay1State = null,
                relay2State = null
            )
        }
    }

    private fun startReader(activeSocket: BluetoothSocket) {
        readerJob?.cancel()
        readerJob = scope.launch {
            val pending = StringBuilder()
            val buffer = ByteArray(512)
            try {
                val input = activeSocket.inputStream
                while (socket === activeSocket) {
                    val count = input.read(buffer)
                    if (count < 0) throw IOException("ارتباط از سمت ESP32 بسته شد.")
                    for (index in 0 until count) {
                        val char = buffer[index].toInt().toChar()
                        if (char == '\n' || char == '\r') {
                            val line = pending.toString().trim()
                            pending.clear()
                            if (line.isNotEmpty()) handleIncomingLine(line)
                        } else if (pending.length < 512) {
                            pending.append(char)
                        } else {
                            pending.clear()
                        }
                    }
                    // Some firmware replies may arrive without a newline. Process the
                    // current fragment too, while keeping it buffered in case it grows.
                    if (pending.isNotEmpty()) {
                        handleIncomingLine(pending.toString().trim())
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (socket === activeSocket) {
                    disconnectWithStatus("ارتباط با ESP32 قطع شد: ${error.message}", activeSocket)
                }
            }
        }
    }

    private fun startHeartbeat(activeSocket: BluetoothSocket) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (socket === activeSocket && _state.value.connected) {
                delay(6_000)
                if (socket !== activeSocket || !_state.value.connected) break
                try {
                    sendCommand("s", updateUi = false)
                } catch (error: Exception) {
                    if (socket === activeSocket) {
                        disconnectWithStatus("ارسال درخواست وضعیت ناموفق بود: ${error.message}", activeSocket)
                    }
                }

                val latest = _state.value
                val lastActivity = maxOf(latest.connectedAt, latest.lastResponseAt)
                if (socket === activeSocket && System.currentTimeMillis() - lastActivity > 16_000) {
                    disconnectWithStatus("پاسخی از ESP32 دریافت نشد؛ اتصال بسته شد.", activeSocket)
                    break
                }
            }
        }
    }

    private fun handleIncomingLine(line: String) {
        val now = System.currentTimeMillis()
        _state.update { current ->
            current.copy(
                lastResponse = line,
                lastResponseAt = now,
                relay1State = parseRelayState(line, 1) ?: current.relay1State,
                relay2State = parseRelayState(line, 2) ?: current.relay2State,
                status = "پاسخ از HOOMA-ESP32 دریافت شد."
            )
        }
    }

    private fun parseRelayState(line: String, relayNumber: Int): Boolean? {
        val patterns = listOf(
            Regex(
                """(?:relay|رله)\s*0?$relayNumber\s*[:=]\s*(on|off|1|0)\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex("""\br$relayNumber\s*[:=]\s*(on|off|1|0)\b""", RegexOption.IGNORE_CASE)
        )
        val value = patterns.firstNotNullOfOrNull { it.find(line)?.groupValues?.getOrNull(1) }
            ?.lowercase()
        return when (value) {
            "on", "1" -> true
            "off", "0" -> false
            else -> null
        }
    }

    private fun isAllowedCommand(command: String): Boolean {
        if (command in setOf("0", "1", "2", "3", "4", "5", "s", "x1", "x2", "xa")) {
            return true
        }
        // Timer protocol: relay/action code followed by ':' and either 01..059 seconds
        // or 1..999 minutes, matching the existing Compose controller's format.
        return Regex("""[1-4]:(?:0[1-5]\d|0[1-9]|[1-9]\d{0,2})""").matches(command)
    }

    private fun disconnectWithStatus(message: String, expectedSocket: BluetoothSocket) {
        if (socket !== expectedSocket) return
        socket = null
        readerJob?.cancel()
        readerJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        scope.launch { runCatching { expectedSocket.close() } }
        _state.update {
            it.copy(
                connected = false,
                connecting = false,
                status = message,
                relay1State = null,
                relay2State = null
            )
        }
    }
}
