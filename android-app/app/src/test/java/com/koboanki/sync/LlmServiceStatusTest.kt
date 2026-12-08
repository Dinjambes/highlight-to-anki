package com.koboanki.sync

import com.koboanki.sync.llm.LlmServiceStatus
import com.koboanki.sync.llm.LlmStatusParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmServiceStatusTest {

    @Test
    fun parsesHealthyWorkerResponse() {
        val body = """
            {
              "status": "ok",
              "model": "gemini-2.5-flash-lite",
              "limits": { "per_device_per_minute": 5, "per_device_per_day": 50 },
              "remaining": { "minute": 4, "day": 48 }
            }
        """.trimIndent()

        val status = LlmStatusParser.parseWorkerResponse(200, body)
        assertTrue(status is LlmServiceStatus.Online)
        val online = status as LlmServiceStatus.Online
        assertEquals("gemini-2.5-flash-lite", online.model)
        assertEquals(5, online.perMinuteLimit)
        assertEquals(50, online.perDayLimit)
        assertEquals(4, online.remainingMinute)
        assertEquals(48, online.remainingDay)
    }

    @Test
    fun parsesRateLimited429WithRetryAfter() {
        val body = """
            {
              "error": "rate_limited",
              "window": "minute",
              "retry_after_seconds": 42,
              "message": "Device rate limit reached"
            }
        """.trimIndent()

        val status = LlmStatusParser.parseWorkerResponse(429, body, retryAfterHeader = "42")
        assertTrue(status is LlmServiceStatus.RateLimited)
        val rl = status as LlmServiceStatus.RateLimited
        assertEquals(42, rl.retryAfterSeconds)
        assertEquals("minute", rl.window)
        assertEquals("Device rate limit reached", rl.message)
    }

    @Test
    fun parsesOverloaded503AndNotConfigured503Separately() {
        val overloaded = LlmStatusParser.parseWorkerResponse(
            statusCode = 503,
            body = """{"error":"overloaded","message":"Server busy"}""",
            retryAfterHeader = "120",
        )
        assertTrue(overloaded is LlmServiceStatus.Overloaded)
        assertEquals(120, (overloaded as LlmServiceStatus.Overloaded).retryAfterSeconds)

        val notConfigured = LlmStatusParser.parseWorkerResponse(
            statusCode = 503,
            body = """{"error":"not_configured","message":"Missing secret"}""",
        )
        assertTrue(notConfigured is LlmServiceStatus.NotConfigured)
    }

    @Test
    fun formatsRetryDurationsCleanly() {
        assertEquals("45s", LlmStatusParser.formatDuration(45))
        assertEquals("3m", LlmStatusParser.formatDuration(180))
        assertEquals("2h", LlmStatusParser.formatDuration(7200))
        assertEquals("1h 30m", LlmStatusParser.formatDuration(5400))
    }
}
