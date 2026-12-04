package com.gaurishankar.pantheon.proofshield.adaptive

import java.net.URI
import java.util.LinkedHashMap

data class EndpointObservation(
    val url: String,
    val method: String = "UNKNOWN",
    val format: ObservedPayloadFormat = ObservedPayloadFormat.METADATA_ONLY,
    val requestResponseCorrelated: Boolean = false,
    val timestampMs: Long
)

/**
 * Bounded, deterministic provider-learning registry.
 *
 * It retains only structural metadata and evidence counters. Raw payloads, credentials, headers,
 * cookies, and complete query values never enter this component.
 */
class ProviderAdaptiveRegistry(
    private val maxAdapters: Int = 64,
    private val maxEndpointsPerAdapter: Int = 64,
    private val maxRevisionsPerAdapter: Int = 8,
    private val store: ProviderAdapterStore = InMemoryProviderAdapterStore(),
    private val flushEveryMutations: Int = 8,
    initialAdapters: List<LearnedProviderAdapter> = emptyList()
) {
    private data class Record(var current: LearnedProviderAdapter)

    private val records = object : LinkedHashMap<String, Record>(maxAdapters.coerceAtLeast(1), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Record>?): Boolean {
            return size > maxAdapters.coerceAtLeast(1)
        }
    }
    private var dirtyMutations = 0
    private var persistence = ProviderPersistenceSnapshot()

    init {
        val loaded = store.load()
        persistence = loaded.fold(
            onSuccess = { ProviderPersistenceSnapshot(healthy = true, message = "loaded", persistedAdapters = it.size) },
            onFailure = { ProviderPersistenceSnapshot(healthy = false, message = "load failed: ${it.javaClass.simpleName}: ${it.message.orEmpty().take(120)}") }
        )
        val seed = loaded.getOrDefault(emptyList()) + initialAdapters
        seed.takeLast(maxAdapters.coerceAtLeast(1)).forEach { adapter ->
            val cleanKey = adapter.key.sanitized()
            val cleanId = cleanKey.stableId()
            records[cleanId] = Record(adapter.copy(
                id = cleanId,
                key = cleanKey,
                endpoints = adapter.endpoints.entries.toList().takeLast(maxEndpointsPerAdapter.coerceAtLeast(1)).associate { it.toPair() },
                formats = adapter.formats.takeLastBounded(16),
                metrics = adapter.metrics.bounded(),
                revisionHistory = adapter.revisionHistory.takeLast(maxRevisionsPerAdapter.coerceAtLeast(1))
            ))
        }
        trimAdapters()
    }

    @Synchronized
    fun getOrCreate(key: ProviderFingerprintKey, timestampMs: Long): LearnedProviderAdapter {
        val clean = key.sanitized()
        val id = clean.stableId()
        val existing = records[id]
        if (existing != null) return existing.current
        val metrics = AdapterEvidenceMetrics()
        val confidence = ProviderConfidenceModel.calculate(metrics)
        val created = LearnedProviderAdapter(
            id = id,
            key = clean,
            status = ProviderConfidenceModel.status(metrics, confidence),
            metrics = metrics,
            confidence = confidence,
            version = 1L,
            createdAtMs = timestampMs.coerceAtLeast(0L),
            lastSeenMs = timestampMs.coerceAtLeast(0L)
        )
        records[id] = Record(created)
        trimAdapters()
        markDirty()
        return created
    }

    @Synchronized
    fun observeEndpoint(key: ProviderFingerprintKey, observation: EndpointObservation): LearnedProviderAdapter {
        val current = getOrCreate(key, observation.timestampMs)
        val pattern = normalizeEndpoint(observation.url)
        val endpoints = LinkedHashMap(current.endpoints)
        val previous = endpoints.remove(pattern)
        val nextEndpoint = EndpointEvidence(
            pathPattern = pattern,
            method = observation.method,
            format = observation.format,
            observations = (previous?.observations ?: 0L) + 1L,
            correlatedResponses = (previous?.correlatedResponses ?: 0L) + if (observation.requestResponseCorrelated) 1L else 0L,
            lastSeenMs = observation.timestampMs
        ).bounded()
        endpoints[pattern] = nextEndpoint
        while (endpoints.size > maxEndpointsPerAdapter.coerceAtLeast(1)) {
            endpoints.remove(endpoints.keys.first())
        }
        val metrics = current.metrics.bounded().copy(
            endpointObservations = current.metrics.endpointObservations + 1L,
            repeatedEndpointObservations = current.metrics.repeatedEndpointObservations + if (previous != null) 1L else 0L,
            requestResponseCorrelations = current.metrics.requestResponseCorrelations + if (observation.requestResponseCorrelated) 1L else 0L
        ).bounded()
        return revise(
            current = current,
            endpoints = endpoints,
            formats = (current.formats + observation.format).takeLastBounded(16),
            metrics = metrics,
            timestampMs = observation.timestampMs,
            reason = "endpoint observed"
        )
    }

    @Synchronized
    internal fun recordSemanticObservation(
        id: String,
        observation: ProviderSemanticObservation,
        timestampMs: Long
    ): LearnedProviderAdapter? {
        val current = records[id]?.current ?: return null
        val fields = LinkedHashMap(current.fieldHypotheses)
        observation.hypotheses.forEach { (field, candidate) ->
            val existing = fields[field]
            fields[field] = when {
                existing == null -> candidate.bounded()
                existing.path == candidate.path -> mergeHypothesis(existing, candidate)
                candidate.confidence > existing.confidence + 0.05 -> candidate.copy(
                    observations = candidate.observations + 1L,
                    contradictions = existing.contradictions + 1L
                ).bounded()
                else -> existing
            }
        }
        val schema = LinkedHashMap(current.schemaTypes)
        val scope = observation.scopedSchemaTypes.keys.firstOrNull()?.substringBefore("::")
        if (!scope.isNullOrBlank()) {
            schema.keys.filter { it.startsWith("$scope::") }.forEach(schema::remove)
        }
        observation.scopedSchemaTypes.forEach { (path, type) -> schema[path.take(512)] = type.take(48) }
        while (schema.size > 128) schema.remove(schema.keys.first())

        val isCritical = observation.drift.severity == SchemaDriftSeverity.CRITICAL
        val isWarning = observation.drift.severity == SchemaDriftSeverity.WARNING
        val contradictionDebt = when {
            isWarning -> current.metrics.contradictions + 2L
            observation.stableSchema && current.metrics.contradictions > 0L -> current.metrics.contradictions - 1L
            else -> current.metrics.contradictions
        }
        val criticalDriftDebt = when {
            isCritical -> current.metrics.criticalSchemaDrifts + 3L
            observation.stableSchema && current.metrics.criticalSchemaDrifts > 0L -> current.metrics.criticalSchemaDrifts - 1L
            else -> current.metrics.criticalSchemaDrifts
        }
        val metrics = current.metrics.copy(
            stableFieldObservations = current.metrics.stableFieldObservations + observation.stableFieldObservations.coerceAtLeast(0L),
            stableSchemaObservations = current.metrics.stableSchemaObservations + if (observation.stableSchema) 1L else 0L,
            contradictions = contradictionDebt,
            criticalSchemaDrifts = criticalDriftDebt
        ).bounded()
        return revise(
            current = current,
            endpoints = current.endpoints,
            formats = current.formats,
            metrics = metrics,
            timestampMs = timestampMs,
            reason = observation.drift.summary,
            fieldHypotheses = fields,
            schemaTypes = schema
        )
    }

    @Synchronized
    fun recordSemanticEvidence(id: String, stableFieldObservations: Long, stableSchema: Boolean, timestampMs: Long): LearnedProviderAdapter? {
        val current = records[id]?.current ?: return null
        val metrics = current.metrics.copy(
            stableFieldObservations = current.metrics.stableFieldObservations + stableFieldObservations.coerceAtLeast(0L),
            stableSchemaObservations = current.metrics.stableSchemaObservations + if (stableSchema) 1L else 0L
        ).bounded()
        return revise(current, current.endpoints, current.formats, metrics, timestampMs, "semantic evidence")
    }

    @Synchronized
    fun recordRound(id: String, reconciled: Boolean, timestampMs: Long): LearnedProviderAdapter? {
        val current = records[id]?.current ?: return null
        val metrics = current.metrics.copy(
            completeRounds = current.metrics.completeRounds + 1L,
            reconciledRounds = current.metrics.reconciledRounds + if (reconciled) 1L else 0L
        ).bounded()
        return revise(current, current.endpoints, current.formats, metrics, timestampMs, if (reconciled) "round reconciled" else "round completed")
    }

    @Synchronized
    fun recordContradiction(id: String, criticalSchemaDrift: Boolean, timestampMs: Long): LearnedProviderAdapter? {
        val current = records[id]?.current ?: return null
        val metrics = current.metrics.copy(
            contradictions = current.metrics.contradictions + if (criticalSchemaDrift) 0L else 1L,
            criticalSchemaDrifts = current.metrics.criticalSchemaDrifts + if (criticalSchemaDrift) 1L else 0L
        ).bounded()
        return revise(current, current.endpoints, current.formats, metrics, timestampMs, if (criticalSchemaDrift) "critical schema drift" else "contradiction")
    }

    @Synchronized
    fun recordUnsupported(id: String, timestampMs: Long): LearnedProviderAdapter? {
        val current = records[id]?.current ?: return null
        val metrics = current.metrics.copy(unsupportedObservations = current.metrics.unsupportedObservations + 1L).bounded()
        return revise(current, current.endpoints, current.formats, metrics, timestampMs, "unsupported observation")
    }

    @Synchronized fun adapter(id: String): LearnedProviderAdapter? = records[id]?.current
    @Synchronized fun all(): List<LearnedProviderAdapter> = records.values.map { it.current }
    @Synchronized fun history(id: String): List<ProviderAdapterRevision> = records[id]?.current?.revisionHistory.orEmpty()
    @Synchronized fun size(): Int = records.size

    @Synchronized
    fun clear(): Result<Unit> {
        records.clear()
        dirtyMutations = 0
        val result = store.clear()
        persistence = result.fold(
            onSuccess = { ProviderPersistenceSnapshot(healthy = true, message = "cleared", persistedAdapters = 0) },
            onFailure = { ProviderPersistenceSnapshot(healthy = false, message = "clear failed: ${it.javaClass.simpleName}: ${it.message.orEmpty().take(120)}") }
        )
        return result
    }

    @Synchronized
    fun flush(): Result<Unit> {
        if (dirtyMutations == 0) return Result.success(Unit)
        val snapshot = records.values.map { it.current }
        val result = store.save(snapshot)
        persistence = result.fold(
            onSuccess = {
                dirtyMutations = 0
                ProviderPersistenceSnapshot(healthy = true, message = "saved", persistedAdapters = snapshot.size)
            },
            onFailure = { ProviderPersistenceSnapshot(healthy = false, message = "save failed: ${it.javaClass.simpleName}: ${it.message.orEmpty().take(120)}", persistedAdapters = persistence.persistedAdapters) }
        )
        return result
    }

    @Synchronized fun persistenceSnapshot(): ProviderPersistenceSnapshot = persistence

    private fun revise(
        current: LearnedProviderAdapter,
        endpoints: Map<String, EndpointEvidence>,
        formats: Set<ObservedPayloadFormat>,
        metrics: AdapterEvidenceMetrics,
        timestampMs: Long,
        reason: String,
        fieldHypotheses: Map<CanonicalField, FieldHypothesis> = current.fieldHypotheses,
        schemaTypes: Map<String, String> = current.schemaTypes
    ): LearnedProviderAdapter {
        val confidence = ProviderConfidenceModel.calculate(metrics)
        val revision = ProviderAdapterRevision(
            version = current.version,
            status = current.status,
            overallConfidence = current.confidence.overall,
            validationGatesPassed = current.confidence.mandatoryValidationGatesPassed,
            endpointPatterns = current.endpoints.size,
            completeRounds = current.metrics.completeRounds,
            reconciledRounds = current.metrics.reconciledRounds,
            contradictions = current.metrics.contradictions,
            criticalSchemaDrifts = current.metrics.criticalSchemaDrifts,
            lastSeenMs = current.lastSeenMs,
            reason = reason.take(96)
        )
        val next = current.copy(
            status = ProviderConfidenceModel.status(metrics, confidence),
            endpoints = LinkedHashMap(endpoints),
            formats = LinkedHashSet(formats),
            fieldHypotheses = LinkedHashMap(fieldHypotheses),
            schemaTypes = LinkedHashMap(schemaTypes),
            metrics = metrics,
            confidence = confidence,
            version = current.version + 1L,
            lastSeenMs = maxOf(current.lastSeenMs, timestampMs.coerceAtLeast(0L)),
            revisionHistory = (current.revisionHistory + revision).takeLast(maxRevisionsPerAdapter.coerceAtLeast(1))
        )
        val record = records[current.id] ?: Record(current).also { records[current.id] = it }
        record.current = next
        records.remove(current.id)
        records[current.id] = record
        trimAdapters()
        markDirty()
        return next
    }

    private fun mergeHypothesis(existing: FieldHypothesis, candidate: FieldHypothesis): FieldHypothesis {
        val priorCount = existing.observations.coerceAtLeast(1L)
        val nextCount = candidate.observations.coerceAtLeast(1L)
        val total = priorCount + nextCount
        fun weighted(a: Double, b: Double): Double = (a * priorCount + b * nextCount) / total.toDouble()
        return existing.copy(
            lexicalScore = weighted(existing.lexicalScore, candidate.lexicalScore),
            typeScore = weighted(existing.typeScore, candidate.typeScore),
            behavioralScore = weighted(existing.behavioralScore, candidate.behavioralScore),
            reconciliationScore = weighted(existing.reconciliationScore, candidate.reconciliationScore),
            observations = total,
            contradictions = existing.contradictions + candidate.contradictions,
            confidence = weighted(existing.confidence, candidate.confidence)
        ).bounded()
    }

    private fun trimAdapters() {
        while (records.size > maxAdapters.coerceAtLeast(1)) records.remove(records.keys.first())
    }

    private fun markDirty() {
        dirtyMutations++
        if (dirtyMutations >= flushEveryMutations.coerceAtLeast(1)) flush()
    }

    private fun normalizeEndpoint(url: String): String {
        val rawPath = runCatching { URI(url.take(4096)).path.orEmpty() }
            .getOrElse { url.substringBefore('?').substringBefore('#') }
        val segments = rawPath.split('/').filter { it.isNotBlank() }.take(24).map { segment ->
            val value = segment.lowercase().take(96)
            when {
                value.matches(Regex("[0-9]{3,}")) -> ":number"
                value.matches(Regex("[0-9a-f]{16,}")) -> ":hex-id"
                value.matches(Regex("[0-9a-f]{8}-[0-9a-f-]{20,}")) -> ":uuid"
                value.length > 64 -> ":long-segment"
                else -> value
            }
        }
        return ("/" + segments.joinToString("/")).take(256)
    }

    private fun Set<ObservedPayloadFormat>.takeLastBounded(limit: Int): Set<ObservedPayloadFormat> =
        this.toList().takeLast(limit.coerceAtLeast(1)).toCollection(LinkedHashSet())
}
