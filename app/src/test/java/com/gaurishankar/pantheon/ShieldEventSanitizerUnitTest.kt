package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.ShieldEventSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldEventSanitizerUnitTest {
    @Test fun truncatesTextFramesToExactUtf8BoundWithoutChangingOriginalLength() {
        val source = "λ".repeat(200)
        val result = ShieldEventSanitizer.sanitize(
            ShieldEvent(type = "websocket_frame", payloadKind = "WEBSOCKET_TEXT", body = source, websocketPayloadLength = source.toByteArray().size)
        )
        assertTrue(result.body!!.toByteArray().size <= 256)
        assertEquals(source.toByteArray().size, result.websocketPayloadLength)
        assertTrue(result.captureLimited)
        assertFalse(result.websocketHashComplete)
    }

    @Test fun redactsCredentialsAndWithholdsUpstreamHash() {
        val result = ShieldEventSanitizer.sanitize(
            ShieldEvent(
                type = "websocket_frame",
                payloadKind = "WEBSOCKET_TEXT",
                body = "{\"roundId\":\"r1\",\"access_token\":\"secret-value\",\"bet\":2}",
                websocketPayloadLength = 64,
                websocketPayloadHash = "a".repeat(64),
                websocketHashedBytes = 64,
                websocketHashComplete = true
            )
        )
        assertTrue(result.sensitiveRedacted)
        assertTrue(result.body!!.contains("<redacted>"))
        assertFalse(result.body!!.contains("secret-value"))
        assertEquals("", result.websocketPayloadHash)
        assertEquals(0, result.websocketHashedBytes)
        assertFalse(result.websocketHashComplete)
    }

    @Test fun removesCompleteQuotedBearerValue() {
        val result = ShieldEventSanitizer.sanitize(
            ShieldEvent(
                type = "websocket_frame",
                payloadKind = "WEBSOCKET_TEXT",
                body = "{\"authorization\":\"Bearer do-not-retain\",\"roundId\":\"r2\"}",
                websocketPayloadLength = 61,
                websocketPayloadHash = "b".repeat(64),
                websocketHashedBytes = 61,
                websocketHashComplete = true
            )
        )
        assertTrue(result.sensitiveRedacted)
        assertFalse(result.body!!.contains("do-not-retain"))
        assertEquals("", result.websocketPayloadHash)
    }

    @Test fun rootStateRecordsOnlySanitizedWebsocketMetadata() {
        val sanitized = ShieldEventSanitizer.sanitize(
            ShieldEvent(
                type = "websocket_frame",
                payloadKind = "WEBSOCKET_TEXT",
                websocketDirection = "SERVER_TO_CLIENT",
                body = "{\"access_token\":\"must-not-survive\"}",
                websocketPayloadLength = 41,
                websocketPayloadHash = "c".repeat(64),
                websocketHashedBytes = 41,
                websocketHashComplete = true,
                timestampMs = 1234L
            )
        )
        val store = ShieldStateStore()
        store.websocketFrame(sanitized)

        val state = store.snapshot()
        assertEquals(1L, state.websocketFrames)
        assertEquals(1L, state.sensitiveWebsocketFrames)
        assertEquals(41, state.lastWebsocketFrameBytes)
        assertEquals("", state.lastWebsocketFrameHash)
        assertFalse(state.lastWebsocketHashComplete)
        assertEquals("SERVER_TO_CLIENT", state.lastWebsocketDirection)
        assertEquals("WEBSOCKET_TEXT", state.lastWebsocketPayloadKind)
        assertEquals(1234L, state.lastWebsocketFrameAtMs)
    }


    @Test fun withholdsTextHashWhenFrameExceedsRetainedPrefix() {
        val prefix = "x".repeat(256)
        val result = ShieldEventSanitizer.sanitize(
            ShieldEvent(
                type = "websocket_frame",
                payloadKind = "WEBSOCKET_TEXT",
                body = prefix,
                websocketPayloadLength = 900,
                websocketPayloadHash = "d".repeat(64),
                websocketHashedBytes = 900,
                websocketHashComplete = true,
                captureLimited = true
            )
        )
        assertEquals(900, result.websocketPayloadLength)
        assertEquals("", result.websocketPayloadHash)
        assertEquals(0, result.websocketHashedBytes)
        assertFalse(result.websocketHashComplete)
        assertTrue(result.captureLimited)
    }

    @Test fun websocketHealthResetsWhenJourneyStateResets() {
        val store = ShieldStateStore()
        store.websocketFrame(
            ShieldEvent(
                type = "websocket_frame",
                websocketPayloadLength = 128,
                websocketPayloadHash = "d".repeat(64),
                websocketHashComplete = true,
                timestampMs = 99L
            )
        )
        assertEquals(1L, store.snapshot().websocketFrames)

        store.resetForJourney(CaptureStatus.READY)
        val reset = store.snapshot()
        assertEquals(0L, reset.websocketFrames)
        assertEquals(0L, reset.sensitiveWebsocketFrames)
        assertEquals(0, reset.lastWebsocketFrameBytes)
        assertEquals("", reset.lastWebsocketFrameHash)
        assertEquals(0L, reset.lastWebsocketFrameAtMs)
    }


    @Test fun navigationClearsPageScopedEvidenceWithoutChangingEngineRing() {
        val store = ShieldStateStore()
        store.setRing(ShieldRing.ECHO, "Echo ready")
        store.navigation("https://one.example/game", 10L)
        store.websocketFrame(ShieldEvent(type = "websocket_frame", websocketPayloadLength = 12, timestampMs = 11L))
        store.financialClassification(com.gaurishankar.pantheon.proofshield.FinancialBucket.BALANCE_ONLY, 12L)
        store.partialRound(13L, setOf("win"))

        store.navigation("https://two.example/game", 20L)
        val state = store.snapshot()
        assertEquals(ShieldRing.ECHO, state.ring)
        assertEquals("https://two.example/game", state.activeUrl)
        assertEquals(0L, state.websocketFrames)
        assertEquals(0, state.balanceUpdates)
        assertEquals(0, state.partialRounds)
        assertEquals(com.gaurishankar.pantheon.proofshield.ProofGrade.P0_INCOMPLETE, state.proofGrade)
    }

    @Test fun binaryFramesNeverRetainBodyBytes() {
        val result = ShieldEventSanitizer.sanitize(
            ShieldEvent(type = "websocket_frame", payloadKind = "WEBSOCKET_BINARY", body = "must-not-survive", websocketPayloadLength = 900)
        )
        assertNull(result.body)
        assertEquals(900, result.websocketPayloadLength)
    }
}
