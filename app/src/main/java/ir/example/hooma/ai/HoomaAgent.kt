package ir.example.hooma.ai

import org.json.JSONArray
import org.json.JSONObject

/** A single tool executor keeps model decisions separate from Bluetooth transport. */
fun interface HoomaToolExecutor {
    suspend fun executeTool(name: String, args: JSONObject): String
}

data class ChatTurn(val role: String, val content: String)

class HoomaAgent(
    private val client: OpenAiResponsesClient,
    private val devices: HoomaToolExecutor
) {
    suspend fun send(userText: String, previousTurns: List<ChatTurn>): String {
        val input = JSONArray()
        previousTurns.takeLast(16).forEach { turn ->
            input.put(JSONObject().put("role", turn.role).put("content", turn.content))
        }
        input.put(JSONObject().put("role", "user").put("content", userText))

        val tools = buildTools()
        val instructions = """
            تو دستیار فارسی خانه هوشمند HOOMA هستی. واضح و کوتاه فارسی پاسخ بده.
            دو دستگاه در دسترس داری: room_light (چراغ اتاق، رله ۱) و desk_light (چراغ میز، رله ۲).
            برای اجرای فرمان واقعی حتماً از ابزارهای تعریف‌شده استفاده کن؛ خودت عدد یا متن خام بلوتوث تولید یا ارسال نکن.
            برای روشن/خاموش کردن یک دستگاه از set_device_state استفاده کن. برای هر دو دستگاه از set_all_devices_state استفاده کن.
            برای تایمر از schedule_device_state استفاده کن و واحد را دقیقاً seconds یا minutes بفرست.
            برای لغو تایمر یک دستگاه از cancel_device_timer و برای لغو همه تایمرها از cancel_all_device_timers استفاده کن. تایمر در خود ESP32 ثبت می‌شود، نه در حافظه چت.
            فقط بعد از نتیجه ابزار توضیح بده که فرمان ارسال یا وضعیت تأیید شده است. ارسال فرمان را با تأیید واقعی وضعیت اشتباه نگیر.
            اگر Bluetooth متصل نیست، کاربر را به اتصال HOOMA-ESP32 راهنمایی کن و ادعای اجرای فرمان نکن.
            اگر دستگاه یا رله مشخص نیست، قبل از اجرا سؤال روشن‌کننده بپرس.
            هرگز شناسه دستگاه جدید یا فرمان بلوتوث خارج از ابزارها اختراع نکن.
        """.trimIndent()

        repeat(MAX_TOOL_ROUNDS) {
            val response = client.createResponse(input, tools, instructions)
            val output = response.optJSONArray("output") ?: JSONArray()
            val calls = mutableListOf<JSONObject>()
            val responseText = extractText(output)

            for (i in 0 until output.length()) {
                val item = output.optJSONObject(i) ?: continue
                if (item.optString("type") == "function_call") calls += item
            }

            if (calls.isEmpty()) return responseText.ifBlank { "پاسخی از مدل دریافت نشد." }

            // Responses API continuation: include the model's tool-call items and tool outputs.
            for (i in 0 until output.length()) {
                output.optJSONObject(i)?.let { input.put(it) }
            }

            for (call in calls) {
                val name = call.optString("name")
                val callId = call.optString("call_id")
                val args = runCatching { JSONObject(call.optString("arguments", "{}")) }
                    .getOrElse { JSONObject() }
                val result = devices.executeTool(name, args)
                input.put(
                    JSONObject()
                        .put("type", "function_call_output")
                        .put("call_id", callId)
                        .put("output", result)
                )
            }
        }
        return "برای جلوگیری از اجرای زنجیره طولانی ابزارها، درخواست متوقف شد. لطفاً دستور را ساده‌تر بیان کن."
    }

    private fun extractText(output: JSONArray): String {
        val pieces = mutableListOf<String>()
        for (i in 0 until output.length()) {
            val item = output.optJSONObject(i) ?: continue
            if (item.optString("type") != "message") continue
            val content = item.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text") {
                    part.optString("text").takeIf { it.isNotBlank() }?.let(pieces::add)
                }
            }
        }
        return pieces.joinToString("\n")
    }

    private fun buildTools(): JSONArray = JSONArray().apply {
        put(functionTool(
            name = "list_devices",
            description = "فهرست دستگاه‌ها و رله‌های متصل به HOOMA را اعلام کن.",
            properties = JSONObject(),
            required = JSONArray()
        ))
        put(functionTool(
            name = "get_device_status",
            description = "وضعیت واقعی رله یک دستگاه را با درخواست s از ESP32 بررسی کن.",
            properties = JSONObject().put("device_id", deviceIdSchema()),
            required = JSONArray().put("device_id")
        ))
        put(functionTool(
            name = "set_device_state",
            description = "یک دستگاه را روشن یا خاموش کن: room_light چراغ اتاق و desk_light چراغ میز.",
            properties = JSONObject()
                .put("device_id", deviceIdSchema())
                .put("state", enumStringSchema("وضعیت موردنظر", "on", "off")),
            required = JSONArray().put("device_id").put("state")
        ))
        put(functionTool(
            name = "set_all_devices_state",
            description = "هر دو رله را با هم روشن یا خاموش کن.",
            properties = JSONObject().put("state", enumStringSchema("وضعیت هر دو رله", "on", "off")),
            required = JSONArray().put("state")
        ))
        put(functionTool(
            name = "schedule_device_state",
            description = "روی ESP32 زمان‌بندی روشن یا خاموش شدن یک رله را ثبت کن. seconds فقط ۱ تا ۵۹ و minutes از ۱ تا ۹۹۹.",
            properties = JSONObject()
                .put("device_id", deviceIdSchema())
                .put("state", enumStringSchema("عملکرد زمان‌بندی", "on", "off"))
                .put("duration_value", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 999))
                .put("duration_unit", enumStringSchema("واحد زمان", "seconds", "minutes")),
            required = JSONArray().put("device_id").put("state").put("duration_value").put("duration_unit")
        ))
        put(functionTool(
            name = "cancel_device_timer",
            description = "زمان‌بندی یک رله را در ESP32 لغو کن.",
            properties = JSONObject().put("device_id", deviceIdSchema()),
            required = JSONArray().put("device_id")
        ))
        put(functionTool(
            name = "cancel_all_device_timers",
            description = "همه زمان‌بندی‌های هر دو رله را در ESP32 لغو کن.",
            properties = JSONObject(),
            required = JSONArray()
        ))
    }

    private fun functionTool(
        name: String,
        description: String,
        properties: JSONObject,
        required: JSONArray
    ) = JSONObject()
        .put("type", "function")
        .put("name", name)
        .put("description", description)
        .put("parameters", JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", required)
            .put("additionalProperties", false))
        .put("strict", true)

    private fun deviceIdSchema() = JSONObject()
        .put("type", "string")
        .put("description", "شناسه دستگاه")
        .put("enum", JSONArray().put("room_light").put("desk_light"))

    private fun enumStringSchema(description: String, first: String, second: String) = JSONObject()
        .put("type", "string")
        .put("description", description)
        .put("enum", JSONArray().put(first).put(second))
}

private const val MAX_TOOL_ROUNDS = 3
