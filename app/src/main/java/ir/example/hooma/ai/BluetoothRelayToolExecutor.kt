package ir.example.hooma.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Maps AI tools to the exact numeric/text commands supported by the user's ESP32 firmware. */
class BluetoothRelayToolExecutor(
    private val bluetooth: HoomaBluetoothController
) : HoomaToolExecutor {
    override suspend fun executeTool(name: String, args: JSONObject): String = try {
        when (name) {
            "list_devices" ->
                "دستگاه‌های ثبت‌شده: چراغ اتاق (room_light، رله ۱) و چراغ میز (desk_light، رله ۲). " +
                    if (bluetooth.state.value.connected) "ESP32 متصل است." else "ESP32 در حال حاضر متصل نیست."

            "get_device_status" -> getDeviceStatus(args.optString("device_id"))

            "set_device_state" -> setDeviceState(
                deviceId = args.optString("device_id"),
                turnOn = args.optString("state").equals("on", ignoreCase = true)
            )

            "set_all_devices_state" -> setAllDevicesState(
                turnOn = args.optString("state").equals("on", ignoreCase = true)
            )

            "schedule_device_state" -> scheduleDeviceState(
                deviceId = args.optString("device_id"),
                turnOn = args.optString("state").equals("on", ignoreCase = true),
                durationValue = args.optInt("duration_value", -1),
                durationUnit = args.optString("duration_unit")
            )

            "cancel_device_timer" -> cancelDeviceTimer(args.optString("device_id"))

            "cancel_all_device_timers" -> cancelAllDeviceTimers()

            else -> "ابزار ناشناخته است: $name"
        }
    } catch (error: Exception) {
        "عملیات انجام نشد: ${error.message ?: "خطای نامشخص"}"
    }

    private suspend fun getDeviceStatus(deviceId: String): String {
        val relayNumber = relayNumber(deviceId)
            ?: return "شناسه دستگاه نامعتبر است. فقط room_light و desk_light پشتیبانی می‌شوند."
        ensureConnected()

        val before = bluetooth.state.value.lastResponseAt
        bluetooth.requestStatus()
        val received = withTimeoutOrNull(2_000) {
            bluetooth.state.first { it.lastResponseAt > before }
        } ?: return "درخواست وضعیت ارسال شد، اما پاسخ تازه‌ای از ESP32 دریافت نشد. آخرین پاسخ: ${bluetooth.state.value.lastResponse}"

        val relayState = if (relayNumber == 1) received.relay1State else received.relay2State
        return when (relayState) {
            true -> "${deviceName(deviceId)} روشن است؛ وضعیت از پاسخ ESP32 خوانده شد."
            false -> "${deviceName(deviceId)} خاموش است؛ وضعیت از پاسخ ESP32 خوانده شد."
            null -> "ESP32 پاسخ داد، اما قالب پاسخ برای تشخیص وضعیت رله $relayNumber شناخته‌شده نیست. آخرین پاسخ: ${received.lastResponse}"
        }
    }

    private suspend fun setDeviceState(deviceId: String, turnOn: Boolean): String {
        val relayNumber = relayNumber(deviceId)
            ?: return "شناسه دستگاه نامعتبر است. فقط room_light و desk_light پشتیبانی می‌شوند."
        ensureConnected()

        val command = when (relayNumber) {
            1 -> if (turnOn) "1" else "2"
            else -> if (turnOn) "3" else "4"
        }
        val before = bluetooth.state.value.lastResponseAt
        bluetooth.sendCommand(command)
        delay(250)
        try {
            bluetooth.sendCommand("s", updateUi = false)
        } catch (_: Exception) {
            // The action command was sent; the verification request can fail independently.
        }

        val confirmed = withTimeoutOrNull(1_800) {
            bluetooth.state.first { snapshot ->
                if (snapshot.lastResponseAt <= before) return@first false
                val actual = if (relayNumber == 1) snapshot.relay1State else snapshot.relay2State
                actual == turnOn
            }
        }

        return if (confirmed != null) {
            "تأیید شد: ${deviceName(deviceId)} ${if (turnOn) "روشن" else "خاموش"} است. پاسخ ESP32 وضعیت را تأیید کرد."
        } else {
            "فرمان $command به HOOMA-ESP32 ارسال شد، اما پاسخ قابل‌تشخیص برای تأیید وضعیت دریافت نشد. آخرین پاسخ: ${bluetooth.state.value.lastResponse}"
        }
    }

    private suspend fun setAllDevicesState(turnOn: Boolean): String {
        ensureConnected()
        val command = if (turnOn) "5" else "0"
        val before = bluetooth.state.value.lastResponseAt
        bluetooth.sendCommand(command)
        delay(250)
        try {
            bluetooth.sendCommand("s", updateUi = false)
        } catch (_: Exception) {
            // The action command was sent; the verification request can fail independently.
        }

        val confirmed = withTimeoutOrNull(1_800) {
            bluetooth.state.first { snapshot ->
                snapshot.lastResponseAt > before &&
                    snapshot.relay1State == turnOn &&
                    snapshot.relay2State == turnOn
            }
        }
        return if (confirmed != null) {
            "تأیید شد: هر دو رله ${if (turnOn) "روشن" else "خاموش"} هستند."
        } else {
            "فرمان کنترل هم‌زمان ($command) ارسال شد، اما وضعیت هر دو رله از پاسخ ESP32 تأیید نشد."
        }
    }

    private suspend fun scheduleDeviceState(
        deviceId: String,
        turnOn: Boolean,
        durationValue: Int,
        durationUnit: String
    ): String {
        val relayNumber = relayNumber(deviceId)
            ?: return "شناسه دستگاه نامعتبر است. فقط room_light و desk_light پشتیبانی می‌شوند."
        ensureConnected()

        val durationText = when (durationUnit) {
            "seconds" -> {
                if (durationValue !in 1..59) {
                    return "طبق پروتکل فعلی ESP32، زمان بر حسب ثانیه باید بین ۱ تا ۵۹ باشد."
                }
                "0$durationValue"
            }
            "minutes" -> {
                if (durationValue !in 1..999) {
                    return "زمان بر حسب دقیقه باید بین ۱ تا ۹۹۹ باشد."
                }
                durationValue.toString()
            }
            else -> return "واحد زمان نامعتبر است."
        }

        val commandCode = when (relayNumber) {
            1 -> if (turnOn) "1" else "2"
            else -> if (turnOn) "3" else "4"
        }
        val command = "$commandCode:$durationText"
        bluetooth.sendCommand(command)
        val unitLabel = if (durationUnit == "seconds") "ثانیه" else "دقیقه"
        return "فرمان زمان‌بندی $deviceId ارسال شد: ${durationValue} $unitLabel دیگر ${if (turnOn) "روشن" else "خاموش"} شود. برای اطمینان از ثبت تایمر، پاسخ/رفتار خود ESP32 باید بررسی شود."
    }

    private suspend fun cancelDeviceTimer(deviceId: String): String {
        val relayNumber = relayNumber(deviceId)
            ?: return "شناسه دستگاه نامعتبر است. فقط room_light و desk_light پشتیبانی می‌شوند."
        ensureConnected()
        val command = if (relayNumber == 1) "x1" else "x2"
        bluetooth.sendCommand(command)
        return "فرمان لغو زمان‌بندی ${deviceName(deviceId)} ($command) به ESP32 ارسال شد."
    }

    private suspend fun cancelAllDeviceTimers(): String {
        ensureConnected()
        bluetooth.sendCommand("xa")
        return "فرمان لغو همه زمان‌بندی‌ها (xa) به ESP32 ارسال شد."
    }

    private fun ensureConnected() {
        check(bluetooth.state.value.connected) {
            "HOOMA-ESP32 متصل نیست. ابتدا در صفحه HOOMA AI اتصال Bluetooth را برقرار کن."
        }
    }

    private fun relayNumber(deviceId: String): Int? = when (deviceId) {
        "room_light" -> 1
        "desk_light" -> 2
        else -> null
    }

    private fun deviceName(deviceId: String): String = when (deviceId) {
        "room_light" -> "چراغ اتاق"
        "desk_light" -> "چراغ میز"
        else -> deviceId
    }
}
