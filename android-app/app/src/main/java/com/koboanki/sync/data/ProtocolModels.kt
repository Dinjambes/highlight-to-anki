package com.koboanki.sync.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Shared network contract matching kobo-nickel/internal/protocol/protocol.go.
 */
object ProtocolConstants {
    const val DEVICE_KOBO = "kobo"
    const val DISCOVERY_MESSAGE = "KOBOSYNC_DISCOVER"
    const val DEFAULT_DISCOVERY_PORT = 45678
    const val DEFAULT_HTTP_PORT = 8080
    const val HIGHLIGHTS_ENDPOINT = "/highlights"
    const val HEALTH_ENDPOINT = "/health"
}

/**
 * A single highlight received from a Kobo e-reader.
 */
@Serializable
data class HighlightItem(
    val text: String,
    val annotation: String = "",
    val context: String = "",
    @SerialName("book_title")
    val bookTitle: String = "",
    @SerialName("created_at")
    val createdAt: String = "",
)

/**
 * JSON request body posted by Kobo clients to POST /highlights.
 */
@Serializable
data class HighlightsPayload(
    val device: String = ProtocolConstants.DEVICE_KOBO,
    val highlights: List<HighlightItem> = emptyList(),
)

/**
 * JSON response returned with HTTP 200 OK once highlights are durably stored.
 */
@Serializable
data class HighlightsResponse(
    val status: String = "ok",
    val received: Int,
)

/**
 * JSON response returned by GET /health.
 */
@Serializable
data class HealthResponse(
    val status: String = "ok",
)
