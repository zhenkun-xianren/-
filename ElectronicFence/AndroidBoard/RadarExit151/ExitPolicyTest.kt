package com.sr71.radar

import org.junit.Assert.*
import org.junit.Test

class ExitPolicyTest {
    @Test fun requiresExactNonemptyPassword() {
        val expected = "local-test-only"
        assertTrue(ExitPolicy.accepts(StringBuilder(expected), expected))
        for (bad in listOf("", " ", expected.uppercase(), expected+" ", expected.dropLast(1))) {
            assertFalse(ExitPolicy.accepts(bad, expected))
        }
        assertFalse(ExitPolicy.accepts("", ""))
        assertFalse(ExitPolicy.accepts(" ", " "))
    }

    @Test fun missingExitFlagNeverStopsMonitoring() {
        assertFalse(ExitPolicy.leave({false}, {error("unexpected launch")}, {fail()}, {fail()}))
    }

    @Test fun failedDesktopRestoresMonitoring() {
        val history = mutableListOf<String>()
        assertFalse(ExitPolicy.leave({history.add("mark")}, {history.add("desktop"); false},
            {history.add("undo")}, {fail()}))
        assertEquals(listOf("mark","desktop","undo"),history)
    }

    @Test fun successClosesOnceAfterHandoff() {
        val history = mutableListOf<String>()
        assertTrue(ExitPolicy.leave({history.add("mark")}, {history.add("desktop")}, {fail()}, {history.add("stop")}))
        assertEquals(listOf("mark","desktop","stop"),history)
    }
}
