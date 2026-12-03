package com.jarvis.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.net.InetAddress
import java.net.ServerSocket

class ReminderAndBackendTest {
    @Test
    fun greetingsReplyLocallyAndLeaveCompoundRequestsForTheBackend() {
        assertEquals("Hello! I’m Jarrven. How can I help?", greetingReply(" Hello! ", "en"))
        assertEquals("నమస్కారం! నేను జార్వెన్. మీకు ఎలా సహాయం చేయగలను?", greetingReply("హలో", "te"))
        assertNull(greetingReply("Hello, remind me tomorrow", "en"))
    }

    @Test
    fun refusedConnectionIsReportedBeforeSending() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertThrows(BackendUnavailable::class.java) {
            Backend.call("http://127.0.0.1:$port", "/api/status")
        }
    }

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
