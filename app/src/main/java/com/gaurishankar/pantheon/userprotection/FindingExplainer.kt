package com.gaurishankar.pantheon.userprotection

import com.gaurishankar.pantheon.proofshield.ProofGrade

data class PlainLanguageFinding(val title: String, val explanation: String, val safeNextAction: String, val exportRecommended: Boolean)

object FindingExplainer {
    fun explain(code: String, proofGrade: ProofGrade): PlainLanguageFinding = when (code) {
        "capture_incomplete" -> PlainLanguageFinding("Evidence incomplete", "Pantheon could not capture enough data to support a reliable conclusion.", "Retry the page or switch browser engine. Do not treat missing evidence as proof.", false)
        "timing_anomaly" -> PlainLanguageFinding("Unusual response timing", "A response took materially longer than the established baseline. Timing alone does not prove a reroll or manipulation.", "Continue observing. Export only if the pattern repeats with the same round context.", false)
        "rules_changed" -> PlainLanguageFinding("Rules or paytable changed", "The active rules or payout model differs from the stored version.", "Pause and compare both versions before continuing.", true)
        "settlement_mismatch" -> PlainLanguageFinding("Round settlement mismatch", "The page result, network settlement, or balance movement do not agree.", "Stop the session and export the incident evidence.", true)
        "cryptographic_contradiction" -> PlainLanguageFinding("Cryptographic contradiction", "A signed or committed value conflicts with the delivered result.", "Do not continue. Lock and export the evidence for independent verification.", true)
        else -> PlainLanguageFinding("Shield observation", "Pantheon recorded an observation at ${proofGrade.name} evidence strength.", "Review the supporting and missing evidence before acting.", proofGrade >= ProofGrade.P3_CAUSAL)
    }
}
