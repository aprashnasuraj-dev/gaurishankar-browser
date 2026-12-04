package com.gaurishankar.pantheon

import com.gaurishankar.pantheon.proofshield.CanonicalEvent
import com.gaurishankar.pantheon.proofshield.CanonicalEventTaxonomy
import com.gaurishankar.pantheon.proofshield.CaptureLayer
import com.gaurishankar.pantheon.proofshield.EvidenceSource
import com.gaurishankar.pantheon.proofshield.PayloadKind
import com.gaurishankar.pantheon.proofshield.RawEvidence
import com.gaurishankar.pantheon.proofshield.WebSocketDirection
import com.gaurishankar.pantheon.proofshield.WebSocketMetadata

object ShieldEventEvidenceAdapter {
    fun adapt(event: ShieldEvent, journeyId: String, ring: ShieldRing): RawEvidence {
        val layer = when (ring) {
            ShieldRing.PRIME -> CaptureLayer.PRIME
            ShieldRing.ECHO -> CaptureLayer.ECHO
            ShieldRing.BEACON -> CaptureLayer.BEACON
        }
        val body = event.body?.toByteArray()
        val canonical = canonicalize(event, journeyId, ring)
        val priority = canonical.context.priority
        return RawEvidence(
            sourceEventId = event.sourceEventId.ifBlank { listOf(layer.name, event.type, event.requestId, event.roundId, event.timestampMs).joinToString("|") },
            type = event.type,
            layer = layer,
            url = event.url,
            requestId = event.requestId,
            suppliedSessionId = event.sessionId,
            suppliedJourneyId = event.journeyId.ifBlank { journeyId },
            suppliedFrameId = event.frameId,
            suppliedDocumentId = event.documentId,
            suppliedRoundId = event.roundId,
            suppliedRulesVersion = event.rulesVersion,
            timestampMs = event.timestampMs,
            payload = body,
            payloadKind = when (event.payloadKind.uppercase()) {
                "WEBSOCKET_TEXT" -> PayloadKind.WEBSOCKET_TEXT
                "WEBSOCKET_BINARY" -> PayloadKind.WEBSOCKET_BINARY
                "TEXT" -> PayloadKind.TEXT
                "METADATA_ONLY" -> PayloadKind.METADATA_ONLY
                else -> if (body == null) PayloadKind.NONE else PayloadKind.JSON
            },
            recognizedEndpoint = event.category in setOf("SPIN", "CONFIG", "ROUND", "SETTLEMENT"),
            captureUnavailable = event.captureUnavailable,
            captureLimited = event.captureLimited,
            priority = priority,
            websocket = if (event.type == "websocket_frame") WebSocketMetadata(
                direction = when (event.websocketDirection.uppercase()) {
                    "CLIENT_TO_SERVER" -> WebSocketDirection.CLIENT_TO_SERVER
                    "SERVER_TO_CLIENT" -> WebSocketDirection.SERVER_TO_CLIENT
                    else -> WebSocketDirection.UNKNOWN
                },
                opcode = event.websocketOpcode,
                payloadLength = event.websocketPayloadLength,
                payloadHash = event.websocketPayloadHash
            ) else null,
            attributes = buildMap {
                put("canonicalClass", canonical.javaClass.simpleName)
                put("canonicalLimitations", canonical.context.limitations.joinToString(",") { it.name })
                put("api", event.api)
                put("reason", event.reason)
                put("valid", event.valid.toString())
                put("topFrame", event.topFrame.toString())
                put("category", event.category)
                put("durationMs", event.durationMs.toString())
                put("extractionConfidence", event.extractionConfidence.toString())
                put("outcomeClass", event.outcomeClass)
                if (event.type == "websocket_frame") {
                    put("websocketHashedBytes", event.websocketHashedBytes.toString())
                    put("websocketHashComplete", event.websocketHashComplete.toString())
                    put("sensitiveRedacted", event.sensitiveRedacted.toString())
                }
                event.bet?.let { put("bet", it.toString()) }
                event.win?.let { put("win", it.toString()) }
            }
        )
    }


    fun canonicalize(event: ShieldEvent, journeyId: String, ring: ShieldRing): CanonicalEvent {
        val layer = when (ring) {
            ShieldRing.PRIME -> CaptureLayer.PRIME
            ShieldRing.ECHO -> CaptureLayer.ECHO
            ShieldRing.BEACON -> CaptureLayer.BEACON
        }
        val source = when (ring) {
            ShieldRing.PRIME -> EvidenceSource.PRIME
            ShieldRing.ECHO -> EvidenceSource.ECHO
            ShieldRing.BEACON -> EvidenceSource.BEACON
        }
        val payloadKind = when (event.payloadKind.uppercase()) {
            "WEBSOCKET_TEXT" -> PayloadKind.WEBSOCKET_TEXT
            "WEBSOCKET_BINARY" -> PayloadKind.WEBSOCKET_BINARY
            "TEXT" -> PayloadKind.TEXT
            "METADATA_ONLY" -> PayloadKind.METADATA_ONLY
            else -> if (event.body == null) PayloadKind.NONE else PayloadKind.JSON
        }
        val websocket = if (event.type == "websocket_frame") WebSocketMetadata(
            direction = when (event.websocketDirection.uppercase()) {
                "CLIENT_TO_SERVER" -> WebSocketDirection.CLIENT_TO_SERVER
                "SERVER_TO_CLIENT" -> WebSocketDirection.SERVER_TO_CLIENT
                else -> WebSocketDirection.UNKNOWN
            },
            opcode = event.websocketOpcode,
            payloadLength = event.websocketPayloadLength,
            payloadHash = event.websocketPayloadHash
        ) else null
        val eventId = event.sourceEventId.ifBlank {
            listOf(layer.name, event.type, event.requestId, event.roundId, event.timestampMs).joinToString("|")
        }
        return CanonicalEventTaxonomy.canonicalize(
            legacyType = event.type,
            eventId = eventId,
            sessionId = event.sessionId,
            journeyId = event.journeyId.ifBlank { journeyId },
            timestampMs = event.timestampMs,
            source = source,
            url = event.url,
            frameId = event.frameId,
            documentId = event.documentId,
            requestId = event.requestId,
            roundId = event.roundId,
            rulesVersion = event.rulesVersion,
            wager = event.bet,
            payout = event.win,
            balance = null,
            outcomeClass = event.outcomeClass,
            valid = event.valid,
            payloadKind = payloadKind,
            capturedBytes = event.body?.toByteArray()?.size ?: 0,
            payloadHash = event.websocketPayloadHash,
            websocket = websocket,
            durationMs = event.durationMs.takeIf { it >= 0L },
            reason = event.reason,
            declaredConfidence = event.extractionConfidence,
            captureUnavailable = event.captureUnavailable,
            captureLimited = event.captureLimited
        )
    }

}
