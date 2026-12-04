package com.gaurishankar.pantheon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderAdaptiveExportUnitTest {
    @Test
    fun degradedLearningStateProducesSignedBoundedLimitations() {
        val summary = ProviderAdaptiveExport.from(
            ShieldState(
                providerAdapterId = "adapter-123",
                providerAdapterStatus = "DRIFT_DETECTED",
                providerAdapterConfidence = 0.91f,
                providerValidationGatesPassed = false,
                providerEndpointPatterns = 4,
                providerAdapterVersion = 8,
                providerPersistenceHealthy = false,
                providerPersistenceMessage = "token=top-secret\nwrite failed",
                providerMappedFields = 0,
                providerFinancialAnalysisSuspended = true,
                providerSuppressedFinancialEvents = 3,
                configDrifts = 2
            )
        )

        val limitations = summary.signedLimitations()
        assertTrue("provider_adapter_status_drift_detected" in limitations)
        assertTrue("provider_validation_gates_pending" in limitations)
        assertTrue("provider_adapter_persistence_degraded" in limitations)
        assertTrue("provider_semantic_mapping_unavailable" in limitations)
        assertTrue("provider_financial_analysis_suspended" in limitations)
        assertTrue("provider_schema_drift_observed" in limitations)
        assertFalse(summary.asText().contains("top-secret"))
        assertTrue(summary.asText().contains("token=[redacted]"))
        assertTrue(summary.signedExplanationSuffix().length <= 320)
    }

    @Test
    fun validatedHealthyAdapterDoesNotInventLimitations() {
        val summary = ProviderAdaptiveExport.from(
            ShieldState(
                providerAdapterStatus = "VALIDATED",
                providerAdapterConfidence = 0.84f,
                providerValidationGatesPassed = true,
                providerPersistenceHealthy = true,
                providerMappedFields = 5
            )
        )
        assertTrue(summary.signedLimitations().isEmpty())
        assertTrue(summary.signedExplanationSuffix().contains("estimatedConfidence=0.84"))
        assertTrue(summary.signedExplanationSuffix().contains("financialInterpretation=enabled"))
    }
}
