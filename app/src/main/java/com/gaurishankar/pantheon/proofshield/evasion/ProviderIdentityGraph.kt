package com.gaurishankar.pantheon.proofshield.evasion

import java.net.URI
import java.security.MessageDigest
import java.util.ArrayDeque

data class ProviderObservation(
    val journeyId: String,
    val url: String,
    val redirectFromUrl: String = "",
    val gameId: String = "",
    val rulesVersion: String = "",
    val scriptFingerprint: String = "",
    val certificateFingerprint: String = "",
    val timestampMs: Long
)

data class ProviderIdentityResult(
    val providerId: String,
    val host: String,
    val newHost: Boolean,
    val endpointRotated: Boolean,
    val identityScore: Int,
    val evidence: Set<String>
)

class ProviderIdentityGraph(
    private val maxJourneys: Int = 32,
    private val maxClustersPerJourney: Int = 16,
    private val maxHostsPerCluster: Int = 64
) {
    private val journeys = linkedMapOf<String, MutableList<Cluster>>()

    @Synchronized fun observe(value: ProviderObservation): ProviderIdentityResult {
        val journeyId = value.journeyId.take(160).ifBlank { "unknown" }
        val host = host(value.url)
        require(host.isNotBlank()) { "provider host unavailable" }
        val redirectHost = host(value.redirectFromUrl)
        val clusters = journeys.getOrPut(journeyId) { mutableListOf() }
        val scored = clusters.map { cluster -> cluster to score(cluster, value, redirectHost) }
        val best = scored.maxByOrNull { it.second.first }
        val cluster = if (best != null && best.second.first >= 3) best.first else createCluster(journeyId, value, host).also {
            clusters += it
            if (clusters.size > maxClustersPerJourney) clusters.removeAt(0)
        }
        val signals = if (best?.first === cluster) best.second.second else setOf("new_provider_cluster")
        val isNew = host !in cluster.hosts
        val rotated = isNew && cluster.hosts.isNotEmpty() && "new_provider_cluster" !in signals
        if (isNew) {
            cluster.hosts += host
            while (cluster.hosts.size > maxHostsPerCluster) cluster.hosts.remove(cluster.hosts.first())
        }
        if (value.gameId.isNotBlank()) cluster.gameIds += value.gameId.take(160)
        if (value.rulesVersion.isNotBlank()) cluster.rulesVersions += value.rulesVersion.take(160)
        if (value.scriptFingerprint.isNotBlank()) cluster.scriptFingerprints += value.scriptFingerprint.take(160)
        if (value.certificateFingerprint.isNotBlank()) cluster.certificateFingerprints += value.certificateFingerprint.take(160)
        touchJourney(journeyId)
        return ProviderIdentityResult(cluster.id, host, isNew, rotated, best?.second?.first ?: 0, signals)
    }

    @Synchronized fun hosts(providerId: String): Set<String> = journeys.values.flatten().firstOrNull { it.id == providerId }?.hosts?.toSet() ?: emptySet()

    private fun score(cluster: Cluster, value: ProviderObservation, redirectHost: String): Pair<Int, Set<String>> {
        var score = 0
        val evidence = linkedSetOf<String>()
        if (redirectHost.isNotBlank() && redirectHost in cluster.hosts) { score += 5; evidence += "redirect_lineage" }
        if (value.gameId.isNotBlank() && value.gameId in cluster.gameIds) { score += 3; evidence += "shared_game_id" }
        if (value.rulesVersion.isNotBlank() && value.rulesVersion in cluster.rulesVersions) { score += 1; evidence += "shared_rules_version" }
        if (value.scriptFingerprint.isNotBlank() && value.scriptFingerprint in cluster.scriptFingerprints) { score += 4; evidence += "shared_script_fingerprint" }
        if (value.certificateFingerprint.isNotBlank() && value.certificateFingerprint in cluster.certificateFingerprints) { score += 4; evidence += "shared_certificate_fingerprint" }
        if (host(value.url) in cluster.hosts) { score += 8; evidence += "known_host" }
        return score to evidence
    }

    private fun createCluster(journeyId: String, value: ProviderObservation, host: String): Cluster {
        val anchor = listOf(journeyId, host, value.gameId, value.scriptFingerprint, value.certificateFingerprint).joinToString("|")
        return Cluster(id = sha256(anchor).take(24), hosts = linkedSetOf(host)).apply {
            if (value.gameId.isNotBlank()) gameIds += value.gameId.take(160)
            if (value.rulesVersion.isNotBlank()) rulesVersions += value.rulesVersion.take(160)
            if (value.scriptFingerprint.isNotBlank()) scriptFingerprints += value.scriptFingerprint.take(160)
            if (value.certificateFingerprint.isNotBlank()) certificateFingerprints += value.certificateFingerprint.take(160)
        }
    }

    private fun touchJourney(journeyId: String) {
        val value = journeys.remove(journeyId) ?: return
        journeys[journeyId] = value
        while (journeys.size > maxJourneys) journeys.remove(journeys.keys.first())
    }

    private fun host(url: String): String = runCatching { URI(url.take(4096)).host.orEmpty().lowercase() }.getOrDefault("")
    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private data class Cluster(
        val id: String,
        val hosts: LinkedHashSet<String>,
        val gameIds: MutableSet<String> = linkedSetOf(),
        val rulesVersions: MutableSet<String> = linkedSetOf(),
        val scriptFingerprints: MutableSet<String> = linkedSetOf(),
        val certificateFingerprints: MutableSet<String> = linkedSetOf()
    )
}
