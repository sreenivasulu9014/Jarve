package com.jarvis.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ReminderAndBackendTest {
    @Test
    fun nextReminderUsesIndiaTimeAndRollsOverAtTheScheduledMinute() {
        val today = Instant.parse("2026-12-03T13:30:00Z")
        assertEquals(today.toEpochMilli(), Store.next("19:00", today.minusMillis(1).toEpochMilli()))
        assertEquals(Instant.parse("2026-12-04T13:30:00Z").toEpochMilli(),
            Store.next("19:00", today.toEpochMilli()))
    }

    @Test
    fun backendAcceptsHttpsAndPrivateLanButRejectsOtherCleartextAndUrlComponents() {
        assertEquals("http://192.168.1.2:3000", Backend.validatedHost(" http://192.168.1.2:3000/ "))
        assertEquals("https://example.com", Backend.validatedHost("https://example.com"))
        assertNull(Backend.validatedHost("http://example.com"))
        assertNull(Backend.validatedHost("https://example.com/subpath"))
        assertNull(Backend.validatedHost("https://user@example.com"))
    }
}
