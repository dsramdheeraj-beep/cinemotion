package com.cinemotion.tester

import org.junit.Assert.*
import org.junit.Test

class MetricsTest {
    @Test fun regularCadence() {
        for (rate in listOf(24,30,60)) {
            val m = Metrics(rate)
            for (i in 0..rate*10) m.add(i*1000000L/rate)
            assertTrue(m.stable(10))
            assertEquals(0,m.missing)
        }
    }

    @Test fun fallbackToThirty() {
        val m = Metrics(60)
        for (i in 0..300) m.add(i*1000000L/30)
        assertFalse(m.stable(10))
        assertEquals(300,m.missing)
    }

    @Test fun duplicateAndShort() {
        val m = Metrics(30)
        for (i in 0..300) {
            m.add(i*1000000L/30)
            if (i==150) m.add(5000000)
        }
        assertFalse(m.stable(10))
        assertEquals(1,m.invalid)
        assertFalse(Metrics(30).stable(10))
    }
}
