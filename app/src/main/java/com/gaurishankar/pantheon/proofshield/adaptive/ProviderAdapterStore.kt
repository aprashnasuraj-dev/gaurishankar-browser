package com.gaurishankar.pantheon.proofshield.adaptive

interface ProviderAdapterStore {
    fun load(): Result<List<LearnedProviderAdapter>>
    fun save(adapters: List<LearnedProviderAdapter>): Result<Unit>
    fun clear(): Result<Unit>
}

class InMemoryProviderAdapterStore(
    initial: List<LearnedProviderAdapter> = emptyList()
) : ProviderAdapterStore {
    private var values = initial.toList()
    @Synchronized override fun load(): Result<List<LearnedProviderAdapter>> = Result.success(values.toList())
    @Synchronized override fun save(adapters: List<LearnedProviderAdapter>): Result<Unit> = runCatching { values = adapters.toList() }
    @Synchronized override fun clear(): Result<Unit> = runCatching { values = emptyList() }
}

data class ProviderPersistenceSnapshot(
    val healthy: Boolean = true,
    val message: String = "",
    val persistedAdapters: Int = 0
)
