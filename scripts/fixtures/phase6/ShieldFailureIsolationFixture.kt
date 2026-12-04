import com.gaurishankar.pantheon.proofshield.ShieldCircuitRegistry
import com.gaurishankar.pantheon.proofshield.ShieldId

fun main() {
    var failureCallbacks = 0
    var browserInteractive = true

    ShieldId.entries.forEach { shield ->
        val registry = ShieldCircuitRegistry(failureThreshold = 3)
        repeat(3) {
            registry.execute(
                shield = shield,
                onFailure = { id, _, bypassed ->
                    check(id == shield)
                    if (bypassed) failureCallbacks++
                }
            ) {
                val denominator = 0
                100 / denominator
            }
        }
        check(!registry.isOperational(shield)) { "$shield did not trip after three failures" }
        registry.execute(shield) { browserInteractive = false }
        check(browserInteractive) { "$shield bypass executed failed code and affected browser state" }
        val state = registry.snapshot().single { it.shield == shield }
        check(state.bypassed && state.consecutiveFailures == 3)
    }

    check(failureCallbacks == ShieldId.entries.size)

    val independent = ShieldCircuitRegistry(failureThreshold = 3)
    repeat(3) { independent.execute(ShieldId.SURYA) { error("synthetic") } }
    val indraResult = independent.execute(ShieldId.INDRA) { "browser-evidence-continues" }
    check(indraResult == "browser-evidence-continues")
    check(independent.isOperational(ShieldId.INDRA))
    check(!independent.isOperational(ShieldId.SURYA))

    println("PHASE6_FAILURE_ISOLATION PASS shields=${ShieldId.entries.size} callbacks=$failureCallbacks browserInteractive=$browserInteractive")
}
