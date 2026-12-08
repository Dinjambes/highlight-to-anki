package com.koboanki.sync.llm

import com.koboanki.sync.BuildConfig
import kotlinx.serialization.Serializable

/**
 * Selects how highlights will be translated once prompt/response handling is
 * wired in Step 3b.
 */
@Serializable
enum class TranslationMode {
    /** Calls the shared Cloudflare Worker proxy (no API key required; per-device rate limits). */
    SIMPLE_WORKER,

    /** Calls the Google Gemini API directly using the user's Keystore-encrypted API key. */
    ADVANCED_GEMINI_KEY,
}

data class GeminiModelOption(
    val id: String,
    val displayName: String,
    val description: String = "",
)

object GeminiModelCatalog {
    const val AI_STUDIO_API_KEY_URL = "https://aistudio.google.com/apikey"
    val DEFAULT_WORKER_URL: String = BuildConfig.DEFAULT_WORKER_URL
    const val DEFAULT_MODEL_ID = "gemini-3.5-flash-lite"

    /**
     * Built-in curated presets shown before/without refreshing live models from
     * the Gemini API. Users can also tap "Verify & Load Models" or enter a custom ID.
     */
    val defaultPresets: List<GeminiModelOption> = listOf(
        GeminiModelOption(
            id = "gemini-3.5-flash-lite",
            displayName = "Gemini 3.5 Flash-Lite",
            description = "Fastest, lowest cost / highest free quota",
        ),
        GeminiModelOption(
            id = "gemini-3.5-flash",
            displayName = "Gemini 3.5 Flash",
            description = "Balanced speed & translation quality",
        ),
        GeminiModelOption(
            id = "gemini-3.8-flash",
            displayName = "Gemini 3.8 Flash",
            description = "Higher intelligence Flash model for idioms & nuance",
        ),
        GeminiModelOption(
            id = "gemini-2.5-flash-lite",
            displayName = "Gemini 2.5 Flash-Lite (legacy)",
            description = "Prior-user accounts only",
        ),
    )
}
