package ir.example.hooma.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Demo-only controller. It never connects to Bluetooth or operates physical relays. */
class SimulatedDeviceController {
    private val states = ConcurrentHashMap<String, Boolean>().apply {
        put("room_light", false)
        put("desk_light", false)
    }
    private val timers = ConcurrentHashMap<String, Job>()
    private val scope = CoroutineScope(Dispatchers.Default)

    fun knownDevices(): String = "دستگاه‌های آزمایشی: چراغ اتاق (room_light)، چراغ میز (desk_light)."

    fun status(deviceId: String): String {
        val state = states[deviceId] ?: return "دستگاه آزمایشی با شناسه $deviceId پیدا نشد."
        return "$deviceId در حالت ${if (state) "روشن" else "خاموش"} است. (شبیه‌سازی)"
    }

    fun setState(deviceId: String, on: Boolean): String {
        if (!states.containsKey(deviceId)) return "دستگاه $deviceId در فهرست آزمایشی وجود ندارد."
        states[deviceId] = on
        return "در شبیه‌سازی، $deviceId ${if (on) "روشن" else "خاموش"} شد. هیچ رله واقعی کنترل نشد."
    }

    fun schedule(deviceId: String, on: Boolean, delaySeconds: Long): String {
        if (!states.containsKey(deviceId)) return "دستگاه $deviceId در فهرست آزمایشی وجود ندارد."
        if (delaySeconds !in 1..86_400) return "زمان‌بندی باید بین ۱ تا ۸۶۴۰۰ ثانیه باشد."
        timers.remove(deviceId)?.cancel()
        timers[deviceId] = scope.launch {
            delay(delaySeconds * 1_000)
            setState(deviceId, on)
            timers.remove(deviceId)
        }
        return "زمان‌بندی آزمایشی ثبت شد: $deviceId پس از $delaySeconds ثانیه ${if (on) "روشن" else "خاموش"} می‌شود. تا وقتی فرایند برنامه فعال باشد."
    }

    fun cancelTimer(deviceId: String): String {
        val job = timers.remove(deviceId) ?: return "برای $deviceId زمان‌بندی فعالی ثبت نشده است."
        job.cancel()
        return "زمان‌بندی $deviceId لغو شد. (شبیه‌سازی)"
    }

    fun executeTool(name: String, args: JSONObject): String = when (name) {
        "list_devices" -> knownDevices()
        "get_device_status" -> status(args.optString("device_id"))
        "set_device_state" -> setState(
            args.optString("device_id"),
            args.optString("state").equals("on", ignoreCase = true)
        )
        "cancel_device_timer" -> cancelTimer(args.optString("device_id"))
        "schedule_device_state" -> schedule(
            args.optString("device_id"),
            args.optString("state").equals("on", ignoreCase = true),
            args.optLong("delay_seconds", -1)
        )
        else -> "ابزار ناشناخته است: $name"
    }
}
