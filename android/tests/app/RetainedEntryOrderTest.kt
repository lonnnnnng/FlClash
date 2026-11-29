package com.lonnnnnng.flclash.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RetainedEntryOrderTest {
    @Test fun removedRowsKeepTheirOldNeighborWhileNewOrderWins() {
        assertEquals(listOf("c", "new", "a", "b", "d"),
            retainLeavingEntries(listOf("a", "b", "c", "d"), listOf("c", "new", "b")) { it })
    }

    @Test fun readdedIdentityReplacesOldValueWithoutDuplicatingLeavingRow() {
        val previous = listOf("a" to "old", "b" to "keep")
        val next = listOf("a" to "new", "b" to "keep")
        assertEquals(next, retainLeavingEntries(previous, next) { it.first })
        assertEquals(previous, retainLeavingEntries(previous, emptyList()) { it.first })
    }
}
