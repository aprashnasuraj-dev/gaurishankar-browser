package com.gaurishankar.pantheon.ui

import com.gaurishankar.pantheon.ui.LocalBonusObservation.Kind
import com.gaurishankar.pantheon.ui.LocalBonusObservation.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalBonusObservationTest {
    @Test fun explicitLifecycleAndNegativeCases() {
        val b = LocalBonusObservation()
        fun event(s:Long,q:Long,id:Long,k:Kind)=b.observe(LocalBonusObservation.Event(s,q,id,k))
        assertEquals(Result.IGNORED_DISABLED,event(0,1,1,Kind.START))
        val s=b.configure(true).session
        assertEquals(Result.STARTED,event(s,1,1,Kind.START))
        assertEquals(Result.IGNORED_ORDER,event(s,1,1,Kind.START))
        assertEquals(Result.IGNORED_INVALID,event(s,2,2,Kind.START))
        assertEquals(Result.IGNORED_INVALID,event(s,2,2,Kind.END))
        assertEquals(Result.ENDED,event(s,2,1,Kind.END))
        assertEquals(Result.IGNORED_INVALID,event(s,3,1,Kind.START))
        assertEquals(Result.IGNORED_INVALID,event(s,3,1,Kind.OTHER))
        assertEquals(1L,b.snapshot().starts)
        assertNull(b.snapshot().activeBonusId)
        val n=b.newSession().session
        assertEquals(Result.IGNORED_STALE,event(s,3,1,Kind.START))
        assertEquals(Result.STARTED,event(n,1,2,Kind.START))
        b.configure(false)
        assertNull(b.snapshot().activeBonusId)
        assertEquals(Result.IGNORED_DISABLED,event(n,2,2,Kind.END))
    }

    @Test fun tenThousandIndependentLocalCycles() {
        val b = LocalBonusObservation()
        repeat(10_000) { i ->
            val s=b.configure(true).session
            val start=LocalBonusObservation.Event(s,1,i+1L,Kind.START)
            assertEquals(Result.STARTED,b.observe(start))
            assertEquals(Result.IGNORED_ORDER,b.observe(start))
            assertEquals(Result.ENDED,b.observe(start.copy(sequence=2,kind=Kind.END)))
            assertEquals(1L,b.snapshot().starts)
            b.configure(false)
            assertNull(b.snapshot().activeBonusId)
        }
    }
}
