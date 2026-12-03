package com.lonnnnnng.flclash.service.modules

import com.lonnnnnng.flclash.service.models.Traffic
import com.lonnnnnng.flclash.service.models.speedText
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationSpeedReaderTest {
    @Test fun quietUidSkipsCoreReadsUntilTrafficOrStatisticsScopeChanges() {
        var tick = 0L
        var bytes = 1L
        var calls = 0
        val reader = NotificationSpeedReader({ bytes }, { tick }) { calls++; Traffic(0, 0).speedText }
        listOf(0L, 1_000L, 2_000L, 3_000L).forEach { tick = it; reader.read(false) }
        assertEquals(2, calls)
        bytes++
        tick++; reader.read(false)
        assertEquals(3, calls)
        tick += 3_000; reader.read(true)
        assertEquals(4, calls)
        bytes = -1L
        repeat(3) { tick += 3_000; reader.read(true) }
        assertEquals(7, calls)
    }
}
