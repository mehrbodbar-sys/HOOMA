package ir.example.hooma.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class OpenAiResponsesClient(
    private val apiKey: String,
    private val model: String = "gpt-6-luna"
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun createResponse(input: JSONArray, tools: JSONArray, instructions: String): JSONObject =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("model", model)
                .put("instructions", instructions)
                .put("input", input)
                .put("tools", tools)
                .put("tool_choice", "auto")
                .put("store", false)

            val request = Request.Builder()
                .url("https://api.openai.com/v1/responses")
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            http.newCall(request).execute().use { response ->
                val responseText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = try {
                        JSONObject(responseText).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) { null }
                    throw IOException(message?.takeIf { it.isNotBlank() }
                        ?: "خطای API با کد ${response.code}")
                }
                JSONObject(responseText)
            }
        }
}
