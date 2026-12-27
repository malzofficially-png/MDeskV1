package com.phoneuse.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for stopping in-flight brief writes across a full wipe (audit fix 11). */
class BriefGateTest {
    @Test fun clearInvalidatesOldWorkersAndPausesAutomaticRefreshes() {
        val gate = BriefGate()
        val first = gate.current()
        assertTrue(gate.isCurrent(first))
        assertTrue(gate.autoRefreshAllowed())

        val second = gate.clear()
        assertTrue(second > first)
        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
        assertFalse(gate.autoRefreshAllowed())

        // A second clear while an old worker is still around invalidates that one too.
        val third = gate.clear()
        assertFalse(gate.isCurrent(second))
        assertTrue(gate.isCurrent(third))
    }

    @Test fun onlyAManualRefreshAllowsAutomaticWritesAgain() {
        val gate = BriefGate()
        val token = gate.clear()
        assertFalse(gate.autoRefreshAllowed())
        gate.allowManualRefresh()
        assertTrue(gate.autoRefreshAllowed())
        assertTrue(gate.isCurrent(token))
    }

    @Test fun multipleGatesStartIndependent() {
        val a = BriefGate().also { it.clear() }
        val b = BriefGate()
        assertFalse(a.autoRefreshAllowed())
        assertTrue(b.autoRefreshAllowed())
        assertEquals(1L, a.current())
        assertEquals(0L, b.current())
    }
}
