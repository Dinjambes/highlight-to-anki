package com.koboanki.sync.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

sealed class GeminiModelsFetchResult {
    data class Success(val models: List<GeminiModelOption>) : GeminiModelsFetchResult()
    data class Failure(val message: String, val isInvalidKey: Boolean = false) : GeminiModelsFetchResult()
}

@Serializable
private data class GeminiModelsListDto(
    val models: List<GeminiModelDto> = emptyList(),
)

@Serializable
private data class GeminiModelDto(
    val name: String = "",
    val displayName: String = "",
    val description: String = "",
    val supportedGenerationMethods: List<String> = emptyList(),
)

/**
 * Lightweight connectivity & metadata client for:
 *  - Checking Cloudflare Worker health / overload / per-device rate-limit status (`GET /health`)
 *  - Verifying a user's Gemini API key and listing available `generateContent` models
 *
 * Translation message building and response parsing will be added in Step 3b.
 */
class TranslationGatewayClient {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkWorkerStatus(
        workerBaseUrl: String,
        deviceId: String,
    ): LlmServiceStatus = withContext(Dispatchers.IO) {
        val cleaned = workerBaseUrl.trim().trimEnd('/')
        if (cleaned.isEmpty()) {
            return@withContext LlmServiceStatus.NotConfigured(
                "Built-in translation service is not configured in this build. Switch to Advanced mode with your own Gemini API key.",
            )
        }
        if (!cleaned.startsWith("https://") && !cleaned.startsWith("http://")) {
            return@withContext LlmServiceStatus.NotConfigured(
                "Built-in translation service URL is invalid in this build. Switch to Advanced mode with your own Gemini API key.",
            )
        }

        try {
            val conn = (URL("$cleaned/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-Device-Id", deviceId)
            }
            try {
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val retryAfter = conn.getHeaderField("Retry-After")
                LlmStatusParser.parseWorkerResponse(status, body, retryAfter)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            LlmServiceStatus.Error("Could not reach translation service: ${e.message ?: "network error"}")
        }
    }

    suspend fun fetchAvailableGeminiModels(apiKey: String): GeminiModelsFetchResult =
        withContext(Dispatchers.IO) {
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isEmpty()) {
                return@withContext GeminiModelsFetchResult.Failure("Save a Gemini API key first.")
            }

            try {
                val conn = (URL(GEMINI_MODELS_ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("x-goog-api-key", trimmedKey)
                }
                try {
                    val status = conn.responseCode
                    val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                    if (status == 400 || status == 401 || status == 403) {
                        return@withContext GeminiModelsFetchResult.Failure(
                            message = "Invalid or unauthorized Gemini API key (HTTP $status).",
                            isInvalidKey = true,
                        )
                    }
                    if (status == 429) {
                        return@withContext GeminiModelsFetchResult.Failure(
                            message = "Gemini API rate limit reached (HTTP 429). Try again shortly.",
                        )
                    }
                    if (status == 503) {
                        return@withContext GeminiModelsFetchResult.Failure(
                            message = "Gemini API is temporarily overloaded (HTTP 503).",
                        )
                    }
                    if (status !in 200..299) {
                        return@withContext GeminiModelsFetchResult.Failure(
                            message = "Gemini API returned HTTP $status.",
                        )
                    }

                    val dto = json.decodeFromString<GeminiModelsListDto>(body)
                    val options = dto.models
                        .filter { "generateContent" in it.supportedGenerationMethods }
                        .map { m ->
                            val cleanId = m.name.removePrefix("models/")
                            GeminiModelOption(
                                id = cleanId,
                                displayName = m.displayName.ifBlank { cleanId },
                                description = m.description.take(80),
                            )
                        }
                        .filter { it.id.startsWith("gemini-") }
                        .distinctBy { it.id }
                        .sortedBy { it.id }

                    if (options.isEmpty()) {
                        GeminiModelsFetchResult.Failure("No Gemini generateContent models returned for this key.")
                    } else {
                        GeminiModelsFetchResult.Success(options)
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                GeminiModelsFetchResult.Failure(
                    "Could not reach Gemini API: ${e.message ?: "network error"}",
                )
            }
        }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 8_000
        private const val GEMINI_MODELS_ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100"
    }
}
