
package ir.example.hooma.ui.esp32

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

private val HOOMA_SPP_UUID: UUID =
    UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

@SuppressLint("MissingPermission")
@Composable
fun ESP32ControlDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val adapter = remember {
        context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: BluetoothAdapter.getDefaultAdapter()
    }

    val writeMutex = remember { Mutex() }

    var device by remember {
        mutableStateOf<BluetoothDevice?>(null)
    }

    var socket by remember {
        mutableStateOf<BluetoothSocket?>(null)
    }

    var readerJob by remember {
        mutableStateOf<Job?>(null)
    }

    var connected by remember {
        mutableStateOf(false)
    }

    var connecting by remember {
        mutableStateOf(false)
    }

    var permissionGranted by remember {
        mutableStateOf(false)
    }

    var autoConnectEnabled by remember {
        mutableStateOf(true)
    }

    var refreshVersion by remember {
        mutableIntStateOf(0)
    }

    var status by remember {
        mutableStateOf("در حال آماده‌سازی بلوتوث...")
    }

    var lastCommand by remember {
        mutableStateOf("هنوز فرمانی ارسال نشده است.")
    }

    var lastResponse by remember {
        mutableStateOf("هنوز پاسخی از ESP32 دریافت نشده است.")
    }

    var hasDeviceResponse by remember {
        mutableStateOf(false)
    }

    var connectedAt by remember {
        mutableStateOf(0L)
    }

    var lastResponseAt by remember {
        mutableStateOf(0L)
    }

    var relay1State by remember {
        mutableStateOf<Boolean?>(null)
    }

    var relay2State by remember {
        mutableStateOf<Boolean?>(null)
    }

    // Timer settings
    var timerRelay by remember {
        mutableIntStateOf(1)
    }

    var timerTurnOn by remember {
        mutableStateOf(true)
    }

    var timerInSeconds by remember {
        mutableStateOf(false)
    }

    var timerValue by remember {
        mutableStateOf("10")
    }

    fun hasBluetoothPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            permissionGranted = granted

            if (granted) {
                refreshVersion++
            } else {
                status = "مجوز اتصال بلوتوث داده نشد."
            }
        }

    val enableBluetoothLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode ==  Activity.RESULT_OK) {
                refreshVersion++
            } else {
                status = "روشن کردن بلوتوث لغو شد."
            }
        }

    fun refreshDevice() {
        try {
            if (!hasBluetoothPermission()) {
                status = "مجوز بلوتوث لازم است."
                return
            }

            if (adapter == null) {
                status = "بلوتوث در این دستگاه در دسترس نیست."
                return
            }

            if (!adapter.isEnabled) {
                status = "بلوتوث خاموش است؛ درخواست روشن کردن ارسال شد."

                enableBluetoothLauncher.launch(
                    Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                )
                return
            }

            val foundDevice = adapter.bondedDevices.firstOrNull {
                it.name == "HOOMA-ESP32"
            }

            device = foundDevice

            if (foundDevice == null) {
                status = "HOOMA-ESP32 پیدا نشد. ابتدا آن را با گوشی Pair کن."
            } else {
                status = "ماژول پیدا شد: ${foundDevice.name}"
            }

        } catch (e: Exception) {
            status = "خطا در جست‌وجوی ماژول: ${e.message}"
        }
    }

    fun requestPermissionAndRefresh() {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !hasBluetoothPermission()
        ) {
            permissionLauncher.launch(
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            permissionGranted = true
            refreshVersion++
        }
    }

    fun parseRelayState(line: String, relayNumber: Int): Boolean? {
        val patterns = listOf(
            Regex(
                """(?:relay|رله)\s*0?$relayNumber\s*[:=]\s*(on|off|1|0)\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """\br$relayNumber\s*[:=]\s*(on|off|1|0)\b""",
                RegexOption.IGNORE_CASE
            )
        )

        val value = patterns.firstNotNullOfOrNull { pattern ->
            pattern.find(line)?.groupValues?.getOrNull(1)
        }?.lowercase()

        return when (value) {
            "on", "1" -> true
            "off", "0" -> false
            else -> null
        }
    }

    fun handleIncomingLine(rawLine: String) {
        val line = rawLine.trim()

        if (line.isEmpty()) return

        lastResponse = line
        lastResponseAt = System.currentTimeMillis()
        hasDeviceResponse = true

        parseRelayState(line, 1)?.let {
            relay1State = it
        }

        parseRelayState(line, 2)?.let {
            relay2State = it
        }
    }

    fun closeCurrentConnection(
        message: String,
        disableAutoConnect: Boolean = false
    ) {
        if (disableAutoConnect) {
            autoConnectEnabled = false
        }

        val oldSocket = socket

        socket = null
        connected = false
        connecting = false
        hasDeviceResponse = false

        relay1State = null
        relay2State = null

        readerJob?.cancel()
        readerJob = null

        runCatching {
            oldSocket?.close()
        }

        status = message
    }

    suspend fun connectOnce() {
        val selectedDevice = device ?: return

        if (connecting || connected) return

        if (!hasBluetoothPermission()) {
            status = "مجوز بلوتوث موجود نیست."
            return
        }

        connecting = true
        status = "در حال اتصال به HOOMA-ESP32..."

        try {
            val newSocket = withContext(Dispatchers.IO) {
                var firstError: Exception? = null

                // First try: secure Bluetooth SPP
                try {
                    val secureSocket =
                        selectedDevice.createRfcommSocketToServiceRecord(
                            HOOMA_SPP_UUID
                        )

                    secureSocket.connect()

                    if (!secureSocket.isConnected) {
                        throw IOException("Secure socket is not connected")
                    }

                    return@withContext secureSocket

                } catch (e: Exception) {
                    firstError = e
                }

                // Second try: insecure Bluetooth SPP
                try {
                    val insecureSocket =
                        selectedDevice.createInsecureRfcommSocketToServiceRecord(
                            HOOMA_SPP_UUID
                        )

                    insecureSocket.connect()

                    if (!insecureSocket.isConnected) {
                        throw IOException("Insecure socket is not connected")
                    }

                    insecureSocket

                } catch (e: Exception) {
                    throw IOException(
                        "اتصال امن و غیرامن ناموفق بود. " +
                                "خطای اول: ${firstError?.message}؛ " +
                                "خطای دوم: ${e.message}",
                        e
                    )
                }
            }

            socket = newSocket
            connected = true
            connectedAt = System.currentTimeMillis()
            lastResponseAt = connectedAt
            hasDeviceResponse = false

            status = "سوکت متصل شد؛ در انتظار پاسخ ESP32..."

            readerJob?.cancel()

            readerJob = scope.launch(Dispatchers.IO) {
                val input = newSocket.inputStream
                val buffer = ByteArray(512)
                val pending = StringBuilder()

                try {
                    while (isActive) {
                        val count = input.read(buffer)

                        if (count < 0) {
                            throw IOException("ارتباط از سمت ESP32 بسته شد.")
                        }

                        val received = String(
                            buffer,
                            0,
                            count,
                            Charsets.UTF_8
                        )

                        for (character in received) {
                            if (character == '\n' || character == '\r') {
                                val completeLine = pending.toString().trim()
                                pending.clear()

                                if (completeLine.isNotEmpty()) {
                                    handleIncomingLine(completeLine)
                                }
                            } else {
                                pending.append(character)
                            }
                        }

                        // Also process partial responses without waiting
                        // for a newline character.
                        if (pending.isNotEmpty()) {
                            handleIncomingLine(pending.toString())
                        }

                        if (pending.length > 512) {
                            pending.clear()
                        }
                    }

                } catch (e: CancellationException) {
                    throw e

                } catch (e: Exception) {
                    if (isActive && socket === newSocket) {
                        socket = null
                        connected = false
                        hasDeviceResponse = false

                        relay1State = null
                        relay2State = null

                        status = "ارتباط قطع شد: ${e.message}"

                        runCatching {
                            newSocket.close()
                        }
                    }
                }
            }

        } catch (e: Exception) {
            connected = false
            socket = null
            status = "اتصال ناموفق بود: ${e.message}"

        } finally {
            connecting = false
        }
    }

    suspend fun sendCommand(
        command: String,
        showStatus: Boolean = true
    ) {
        val currentSocket = socket

        if (currentSocket == null || !connected) {
            if (showStatus) {
                status = "اتصال برقرار نیست؛ فرمان ارسال نشد."
            }
            return
        }

        try {
            writeMutex.withLock {
                withContext(Dispatchers.IO) {
                    if (!currentSocket.isConnected) {
                        throw IOException("Bluetooth socket is disconnected.")
                    }

                    val output = currentSocket.outputStream
                    val data = "$command\n".toByteArray(Charsets.UTF_8)

                    output.write(data)
                    output.flush()
                }
            }

            if (showStatus) {
                lastCommand = command
                status = "فرمان $command ارسال شد."
            }

        } catch (e: Exception) {
            closeCurrentConnection(
                "ارسال ناموفق بود؛ اتصال قطع شد: ${e.message}"
            )
        }
    }

    // Initial permission request
    LaunchedEffect(Unit) {
        requestPermissionAndRefresh()
    }

    // Refresh paired devices after permission or Bluetooth changes
    LaunchedEffect(refreshVersion) {
        if (permissionGranted) {
            refreshDevice()
        }
    }

    // Automatic connection and heartbeat.
    // The ESP32 must answer the "s" command over Bluetooth.
    LaunchedEffect(device, permissionGranted, autoConnectEnabled) {
        if (
            device == null ||
            !permissionGranted ||
            !autoConnectEnabled
        ) {
            return@LaunchedEffect
        }

        while (isActive && autoConnectEnabled && device != null) {
            if (!connected) {
                if (!connecting) {
                    connectOnce()
                }

                if (!connected) {
                    delay(5000)
                }
            } else {
                // Ask the ESP32 for its current relay status.
                sendCommand("s", showStatus = false)

                delay(6000)

                val latestActivity = maxOf(
                    connectedAt,
                    lastResponseAt
                )

                // No Bluetooth response for too long means the module
                // is no longer considered online.
                if (
                    connected &&
                    System.currentTimeMillis() - latestActivity > 16000
                ) {
                    closeCurrentConnection(
                        "پاسخی از ESP32 دریافت نشد؛ تلاش مجدد انجام می‌شود."
                    )
                    delay(1000)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            readerJob?.cancel()
            runCatching {
                socket?.close()
            }
        }
    }

    val connectionLabel = when {
        connected && hasDeviceResponse -> "آنلاین؛ پاسخ دریافت می‌شود"
        connected -> "اتصال برقرار؛ بررسی پاسخ..."
        connecting -> "در حال اتصال..."
        else -> "آفلاین"
    }

    val connectionColor = when {
        connected && hasDeviceResponse ->
            MaterialTheme.colorScheme.primary

        connected || connecting ->
            MaterialTheme.colorScheme.tertiary

        else ->
            MaterialTheme.colorScheme.error
    }

    val timerNumber = timerValue.toIntOrNull()

    val timerIsValid =
        timerNumber != null &&
                if (timerInSeconds) {
                    timerNumber in 1..59
                } else {
                    timerNumber in 1..999
                }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {

                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "HOOMA CONTROL",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = "کنترل هوشمند خانه",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = "مدیریت رله‌ها و زمان‌بندی دستگاه‌ها",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    TextButton(onClick = onDismiss) {
                        Text("بستن")
                    }
                }

                // Connection status
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor =
                            MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .background(
                                        connectionColor,
                                        CircleShape
                                    )
                            )

                            Spacer(Modifier.width(10.dp))

                            Text(
                                text = connectionLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(Modifier.weight(1f))

                            if (connecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        }

                        Text(
                            text = device?.name ?: "ماژول انتخاب نشده",
                            style = MaterialTheme.typography.bodyMedium
                        )

                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    requestPermissionAndRefresh()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("جست‌وجوی مجدد")
                            }

                            if (autoConnectEnabled) {
                                OutlinedButton(
                                    onClick = {
                                        closeCurrentConnection(
                                            "اتصال خودکار متوقف شد.",
                                            disableAutoConnect = true
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("توقف اتصال")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        autoConnectEnabled = true
                                        requestPermissionAndRefresh()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("اتصال مجدد")
                                }
                            }
                        }
                    }
                }

                // Relay controls
                Text(
                    text = "کنترل رله‌ها",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Relay 1
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "رله اول",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = when (relay1State) {
                                    true -> "روشن"
                                    false -> "خاموش"
                                    null -> "نامشخص"
                                },
                                color = when (relay1State) {
                                    true -> MaterialTheme.colorScheme.primary
                                    false -> MaterialTheme.colorScheme.onSurfaceVariant
                                    null -> MaterialTheme.colorScheme.tertiary
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )

                            Button(
                                onClick = {
                                    scope.launch {
                                        sendCommand("1")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("روشن")
                            }

                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sendCommand("2")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("خاموش")
                            }
                        }
                    }

                    // Relay 2
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "رله دوم",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = when (relay2State) {
                                    true -> "روشن"
                                    false -> "خاموش"
                                    null -> "نامشخص"
                                },
                                color = when (relay2State) {
                                    true -> MaterialTheme.colorScheme.primary
                                    false -> MaterialTheme.colorScheme.onSurfaceVariant
                                    null -> MaterialTheme.colorScheme.tertiary
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )

                            Button(
                                onClick = {
                                    scope.launch {
                                        sendCommand("3")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("روشن")
                            }

                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sendCommand("4")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("خاموش")
                            }
                        }
                    }
                }

                // Both relays
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "کنترل هم‌زمان",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        sendCommand("5")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("روشن کردن هر دو")
                            }

                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sendCommand("0")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("خاموش کردن هر دو")
                            }
                        }
                    }
                }

                HorizontalDivider()

                // Timer section
                Text(
                    text = "زمان‌بندی خودکار",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor =
                            MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            "۱. انتخاب رله",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = timerRelay == 1,
                                onClick = { timerRelay = 1 },
                                label = { Text("رله اول") }
                            )

                            FilterChip(
                                selected = timerRelay == 2,
                                onClick = { timerRelay = 2 },
                                label = { Text("رله دوم") }
                            )
                        }

                        Text(
                            "۲. انتخاب عملکرد",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = timerTurnOn,
                                onClick = { timerTurnOn = true },
                                label = { Text("روشن شود") }
                            )

                            FilterChip(
                                selected = !timerTurnOn,
                                onClick = { timerTurnOn = false },
                                label = { Text("خاموش شود") }
                            )
                        }

                        Text(
                            "۳. تعیین زمان",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        OutlinedTextField(
                            value = timerValue,
                            onValueChange = { value ->
                                if (
                                    value.length <= 3 &&
                                    value.all { it.isDigit() }
                                ) {
                                    timerValue = value
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("مدت زمان") },
                            suffix = {
                                Text(
                                    if (timerInSeconds) "ثانیه" else "دقیقه"
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            )
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = !timerInSeconds,
                                onClick = { timerInSeconds = false },
                                label = { Text("دقیقه") }
                            )

                            FilterChip(
                                selected = timerInSeconds,
                                onClick = { timerInSeconds = true },
                                label = { Text("ثانیه") }
                            )
                        }

                        Text(
                            text = if (timerInSeconds) {
                                "محدوده مجاز: ۱ تا ۵۹ ثانیه"
                            } else {
                                "محدوده مجاز: ۱ تا ۹۹۹ دقیقه"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        val timerCommandCode = when {
                            timerRelay == 1 && timerTurnOn -> "1"
                            timerRelay == 1 && !timerTurnOn -> "2"
                            timerRelay == 2 && timerTurnOn -> "3"
                            else -> "4"
                        }

                        val timerDuration = if (timerInSeconds) {
                            "0$timerValue"
                        } else {
                            timerValue
                        }

                        Button(
                            onClick = {
                                scope.launch {
                                    sendCommand(
                                        "$timerCommandCode:$timerDuration"
                                    )
                                }
                            },
                            enabled = connected && timerIsValid,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("ثبت زمان‌بندی روی ESP32")
                        }

                        Text(
                            "توجه: طبق فریمور فعلی، برای هر رله یک تایمر فعال در نظر گرفته شده است؛ زمان‌بندی جدید همان رله می‌تواند قبلی را جایگزین کند.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Cancel timers
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "لغو زمان‌بندی",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sendCommand("x1")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("لغو رله ۱")
                            }

                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        sendCommand("x2")
                                    }
                                },
                                enabled = connected,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("لغو رله ۲")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    sendCommand("xa")
                                }
                            },
                            enabled = connected,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("لغو همه زمان‌بندی‌ها")
                        }
                    }
                }

                // Communication monitor
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor =
                            MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "مانیتور ارتباط",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            "آخرین فرمان",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            lastCommand,
                            style = MaterialTheme.typography.bodyMedium
                        )

                        HorizontalDivider()

                        Text(
                            "آخرین پاسخ ESP32",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            lastResponse,
                            style = MaterialTheme.typography.bodyMedium
                        )

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    sendCommand("s")
                                }
                            },
                            enabled = connected,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("دریافت وضعیت فعلی از ESP32")
                        }
                    }
                }

                Text(
                    "اتصال خودکار و بررسی وضعیت تا زمانی فعال است که این پنجره باز باشد.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
