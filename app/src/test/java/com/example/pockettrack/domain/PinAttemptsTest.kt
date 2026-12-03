package com.example.pockettrack.domain

import org.junit.Assert.*
import org.junit.Test

class PinAttemptsTest {
    @Test fun `fifth failed PIN starts a thirty second cooldown`() {
        var attempts = PinAttempts()
        repeat(4) { attempts = attempts.failed(1_000) }
        assertEquals(0L, attempts.remainingSeconds(1_000))
        attempts = attempts.failed(1_000)
        assertEquals(30L, attempts.remainingSeconds(1_000))
        assertEquals(1L, attempts.remainingSeconds(30_999))
        assertEquals(0L, attempts.remainingSeconds(31_000))
    }

    @Test fun `cooldown survives storage round trip and rejected retries do not extend it`() {
        val stored = PinAttempts(4).failed(1_000)
        val restored = PinAttempts(stored.failures, stored.blockedUntil)
        assertEquals(20L, restored.remainingSeconds(11_000))
        assertEquals(stored, restored.failed(11_000))
        assertEquals(PinAttempts(1), restored.failed(31_000))
    }
}
