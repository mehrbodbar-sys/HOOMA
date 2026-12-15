package ir.example.hooma.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ir.example.hooma.ai.BluetoothRelayToolExecutor
import ir.example.hooma.ai.ChatTurn
import ir.example.hooma.ai.HoomaAgent
import ir.example.hooma.ai.HoomaBluetoothController
import ir.example.hooma.ai.OpenAiResponsesClient
import ir.example.hooma.ai.SecureApiKeyStore
import kotlinx.coroutines.launch

private data class UiMessage(val text: String, val fromUser: Boolean)

@Suppress("DEPRECATION")
@Composable
fun HoomaAiScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyStore = remember { SecureApiKeyStore(context) }
    val bluetooth = remember { HoomaBluetoothController(context) }
    val bluetoothState by bluetooth.state.collectAsState()
    val adapter = remember {
        context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: BluetoothAdapter.getDefaultAdapter()
    }

    var apiKeyInput by remember { mutableStateOf("") }
    var hasSavedKey by remember { mutableStateOf(keyStore.read() != null) }
    var messageInput by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("برای شروع، به HOOMA-ESP32 متصل شو.") }

    val messages = remember {
        mutableStateListOf(
            UiMessage(
                "سلام! من دستیار هوشمند HOOMA هستم. می‌توانم چراغ اتاق و چراغ میز را از طریق ESP32 کنترل کنم. ابتدا Bluetooth را متصل کن و سپس دستورت را بنویس یا با میکروفون بگو.",
                false
            )
        )
    }
    val history = remember { mutableListOf<ChatTurn>() }

    fun beginSocketConnection() {
        scope.launch {
            status = "در حال اتصال به HOOMA-ESP32..."
            try {
                status = bluetooth.connect()
            } catch (error: Exception) {
                status = error.message ?: "اتصال Bluetooth ناموفق بود."
            }
        }
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) beginSocketConnection()
        else status = "روشن کردن Bluetooth لغو شد."
    }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (adapter?.isEnabled == true) beginSocketConnection()
            else enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            status = "مجوز اتصال Bluetooth داده نشد."
        }
    }

    fun requestBluetoothConnection() {
        if (adapter == null) {
            status = "این گوشی آداپتور Bluetooth ندارد."
            return
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else if (!adapter.isEnabled) {
            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            beginSocketConnection()
        }
    }

    val speechIntent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "دستور خود را بگویید")
        }
    }
    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) messageInput = spoken
        }
    }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching { speechLauncher.launch(speechIntent) }
                .onFailure { status = "تشخیص گفتار در این دستگاه در دسترس نیست." }
        } else {
            status = "برای ورود صوتی، اجازه میکروفون لازم است."
        }
    }

    DisposableEffect(bluetooth) {
        onDispose { bluetooth.disconnect() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp)
    ) {
        Text("HOOMA AI", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("دستیار فارسی خانه هوشمند", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("اتصال به ESP32", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            if (bluetoothState.connected) "آنلاین · ${bluetoothState.deviceName}" else if (bluetoothState.connecting) "در حال اتصال..." else "آفلاین",
                            color = if (bluetoothState.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (bluetoothState.connecting) {
                        CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                    }
                }
                Text(bluetoothState.status, style = MaterialTheme.typography.bodySmall)
                Text(
                    "رله ۱: ${relayLabel(bluetoothState.relay1State)}    رله ۲: ${relayLabel(bluetoothState.relay2State)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { requestBluetoothConnection() },
                        enabled = !bluetoothState.connecting,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (bluetoothState.connected) "اتصال مجدد" else "اتصال به ماژول") }
                    OutlinedButton(
                        onClick = { bluetooth.disconnect() },
                        enabled = bluetoothState.connected,
                        modifier = Modifier.weight(1f)
                    ) { Text("قطع اتصال") }
                }
                Text("آخرین پاسخ ESP32: ${bluetoothState.lastResponse}", style = MaterialTheme.typography.labelSmall)
            }
        }

        Spacer(Modifier.height(10.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Column(Modifier.padding(12.dp)) {
                Text("کلید OpenAI API", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("sk-…") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            runCatching { keyStore.save(apiKeyInput) }
                                .onSuccess {
                                    apiKeyInput = ""
                                    hasSavedKey = true
                                    status = "کلید روی این دستگاه ذخیره شد."
                                }
                                .onFailure { status = it.message ?: "ذخیره کلید ناموفق بود." }
                        }
                    ) { Text("ذخیره کلید") }
                    OutlinedButton(
                        onClick = {
                            keyStore.clear()
                            apiKeyInput = ""
                            hasSavedKey = false
                            status = "کلید ذخیره‌شده پاک شد."
                        },
                        enabled = hasSavedKey
                    ) { Text("حذف کلید") }
                }
                Text(
                    if (hasSavedKey) "کلید ذخیره شده است؛ برای درخواست‌ها استفاده می‌شود." else "کلید جدید API را وارد و ذخیره کن.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(status, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(messages) { _, message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        color = if (message.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(0.90f)
                    ) {
                        Text(message.text, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            if (sending) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                        Text("  HOOMA در حال پردازش است…")
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = messageInput,
                onValueChange = { messageInput = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("مثلاً چراغ اتاق رو روشن کن") },
                enabled = !sending,
                maxLines = 3
            )
            TextButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        runCatching { speechLauncher.launch(speechIntent) }
                            .onFailure { status = "تشخیص گفتار در این دستگاه در دسترس نیست." }
                    } else {
                        microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = !sending
            ) { Text("🎙") }
            Button(
                onClick = {
                    val text = messageInput.trim()
                    if (text.isNotEmpty() && !sending) {
                        val apiKey = keyStore.read()
                        if (apiKey.isNullOrBlank()) {
                            status = "ابتدا کلید API را ذخیره کن."
                        } else {
                            messageInput = ""
                            messages.add(UiMessage(text, true))
                            sending = true
                            status = "در حال ارسال درخواست به HOOMA AI…"
                            scope.launch {
                                try {
                                    val agent = HoomaAgent(
                                        client = OpenAiResponsesClient(apiKey),
                                        devices = BluetoothRelayToolExecutor(bluetooth)
                                    )
                                    val answer = agent.send(text, history.toList())
                                    history.add(ChatTurn("user", text))
                                    history.add(ChatTurn("assistant", answer))
                                    messages.add(UiMessage(answer, false))
                                    status = if (bluetooth.state.value.connected) {
                                        "پردازش تمام شد · Bluetooth متصل است"
                                    } else {
                                        "پاسخ دریافت شد · ESP32 متصل نیست"
                                    }
                                } catch (error: Exception) {
                                    val safeMessage = error.message?.take(350) ?: "خطای ناشناخته"
                                    messages.add(UiMessage("خطا: $safeMessage", false))
                                    status = "ارتباط با OpenAI ناموفق بود. اینترنت و اعتبار API را بررسی کن."
                                } finally {
                                    sending = false
                                }
                            }
                        }
                    }
                },
                enabled = !sending && messageInput.isNotBlank()
            ) { Text("ارسال") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "پروتکل ESP32: 1/2 رله اول، 3/4 رله دوم، 5/0 هر دو، s وضعیت، x1/x2 لغو تایمر.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun relayLabel(value: Boolean?): String = when (value) {
    true -> "روشن"
    false -> "خاموش"
    null -> "نامشخص"
}

