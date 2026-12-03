package com.example.pockettrack.domain

/** Stored by LockRepository so restarting the app does not reset a cooldown. */
data class PinAttempts(val failures: Int = 0, val blockedUntil: Long = 0) {
    fun remainingSeconds(now: Long): Long = ((blockedUntil - now).coerceAtLeast(0) + 999) / 1000
    fun failed(now: Long): PinAttempts {
        if (remainingSeconds(now) > 0) return this
        val next = failures + 1
        return if (next >= 5) PinAttempts(0, now + 30_000) else PinAttempts(next, 0)
    }
}
