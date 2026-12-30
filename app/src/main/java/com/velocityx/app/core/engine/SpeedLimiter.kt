package com.velocityx.app.core.engine

import kotlinx.coroutines.delay

/**
 * Shared thread-safe byte-rate limiter (token bucket) for global speed limiting.
 * When limitBytesPerSec <= 0L (Unlimited), acquire() returns immediately with zero delay.
 */
class SpeedLimiter(
    @Volatile private var limitBytesPerSec: Long = 0L
) {
    private val lock = Any()
    private var nextAllowedNanoTime: Long = 0L

    fun updateLimitKbps(kbps: Int) {
        limitBytesPerSec = if (kbps <= 0) 0L else kbps.toLong() * 1024L
        if (limitBytesPerSec <= 0L) {
            synchronized(lock) { nextAllowedNanoTime = 0L }
        }
    }

    suspend fun acquire(bytes: Int) {
        val rate = limitBytesPerSec
        if (rate <= 0L || bytes <= 0) return

        val waitNanos: Long
        synchronized(lock) {
            val now = System.nanoTime()
            val requiredNanos = (bytes.toLong() * 1_000_000_000L) / rate
            val start = maxOf(now, nextAllowedNanoTime)
            nextAllowedNanoTime = start + requiredNanos
            waitNanos = start - now
        }
        if (waitNanos > 500_000L) {
            val waitMs = (waitNanos / 1_000_000L).coerceIn(1L, 1_000L)
            delay(waitMs)
        }
    }
}
