package com.gaurishankar.pantheon.proofshield.adaptive

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Strict, bounded binary codec for encrypted learned-adapter persistence. */
object ProviderAdapterCodec {
    private const val MAGIC = 0x50534132 // PSA2
    private const val VERSION = 3
    private const val LEGACY_VERSION = 2
    private const val MAX_ADAPTERS = 64
    private const val MAX_ENDPOINTS = 64
    private const val MAX_FORMATS = 16
    private const val MAX_FIELDS = 16
    private const val MAX_SCHEMA_PATHS = 128
    private const val MAX_REVISIONS = 8

    fun encode(values: List<LearnedProviderAdapter>): ByteArray = ByteArrayOutputStream().use { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            val bounded = values.takeLast(MAX_ADAPTERS)
            out.writeInt(bounded.size)
            bounded.forEach { writeAdapter(out, it) }
        }
        bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): List<LearnedProviderAdapter> = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == MAGIC) { "provider adapter registry magic mismatch" }
        val version = input.readInt()
        require(version in LEGACY_VERSION..VERSION) { "unsupported provider adapter registry version" }
        val count = boundedCount(input.readInt(), MAX_ADAPTERS, "adapter")
        val result = List(count) { readAdapter(input, version) }
        require(input.read() == -1) { "unexpected provider adapter registry tail" }
        result
    }

    private fun writeAdapter(out: DataOutputStream, value: LearnedProviderAdapter) {
        writeString(out, value.id, 64)
        writeKey(out, value.key)
        out.writeInt(value.status.ordinal)
        val endpoints = value.endpoints.entries.toList().takeLast(MAX_ENDPOINTS)
        out.writeInt(endpoints.size)
        endpoints.forEach { (pattern, evidence) ->
            writeString(out, pattern, 256)
            writeString(out, evidence.method, 16)
            out.writeInt(evidence.format.ordinal)
            out.writeLong(evidence.observations.coerceAtLeast(0L))
            out.writeLong(evidence.correlatedResponses.coerceIn(0L, evidence.observations.coerceAtLeast(0L)))
            out.writeLong(evidence.lastSeenMs.coerceAtLeast(0L))
        }
        val formats = value.formats.take(MAX_FORMATS)
        out.writeInt(formats.size)
        formats.forEach { out.writeInt(it.ordinal) }
        writeMetrics(out, value.metrics.bounded())
        writeConfidence(out, value.confidence)
        out.writeLong(value.version.coerceAtLeast(1L))
        out.writeLong(value.createdAtMs.coerceAtLeast(0L))
        out.writeLong(value.lastSeenMs.coerceAtLeast(0L))
        writeFieldHypotheses(out, value.fieldHypotheses)
        writeSchemaTypes(out, value.schemaTypes)
        writeRevisionHistory(out, value.revisionHistory)
    }

    private fun readAdapter(input: DataInputStream, formatVersion: Int): LearnedProviderAdapter {
        val id = readString(input, 64)
        val key = readKey(input)
        val status = ProviderAdapterStatus.entries.getOrElse(input.readInt()) { ProviderAdapterStatus.DEGRADED }
        val endpointCount = boundedCount(input.readInt(), MAX_ENDPOINTS, "endpoint")
        val endpoints = linkedMapOf<String, EndpointEvidence>()
        repeat(endpointCount) {
            val pattern = readString(input, 256)
            val method = readString(input, 16)
            val format = ObservedPayloadFormat.entries.getOrElse(input.readInt()) { ObservedPayloadFormat.METADATA_ONLY }
            val observations = input.readLong().coerceAtLeast(0L)
            val correlated = input.readLong().coerceAtLeast(0L).coerceAtMost(observations)
            val lastSeenMs = input.readLong().coerceAtLeast(0L)
            endpoints[pattern] = EndpointEvidence(
                pathPattern = pattern,
                method = method,
                format = format,
                observations = observations,
                correlatedResponses = correlated,
                lastSeenMs = lastSeenMs
            ).bounded()
        }
        val formatCount = boundedCount(input.readInt(), MAX_FORMATS, "format")
        val formats = linkedSetOf<ObservedPayloadFormat>()
        repeat(formatCount) {
            formats += ObservedPayloadFormat.entries.getOrElse(input.readInt()) { ObservedPayloadFormat.METADATA_ONLY }
        }
        val metrics = readMetrics(input).bounded()
        val confidence = readConfidence(input)
        val adapterVersion = input.readLong().coerceAtLeast(1L)
        val createdAtMs = input.readLong().coerceAtLeast(0L)
        val lastSeenMs = input.readLong().coerceAtLeast(0L)
        val fieldHypotheses = if (formatVersion >= VERSION) readFieldHypotheses(input) else emptyMap()
        val schemaTypes = if (formatVersion >= VERSION) readSchemaTypes(input) else emptyMap()
        val revisions = if (formatVersion >= VERSION) readRevisionHistory(input) else emptyList()
        return LearnedProviderAdapter(
            id = id.ifBlank { key.stableId() },
            key = key.sanitized(),
            status = status,
            endpoints = endpoints,
            formats = formats,
            fieldHypotheses = fieldHypotheses,
            schemaTypes = schemaTypes,
            metrics = metrics,
            confidence = confidence,
            version = adapterVersion,
            createdAtMs = createdAtMs,
            lastSeenMs = lastSeenMs,
            revisionHistory = revisions
        )
    }

    private fun writeKey(out: DataOutputStream, key: ProviderFingerprintKey) {
        val clean = key.sanitized()
        writeString(out, clean.topLevelOrigin, 512)
        writeString(out, clean.frameOrigin, 512)
        writeString(out, clean.certificateDigest, 128)
        writeString(out, clean.scriptClusterDigest, 128)
        writeString(out, clean.protocolSignature, 256)
    }

    private fun readKey(input: DataInputStream) = ProviderFingerprintKey(
        topLevelOrigin = readString(input, 512),
        frameOrigin = readString(input, 512),
        certificateDigest = readString(input, 128),
        scriptClusterDigest = readString(input, 128),
        protocolSignature = readString(input, 256)
    )

    private fun writeFieldHypotheses(out: DataOutputStream, values: Map<CanonicalField, FieldHypothesis>) {
        val bounded = values.entries.take(MAX_FIELDS)
        out.writeInt(bounded.size)
        bounded.forEach { (field, hypothesis) ->
            val clean = hypothesis.bounded()
            out.writeInt(field.ordinal)
            writeString(out, clean.path, 512)
            out.writeDouble(clean.lexicalScore)
            out.writeDouble(clean.typeScore)
            out.writeDouble(clean.behavioralScore)
            out.writeDouble(clean.reconciliationScore)
            out.writeLong(clean.observations)
            out.writeLong(clean.contradictions)
            out.writeDouble(clean.confidence)
        }
    }

    private fun readFieldHypotheses(input: DataInputStream): Map<CanonicalField, FieldHypothesis> {
        val count = boundedCount(input.readInt(), MAX_FIELDS, "field")
        val result = linkedMapOf<CanonicalField, FieldHypothesis>()
        repeat(count) {
            val field = CanonicalField.entries.getOrElse(input.readInt()) { CanonicalField.ROUND_ID }
            val hypothesis = FieldHypothesis(
                path = readString(input, 512),
                canonicalField = field,
                lexicalScore = boundedDouble(input.readDouble()),
                typeScore = boundedDouble(input.readDouble()),
                behavioralScore = boundedDouble(input.readDouble()),
                reconciliationScore = boundedDouble(input.readDouble()),
                observations = input.readLong().coerceAtLeast(0L),
                contradictions = input.readLong().coerceAtLeast(0L),
                confidence = boundedDouble(input.readDouble())
            ).bounded()
            result[field] = hypothesis
        }
        return result
    }

    private fun writeSchemaTypes(out: DataOutputStream, values: Map<String, String>) {
        val bounded = values.entries.toList().takeLast(MAX_SCHEMA_PATHS)
        out.writeInt(bounded.size)
        bounded.forEach { (path, type) ->
            writeString(out, path, 512)
            writeString(out, type, 48)
        }
    }

    private fun readSchemaTypes(input: DataInputStream): Map<String, String> {
        val count = boundedCount(input.readInt(), MAX_SCHEMA_PATHS, "schema")
        val result = linkedMapOf<String, String>()
        repeat(count) { result[readString(input, 512)] = readString(input, 48) }
        return result
    }

    private fun writeRevisionHistory(out: DataOutputStream, values: List<ProviderAdapterRevision>) {
        val bounded = values.takeLast(MAX_REVISIONS)
        out.writeInt(bounded.size)
        bounded.forEach { value ->
            out.writeLong(value.version.coerceAtLeast(1L))
            out.writeInt(value.status.ordinal)
            out.writeDouble(value.overallConfidence.coerceIn(0.0, 1.0))
            out.writeBoolean(value.validationGatesPassed)
            out.writeInt(value.endpointPatterns.coerceAtLeast(0))
            out.writeLong(value.completeRounds.coerceAtLeast(0L))
            out.writeLong(value.reconciledRounds.coerceAtLeast(0L))
            out.writeLong(value.contradictions.coerceAtLeast(0L))
            out.writeLong(value.criticalSchemaDrifts.coerceAtLeast(0L))
            out.writeLong(value.lastSeenMs.coerceAtLeast(0L))
            writeString(out, value.reason, 96)
        }
    }

    private fun readRevisionHistory(input: DataInputStream): List<ProviderAdapterRevision> {
        val count = boundedCount(input.readInt(), MAX_REVISIONS, "revision")
        return List(count) {
            ProviderAdapterRevision(
                version = input.readLong().coerceAtLeast(1L),
                status = ProviderAdapterStatus.entries.getOrElse(input.readInt()) { ProviderAdapterStatus.DEGRADED },
                overallConfidence = boundedDouble(input.readDouble()),
                validationGatesPassed = input.readBoolean(),
                endpointPatterns = input.readInt().coerceAtLeast(0),
                completeRounds = input.readLong().coerceAtLeast(0L),
                reconciledRounds = input.readLong().coerceAtLeast(0L),
                contradictions = input.readLong().coerceAtLeast(0L),
                criticalSchemaDrifts = input.readLong().coerceAtLeast(0L),
                lastSeenMs = input.readLong().coerceAtLeast(0L),
                reason = readString(input, 96)
            )
        }
    }

    private fun writeMetrics(out: DataOutputStream, value: AdapterEvidenceMetrics) {
        out.writeLong(value.endpointObservations)
        out.writeLong(value.repeatedEndpointObservations)
        out.writeLong(value.stableFieldObservations)
        out.writeLong(value.requestResponseCorrelations)
        out.writeLong(value.completeRounds)
        out.writeLong(value.reconciledRounds)
        out.writeLong(value.stableSchemaObservations)
        out.writeLong(value.contradictions)
        out.writeLong(value.criticalSchemaDrifts)
        out.writeLong(value.unsupportedObservations)
    }

    private fun readMetrics(input: DataInputStream) = AdapterEvidenceMetrics(
        endpointObservations = input.readLong(),
        repeatedEndpointObservations = input.readLong(),
        stableFieldObservations = input.readLong(),
        requestResponseCorrelations = input.readLong(),
        completeRounds = input.readLong(),
        reconciledRounds = input.readLong(),
        stableSchemaObservations = input.readLong(),
        contradictions = input.readLong(),
        criticalSchemaDrifts = input.readLong(),
        unsupportedObservations = input.readLong()
    )

    private fun writeConfidence(out: DataOutputStream, value: AdapterConfidence) {
        out.writeDouble(value.endpointRecurrence.coerceIn(0.0, 1.0))
        out.writeDouble(value.stableSemanticFields.coerceIn(0.0, 1.0))
        out.writeDouble(value.requestResponseCorrelation.coerceIn(0.0, 1.0))
        out.writeDouble(value.roundReconstruction.coerceIn(0.0, 1.0))
        out.writeDouble(value.balanceReconciliation.coerceIn(0.0, 1.0))
        out.writeDouble(value.schemaStability.coerceIn(0.0, 1.0))
        out.writeDouble(value.contradictionPenalty.coerceIn(0.0, 1.0))
        out.writeDouble(value.overall.coerceIn(0.0, 1.0))
        out.writeBoolean(value.mandatoryValidationGatesPassed)
    }

    private fun readConfidence(input: DataInputStream) = AdapterConfidence(
        endpointRecurrence = boundedDouble(input.readDouble()),
        stableSemanticFields = boundedDouble(input.readDouble()),
        requestResponseCorrelation = boundedDouble(input.readDouble()),
        roundReconstruction = boundedDouble(input.readDouble()),
        balanceReconciliation = boundedDouble(input.readDouble()),
        schemaStability = boundedDouble(input.readDouble()),
        contradictionPenalty = boundedDouble(input.readDouble()),
        overall = boundedDouble(input.readDouble()),
        mandatoryValidationGatesPassed = input.readBoolean()
    )

    private fun writeString(out: DataOutputStream, value: String, maxChars: Int) {
        val bytes = value.take(maxChars).toByteArray(Charsets.UTF_8)
        require(bytes.size <= 4096) { "provider adapter string too large" }
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readString(input: DataInputStream, maxChars: Int): String {
        val size = input.readInt()
        require(size in 0..4096) { "invalid provider adapter string length" }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return bytes.toString(Charsets.UTF_8).take(maxChars)
    }

    private fun boundedCount(value: Int, max: Int, label: String): Int {
        require(value in 0..max) { "invalid provider adapter $label count" }
        return value
    }

    private fun boundedDouble(value: Double): Double = value.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
}
