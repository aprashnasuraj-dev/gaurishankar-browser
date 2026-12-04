package com.gaurishankar.pantheon

class CircuitBreaker(private val maxConsecutiveFailures: Int = 3) {
    private var consecutiveFailures = 0
    private var bypassed = false

    @Synchronized
    fun recordSuccess() {
        if (!bypassed) consecutiveFailures = 0
    }

    @Synchronized
    fun recordFailure(): Boolean {
        if (bypassed) return true
        consecutiveFailures++
        if (consecutiveFailures >= maxConsecutiveFailures) bypassed = true
        return bypassed
    }

    @Synchronized
    fun reset() {
        consecutiveFailures = 0
        bypassed = false
    }

    @Synchronized fun failures(): Int = consecutiveFailures
    @Synchronized fun isBypassed(): Boolean = bypassed
    @Synchronized fun isTripped(): Boolean = bypassed
}

abstract class ShieldModule(
    val moduleId: ModuleId,
    private val errorSink: (ModuleId, Throwable) -> Unit
) {
    private val breaker = CircuitBreaker(3)

    protected fun <T> protect(block: () -> T): T? {
        if (breaker.isBypassed()) return null
        return try {
            block().also { breaker.recordSuccess() }
        } catch (error: Exception) {
            val bypassed = breaker.recordFailure()
            errorSink(moduleId, error)
            if (bypassed) onBypassed()
            null
        }
    }

    protected fun resetBreaker() = breaker.reset()
    fun isOperational(): Boolean = !breaker.isBypassed()
    fun consecutiveFailures(): Int = breaker.failures()
    protected open fun onBypassed() = Unit
}
