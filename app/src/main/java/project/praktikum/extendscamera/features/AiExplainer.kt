package project.praktikum.extendscamera.features

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

class AiExplainer {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun explainImage(imageFile: File, config: AiConfig): String =
        withContext(Dispatchers.IO) {
            if (config.apiKey.isBlank()) {
                throw IllegalStateException(
                    "API Key untuk ${config.provider.displayName} belum diisi di Setting."
                )
            }
            if (config.modelName.isBlank()) {
                throw IllegalStateException(
                    "ID Model untuk ${config.provider.displayName} belum diisi di Setting."
                )
            }
            if (!config.baseUrl.startsWith("https://") && !config.baseUrl.startsWith("http://")) {
                throw IllegalStateException(
                    "Base URL tidak valid. Harus diawali https:// atau http://."
                )
            }

            val base64Image = encodeCompressedJpeg(imageFile, maxDimension = 1024, quality = 80)

            try {
                when (config.provider) {
                    AiProvider.GEMINI -> callGemini(base64Image, config)
                    AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(base64Image, config)
                    AiProvider.CLAUDE -> callClaude(base64Image, config)
                }
            } catch (e: IllegalArgumentException) {
                throw RuntimeException("URL endpoint tidak valid: ${e.message}")
            }
        }

    private fun callGemini(base64Image: String, config: AiConfig): String {
        val cleanModel = config.modelName.removePrefix("models/").trim()
        val endpoint = "${config.baseUrl.trimEnd('/')}/$cleanModel:generateContent"

        val payload = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().apply {
                    put(JSONObject().put("text", config.customPrompt))
                    put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", base64Image)
                    }))
                })
            ))
        }

        val request = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", config.apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val body = executeRequest(request)
        val candidates = JSONObject(body).optJSONArray("candidates")
            ?: throw RuntimeException("Respons Gemini tidak berisi kandidat jawaban.")
        if (candidates.length() == 0) {
            throw RuntimeException("Gemini tidak mengembalikan jawaban.")
        }

        val parts = candidates.getJSONObject(0)
            .optJSONObject("content")
            ?.optJSONArray("parts")
            ?: throw RuntimeException("Format respons Gemini tidak sesuai.")

        return buildString {
            for (i in 0 until parts.length()) {
                val text = parts.getJSONObject(i).optString("text")
                if (text.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append(text.trim())
                }
            }
        }.ifBlank { throw RuntimeException("Jawaban teks dari Gemini kosong.") }
    }

    private fun callOpenAiCompatible(base64Image: String, config: AiConfig): String {
        val dataUrl = "data:image/jpeg;base64,$base64Image"

        val contentArray = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "text")
                put("text", config.customPrompt)
            })
            put(JSONObject().apply {
                put("type", "image_url")
                put("image_url", JSONObject().put("url", dataUrl))
            })
        }

        val payload = JSONObject().apply {
            put("model", config.modelName.trim())
            put("messages", JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", contentArray)
                }
            ))
        }

        val request = Request.Builder()
            .url(config.baseUrl.trim())
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val body = executeRequest(request)
        val choices = JSONObject(body).optJSONArray("choices")
            ?: throw RuntimeException("Respons tidak memiliki field choices.")
        if (choices.length() == 0) {
            throw RuntimeException("Provider tidak mengembalikan jawaban.")
        }

        val rawContent = choices.getJSONObject(0)
            .optJSONObject("message")
            ?.opt("content")

        return when (rawContent) {
            is String -> rawContent.trim()
            is JSONArray -> buildString {
                for (i in 0 until rawContent.length()) {
                    val item = rawContent.optJSONObject(i) ?: continue
                    val text = item.optString("text")
                    if (text.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(text.trim())
                    }
                }
            }
            else -> ""
        }.ifBlank { throw RuntimeException("Jawaban teks dari provider kosong.") }
    }

    private fun callClaude(base64Image: String, config: AiConfig): String {
        val contentArray = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "image")
                put("source", JSONObject().apply {
                    put("type", "base64")
                    put("media_type", "image/jpeg")
                    put("data", base64Image)
                })
            })
            put(JSONObject().apply {
                put("type", "text")
                put("text", config.customPrompt)
            })
        }

        val payload = JSONObject().apply {
            put("model", config.modelName.trim())
            put("max_tokens", 1024)
            put("messages", JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", contentArray)
                }
            ))
        }

        val request = Request.Builder()
            .url(config.baseUrl.trim())
            .addHeader("x-api-key", config.apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val body = executeRequest(request)
        val content = JSONObject(body).optJSONArray("content")
            ?: throw RuntimeException("Format respons Claude tidak sesuai.")

        return buildString {
            for (i in 0 until content.length()) {
                val item = content.getJSONObject(i)
                if (item.optString("type") == "text") {
                    val text = item.optString("text")
                    if (text.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(text.trim())
                    }
                }
            }
        }.ifBlank { throw RuntimeException("Jawaban teks dari Claude kosong.") }
    }

    private fun executeRequest(request: Request): String =
        client.newCall(request).execute().use { response ->
            val bodyString = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw RuntimeException("API error (${response.code}): $bodyString")
            }
            bodyString
        }

    private fun encodeCompressedJpeg(file: File, maxDimension: Int, quality: Int): String {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOptions)

        var sampleSize = 1
        while (boundsOptions.outWidth / sampleSize > maxDimension ||
            boundsOptions.outHeight / sampleSize > maxDimension
        ) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
            ?: throw IllegalStateException("Gagal membaca file foto.")

        return try {
            ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
                Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            }
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}