package com.gaurishankar.pantheon.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BonusObservationHubTest {
    @Test fun disabledStateRejectsObservations() {
        BonusObservationHub.configure(false)
        BonusObservationHub.resetJourney()
        assertEquals(BonusObservationTransition.IGNORED_DISABLED,
            BonusObservationHub.observeOutcome(true, "test", 1L, "bonus"))
        assertEquals(0L, BonusObservationHub.snapshot().triggerCount)
    }

    @Test fun triggerIsEdgeBasedAndJourneyScoped() {
        BonusObservationHub.configure(true)
        BonusObservationHub.resetJourney()
        assertEquals(BonusObservationTransition.TRIGGERED,
            BonusObservationHub.observeOutcome(true, "echo", 10L, "bonus"))
        assertTrue(BonusObservationHub.snapshot().active)
        assertEquals(BonusObservationTransition.UNCHANGED,
            BonusObservationHub.observeOutcome(true, "round", 11L, "same classified state"))
        assertEquals(1L, BonusObservationHub.snapshot().triggerCount)
        assertEquals(BonusObservationTransition.CLEARED,
            BonusObservationHub.observeOutcome(false, "round", 12L, "normal"))
        assertFalse(BonusObservationHub.snapshot().active)
        assertEquals(BonusObservationTransition.TRIGGERED,
            BonusObservationHub.observeOutcome(true, "round", 13L, "new bonus"))
        assertEquals(2L, BonusObservationHub.snapshot().triggerCount)
        BonusObservationHub.resetJourney()
        assertEquals(0L, BonusObservationHub.snapshot().triggerCount)
        assertFalse(BonusObservationHub.snapshot().active)
    }

    @Test fun pageResetClearsActiveButPreservesSessionCount() {
        BonusObservationHub.configure(true)
        BonusObservationHub.resetJourney()
        BonusObservationHub.observeOutcome(true, "test", 1L, "bonus")
        BonusObservationHub.resetPage()
        assertFalse(BonusObservationHub.snapshot().active)
        assertEquals(1L, BonusObservationHub.snapshot().triggerCount)
    }
}
