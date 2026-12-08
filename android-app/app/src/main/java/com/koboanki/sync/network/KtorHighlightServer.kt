package com.koboanki.sync.network

import android.util.Log
import com.koboanki.sync.data.HealthResponse
import com.koboanki.sync.data.HighlightsPayload
import com.koboanki.sync.data.HighlightsResponse
import com.koboanki.sync.data.ProtocolConstants
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

/**
 * Lightweight embedded Ktor CIO HTTP server hosting:
 *  - POST /highlights : persists incoming Kobo highlight batches and replies 200 OK
 *  - GET  /health     : simple reachability check
 */
class KtorHighlightServer(
    private val httpPort: Int,
    private val onHighlightsReceived: (payload: HighlightsPayload, sourceIp: String) -> Unit,
) {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    fun start() {
        if (server != null) return

        val engine = embeddedServer(CIO, port = httpPort, host = "0.0.0.0") {
            install(ContentNegotiation) {
                json(
                    Json {
                        ignoreUnknownKeys = true
                        encodeDefaults = true
                    },
                )
            }

            routing {
                get(ProtocolConstants.HEALTH_ENDPOINT) {
                    call.respond(HttpStatusCode.OK, HealthResponse(status = "ok"))
                }

                post(ProtocolConstants.HIGHLIGHTS_ENDPOINT) {
                    try {
                        val payload = call.receive<HighlightsPayload>()
                        val sourceIp = call.request.local.remoteAddress
                        Log.i(TAG, "Received ${payload.highlights.size} highlight(s) from $sourceIp")

                        // Durably persist before returning 200 OK so Kobo can safely
                        // advance its state.json checkpoint within NickelMenu's timeout.
                        onHighlightsReceived(payload, sourceIp)

                        call.respond(
                            HttpStatusCode.OK,
                            HighlightsResponse(status = "ok", received = payload.highlights.size),
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to parse /highlights payload", e)
                        call.respond(
                            HttpStatusCode.BadRequest,
                            mapOf("status" to "error", "message" to (e.message ?: "Invalid JSON payload")),
                        )
                    }
                }
            }
        }
        engine.start(wait = false)
        server = engine
    }

    fun stop() {
        runCatching { server?.stop(gracePeriodMillis = 300, timeoutMillis = 1500) }
        server = null
    }

    companion object {
        private const val TAG = "KtorHighlightServer"
    }
}
