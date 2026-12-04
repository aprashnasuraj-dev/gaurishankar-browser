package com.gaurishankar.pantheon.proofshield

import java.util.EnumMap

data class ShieldCircuitState(
    val shield: ShieldId,
    val consecutiveFailures: Int,
    val bypassed: Boolean,
    val lastError: String = ""
)

/** Independent, fail-open circuit breaker for every Shield. */
class ShieldCircuitRegistry(
    private val failureThreshold: Int = 3
) {
    private data class MutableCircuit(
        var failures: Int = 0,
        var bypassed: Boolean = false,
        var lastError: String = ""
    )

    private val circuits = EnumMap<ShieldId, MutableCircuit>(ShieldId::class.java).apply {
        ShieldId.entries.forEach { put(it, MutableCircuit()) }
    }

    @Synchronized
    fun <T> execute(
        shield: ShieldId,
        onFailure: (ShieldId, Throwable, Boolean) -> Unit = { _, _, _ -> },
        block: () -> T
    ): T? {
        val circuit = circuits.getValue(shield)
        if (circuit.bypassed) return null
        return try {
            block().also { circuit.failures = 0; circuit.lastError = "" }
        } catch (error: Exception) {
            circuit.failures++
            circuit.lastError = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(180)
            if (circuit.failures >= failureThreshold) circuit.bypassed = true
            onFailure(shield, error, circuit.bypassed)
            null
        }
    }


    /**
     * Suspension-safe variant: no registry monitor is held while the Shield performs I/O or
     * bounded analysis. State transitions are applied atomically before and after the block.
     */
    suspend fun <T> executeSuspend(
        shield: ShieldId,
        onFailure: (ShieldId, Throwable, Boolean) -> Unit = { _, _, _ -> },
        block: suspend () -> T
    ): T? {
        if (!isOperational(shield)) return null
        return try {
            block().also { recordSuccess(shield) }
        } catch (error: Exception) {
            val bypassed = recordFailure(shield, error)
            onFailure(shield, error, bypassed)
            null
        }
    }

    @Synchronized
    fun reset(shield: ShieldId) {
        circuits[shield] = MutableCircuit()
    }

    @Synchronized
    fun resetAll() {
        ShieldId.entries.forEach { circuits[it] = MutableCircuit() }
    }

    @Synchronized
    fun isOperational(shield: ShieldId): Boolean = !circuits.getValue(shield).bypassed

    @Synchronized
    fun snapshot(): List<ShieldCircuitState> = ShieldId.entries.map { shield ->
        val circuit = circuits.getValue(shield)
        ShieldCircuitState(shield, circuit.failures, circuit.bypassed, circuit.lastError)
    }

    @Synchronized
    private fun recordSuccess(shield: ShieldId) {
        val circuit = circuits.getValue(shield)
        if (!circuit.bypassed) {
            circuit.failures = 0
            circuit.lastError = ""
        }
    }

    @Synchronized
    private fun recordFailure(shield: ShieldId, error: Throwable): Boolean {
        val circuit = circuits.getValue(shield)
        if (circuit.bypassed) return true
        circuit.failures++
        circuit.lastError = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(180)
        if (circuit.failures >= failureThreshold) circuit.bypassed = true
        return circuit.bypassed
    }

}
