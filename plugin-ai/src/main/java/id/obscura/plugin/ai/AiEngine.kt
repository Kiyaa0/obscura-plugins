package id.obscura.plugin.ai

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

enum class AiProvider {
    GEMINI,
    OPENAI_COMPATIBLE,
}

enum class AiTask {
    SUMMARIZE,
    QA,
    POLISH,
}

data class AiConfig(
    val provider: AiProvider = AiProvider.GEMINI,
    val apiKey: String = "",
    val model: String = DEFAULT_GEMINI_MODEL,
    val customEndpoint: String = DEFAULT_OPENAI_ENDPOINT,
) {
    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
        const val DEFAULT_OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
    }
}

/**
 * Zero-SDK BYOK AI client using Android's built-in [HttpURLConnection] and [org.json].
 * Connects directly from the user's device to their chosen provider using their own API key.
 */
object AiEngine {
    private const val PREFS_NAME = "obscura_ai_byok_prefs"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model"
    private const val KEY_ENDPOINT = "endpoint"
    private const val MAX_INPUT_CHARS = 24_000

    @Volatile
    private var pdfBoxReady = false

    fun loadConfig(context: Context): AiConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val provider = runCatching {
            AiProvider.valueOf(prefs.getString(KEY_PROVIDER, AiProvider.GEMINI.name) ?: AiProvider.GEMINI.name)
        }.getOrDefault(AiProvider.GEMINI)
        val defaultModel = if (provider == AiProvider.GEMINI) AiConfig.DEFAULT_GEMINI_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
        return AiConfig(
            provider = provider,
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
            model = prefs.getString(KEY_MODEL, defaultModel)?.takeIf { it.isNotBlank() } ?: defaultModel,
            customEndpoint = prefs.getString(KEY_ENDPOINT, AiConfig.DEFAULT_OPENAI_ENDPOINT)
                ?.takeIf { it.isNotBlank() } ?: AiConfig.DEFAULT_OPENAI_ENDPOINT,
        )
    }

    fun saveConfig(context: Context, config: AiConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROVIDER, config.provider.name)
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_MODEL, config.model.trim())
            .putString(KEY_ENDPOINT, config.customEndpoint.trim())
            .apply()
    }

    fun ensurePdfBoxInit(context: Context) {
        if (!pdfBoxReady) {
            synchronized(this@AiEngine) {
                if (!pdfBoxReady) {
                    PDFBoxResourceLoader.init(context)
                    pdfBoxReady = true
                }
            }
        }
    }

    suspend fun extractPdfText(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            ensurePdfBoxInit(context)
            val input = context.contentResolver.openInputStream(uri) ?: error("Unable to open PDF")
            input.use { stream ->
                PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    val stripper = PDFTextStripper().apply {
                        startPage = 1
                        endPage = doc.numberOfPages.coerceAtMost(25)
                    }
                    stripper.getText(doc).trim()
                }
            }
        }
    }

    fun buildPrompt(task: AiTask, documentText: String, question: String): String {
        val clipped = documentText.trim().take(MAX_INPUT_CHARS)
        return when (task) {
            AiTask.SUMMARIZE -> "Ringkas isi dokumen berikut dalam Bahasa Indonesia yang jelas, terstruktur poin-poin penting, tanpa mengarang informasi di luar teks:\n\n$clipped"
            AiTask.QA -> "Jawab pertanyaan pengguna berikut secara akurat berdasarkan isi dokumen ini saja. Jika tidak ada di dokumen, katakan tidak disebutkan.\n\nPertanyaan: ${question.trim()}\n\nDokumen:\n$clipped"
            AiTask.POLISH -> "Rapikan ejaan, paragraf, dan keterbacaan teks hasil scan/dokumen berikut tanpa mengubah makna aslinya:\n\n$clipped"
        }
    }

    suspend fun runPrompt(
        config: AiConfig,
        task: AiTask,
        documentText: String,
        question: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(config.apiKey.isNotBlank()) { "API key is empty" }
            require(documentText.isNotBlank()) { "Document text is empty" }
            val prompt = buildPrompt(task, documentText, question)
            when (config.provider) {
                AiProvider.GEMINI -> callGemini(config, prompt)
                AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(config, prompt)
            }
        }
    }

    private fun callGemini(config: AiConfig, prompt: String): String {
        val model = config.model.trim().ifBlank { AiConfig.DEFAULT_GEMINI_MODEL }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val body = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", prompt)),
                ),
            ),
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", config.apiKey.trim())
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) error("HTTP $status: ${extractApiError(respText)}")
            parseGeminiResponse(respText)
        } finally {
            conn.disconnect()
        }
    }

    private fun callOpenAiCompatible(config: AiConfig, prompt: String): String {
        val endpoint = config.customEndpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT }
        val model = config.model.trim().ifBlank { AiConfig.DEFAULT_OPENAI_MODEL }
        val body = JSONObject()
            .put("model", model)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", prompt),
                ),
            )
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) error("HTTP $status: ${extractApiError(respText)}")
            parseOpenAiResponse(respText)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseGeminiResponse(json: String): String {
        val root = JSONObject(json)
        val candidates = root.optJSONArray("candidates") ?: error("No response candidates")
        val first = candidates.optJSONObject(0) ?: error("Empty candidate")
        val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: error("Empty content parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val t = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (t.isNotEmpty()) sb.append(t)
        }
        return sb.toString().trim().ifEmpty { error("Empty response text") }
    }

    internal fun parseOpenAiResponse(json: String): String {
        val root = JSONObject(json)
        val choices = root.optJSONArray("choices") ?: error("No response choices")
        val content = choices.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty().trim()
        return content.ifEmpty { error("Empty response message") }
    }

    private fun extractApiError(json: String): String = runCatching {
        JSONObject(json).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: json.take(180)
}
