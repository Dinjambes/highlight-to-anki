package com.koboanki.sync.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Typed status/error outcomes for Cloudflare Worker & Gemini API checks
 * (reused later when Step 3b adds translation prompt/response handling).
 */
sealed class LlmServiceStatus {
    data object Idle : LlmServiceStatus()
    data object Checking : LlmServiceStatus()

    data class Online(
        val model: String,
        val perMinuteLimit: Int? = null,
        val perDayLimit: Int? = null,
        val remainingMinute: Int? = null,
        val remainingDay: Int? = null,
    ) : LlmServiceStatus()

    data class Overloaded(
        val message: String,
        val retryAfterSeconds: Int? = null,
    ) : LlmServiceStatus()

    data class RateLimited(
        val message: String,
        val retryAfterSeconds: Int? = null,
        val window: String? = null,
    ) : LlmServiceStatus()

    data class NotConfigured(val message: String) : LlmServiceStatus()
    data class InvalidApiKey(val message: String) : LlmServiceStatus()
    data class NotImplemented(val message: String) : LlmServiceStatus()
    data class Error(val message: String) : LlmServiceStatus()
}

@Serializable
internal data class WorkerHealthDto(
    val status: String = "",
    val model: String = "",
    val limits: WorkerLimitsDto? = null,
    val remaining: WorkerRemainingDto? = null,
)

@Serializable
internal data class WorkerLimitsDto(
    @SerialName("per_device_per_minute") val perDevicePerMinute: Int? = null,
    @SerialName("per_device_per_day") val perDevicePerDay: Int? = null,
)

@Serializable
internal data class WorkerRemainingDto(
    val minute: Int? = null,
    val day: Int? = null,
)

@Serializable
internal data class WorkerErrorDto(
    val error: String = "",
    val status: String = "",
    val window: String? = null,
    val message: String = "",
    @SerialName("retry_after_seconds") val retryAfterSeconds: Int? = null,
)

/**
 * Pure-Kotlin parser converting Cloudflare Worker HTTP status codes, JSON error
 * bodies, and Retry-After headers into user-friendly [LlmServiceStatus] values.
 */
object LlmStatusParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseWorkerResponse(
        statusCode: Int,
        body: String,
        retryAfterHeader: String? = null,
    ): LlmServiceStatus {
        if (statusCode == 200) {
            val dto = runCatching { json.decodeFromString<WorkerHealthDto>(body) }.getOrNull()
            return LlmServiceStatus.Online(
                model = dto?.model?.ifBlank { GeminiModelCatalog.DEFAULT_MODEL_ID }
                    ?: GeminiModelCatalog.DEFAULT_MODEL_ID,
                perMinuteLimit = dto?.limits?.perDevicePerMinute,
                perDayLimit = dto?.limits?.perDevicePerDay,
                remainingMinute = dto?.remaining?.minute,
                remainingDay = dto?.remaining?.day,
            )
        }

        val errDto = runCatching { json.decodeFromString<WorkerErrorDto>(body) }.getOrNull()
        val retryAfter = errDto?.retryAfterSeconds
            ?: retryAfterHeader?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val errorCode = errDto?.error?.lowercase().orEmpty()
        val serverMsg = errDto?.message?.trim().orEmpty()

        return when {
            statusCode == 429 || errorCode == "rate_limited" -> LlmServiceStatus.RateLimited(
                message = serverMsg.ifBlank {
                    val waitHint = retryAfter?.let { " Try again in ${formatDuration(it)}." } ?: ""
                    "You hit the per-device rate limit.$waitHint Switch to Advanced mode with your own Gemini API key for higher limits."
                },
                retryAfterSeconds = retryAfter,
                window = errDto?.window,
            )

            errorCode == "not_configured" -> LlmServiceStatus.NotConfigured(
                serverMsg.ifBlank { "Worker is missing its GEMINI_API_KEY secret." },
            )

            statusCode == 503 || errorCode == "overloaded" -> LlmServiceStatus.Overloaded(
                message = serverMsg.ifBlank {
                    "The built-in translation service is currently overloaded. Please try again later or switch to Advanced mode with your own Gemini API key."
                },
                retryAfterSeconds = retryAfter,
            )

            statusCode == 401 || statusCode == 403 -> LlmServiceStatus.InvalidApiKey(
                serverMsg.ifBlank { "API key rejected (HTTP $statusCode)." },
            )

            statusCode == 501 || errorCode == "not_implemented" -> LlmServiceStatus.NotImplemented(
                serverMsg.ifBlank { "Worker translation handler is not implemented yet." },
            )

            else -> LlmServiceStatus.Error(
                serverMsg.ifBlank { "Worker returned HTTP $statusCode." },
            )
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds < 60) return "${seconds}s"
        val minutes = seconds / 60
        if (minutes < 60) return "${minutes}m"
        val hours = minutes / 60
        val remMin = minutes % 60
        return if (remMin == 0) "${hours}h" else "${hours}h ${remMin}m"
    }
}
