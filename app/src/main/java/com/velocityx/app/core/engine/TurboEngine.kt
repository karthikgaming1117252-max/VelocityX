package com.velocityx.app.core.engine

import com.velocityx.app.core.model.BottleneckKind
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
import java.util.ArrayDeque

data class EngineTelemetry(
    val currentSpeedBps: Long,
    val previousSpeedBps: Long,
    val rollingSpeedBps: Long = currentSpeedBps,
    val diskWriteSpeedBps: Long = 0L,
    val activeConnections: Int,
    val failedAttemptsInWindow: Int,
    val stalledConnections: Int,
    val serverThrottled: Boolean,
    val elapsedMsSinceLastAdjust: Long
)

data class EngineDecision(
    val targetConnections: Int,
    val reason: String,
    val shouldFallbackToSingle: Boolean = false,
    val plateauReached: Boolean = false
)

/**
 * Tracks real measured byte throughput across rolling time windows.
 * Never fabricates or smooths absent data into fake speed.
 */
class RollingThroughputTracker(private val windowMs: Long = 5_000L) {
    private data class Point(val tsMs: Long, val bytes: Long)

    private val points = ArrayDeque<Point>()

    @Synchronized
    fun record(bytes: Long, nowMs: Long = System.currentTimeMillis()) {
        if (bytes < 0L) return
        points.addLast(Point(nowMs, bytes))
        prune(nowMs)
    }

    @Synchronized
    fun rollingSpeedBps(nowMs: Long = System.currentTimeMillis()): Long {
        prune(nowMs)
        if (points.size < 2) return 0L
        val first = points.first
        val last = points.last
        val dtMs = (last.tsMs - first.tsMs).coerceAtLeast(1L)
        val delta = (last.bytes - first.bytes).coerceAtLeast(0L)
        return (delta * 1000L) / dtMs
    }

    private fun prune(nowMs: Long) {
        val cutoff = nowMs - windowMs
        while (points.size > 2 && points.first.tsMs < cutoff) {
            points.removeFirst()
        }
    }
}

/**
 * Next-generation adaptive connection controller for Velocity X Phase 2.
 * Evaluates the ladder [1, 2, 4, 8, 16, 32], detects throughput plateaus,
 * respects server throttling (429/503), network type, battery, and memory pressure.
 */
class TurboEngine(
    private val adjustCooldownMs: Long = 800L,
    private val stallThresholdSeconds: Long = 8L
) {
    val connectionLadder: List<Int> = listOf(1, 2, 4, 8, 16, 32, 48, 64)

    fun isConnectionStalled(lastProgressTimeMs: Long, nowMs: Long): Boolean {
        return (nowMs - lastProgressTimeMs) >= stallThresholdSeconds * 1000L
    }

    /**
     * Returns the next step up or down on the connection ladder.
     */
    fun nextLadderStepUp(current: Int, hardCap: Int): Int {
        val next = connectionLadder.firstOrNull { it > current } ?: hardCap
        return next.coerceAtMost(hardCap)
    }

    fun nextLadderStepDown(current: Int): Int {
        return connectionLadder.lastOrNull { it < current } ?: 1
    }

    /**
     * Computes the starting connection count on the ladder.
     * TURBO mode ramps aggressively to reach the device's practical speed ceiling faster.
     */
    fun computeInitialConnections(
        mode: EngineMode,
        userMaxConnections: Int,
        acceptsRanges: Boolean,
        totalBytes: Long,
        network: NetworkSnapshot,
        batteryAware: Boolean,
        lowMemoryPressure: Boolean = false
    ): Int {
        if (!acceptsRanges || mode == EngineMode.SINGLE || totalBytes < ChunkPlanner.MIN_PARALLEL_FILE_SIZE_BYTES) {
            return 1
        }

        val cappedMax = computeHardCap(mode, userMaxConnections, network, batteryAware, lowMemoryPressure)
        val sizeBound = (totalBytes / ChunkPlanner.MIN_CHUNK_SIZE_BYTES).coerceAtMost(64L).toInt().coerceAtLeast(1)

        val desired = when (mode) {
            EngineMode.SINGLE -> 1
            EngineMode.STABLE -> 4
            EngineMode.CUSTOM -> userMaxConnections.coerceIn(1, 64)
            EngineMode.AUTO -> when {
                totalBytes >= 32L * 1024L * 1024L -> 16
                totalBytes >= 4L * 1024L * 1024L -> 8
                else -> 4
            }
            EngineMode.TURBO -> when {
                totalBytes >= 64L * 1024L * 1024L -> 48
                totalBytes >= 16L * 1024L * 1024L -> 32
                totalBytes >= 4L * 1024L * 1024L -> 16
                else -> 8
            }
        }

        return desired.coerceIn(1, minOf(cappedMax, sizeBound))
    }

    /**
     * Evaluates live telemetry and chooses the next optimal connection count.
     * Stops increasing concurrency when marginal throughput improvement plateaus (< 5%).
     */
    fun evaluate(
        mode: EngineMode,
        userMaxConnections: Int,
        acceptsRanges: Boolean,
        network: NetworkSnapshot,
        batteryAware: Boolean,
        telemetry: EngineTelemetry,
        lowMemoryPressure: Boolean = false
    ): EngineDecision {
        val current = telemetry.activeConnections.coerceAtLeast(1)

        if (!acceptsRanges || mode == EngineMode.SINGLE) {
            return EngineDecision(
                targetConnections = 1,
                reason = if (!acceptsRanges) "Server does not support range requests" else "SINGLE mode active"
            )
        }

        // Hard server rejection / heavy throttling at low concurrency -> clean single-stream fallback
        if (telemetry.serverThrottled && current <= 2) {
            return EngineDecision(
                targetConnections = 1,
                reason = "Server rejected parallel connections — falling back to single stream",
                shouldFallbackToSingle = true
            )
        }

        val hardCap = computeHardCap(mode, userMaxConnections, network, batteryAware, lowMemoryPressure)

        // Respect anti-thrashing cooldown unless actively throttled or stalled
        if (telemetry.elapsedMsSinceLastAdjust < adjustCooldownMs &&
            !telemetry.serverThrottled &&
            telemetry.stalledConnections == 0
        ) {
            return EngineDecision(current.coerceAtMost(hardCap), "Holding steady during measurement window")
        }

        // Scale down aggressively on server throttling (429/503)
        if (telemetry.serverThrottled) {
            val reduced = nextLadderStepDown(current)
            return EngineDecision(reduced, "Server rate-limiting detected — stepping down to $reduced connections")
        }

        // Scale down on connection instability or stalls
        if (telemetry.failedAttemptsInWindow >= 3 || telemetry.stalledConnections >= maxOf(2, current / 2)) {
            val reduced = nextLadderStepDown(current)
            return EngineDecision(reduced, "Connection instability detected — stepping down to $reduced connections")
        }

        // Enforce network / battery / memory caps
        if (current > hardCap) {
            return EngineDecision(hardCap, "Capping connections for battery, memory, or network conditions")
        }

        // In CUSTOM mode, respect user's chosen cap without aggressive auto-escalation past it
        if (mode == EngineMode.CUSTOM && current >= hardCap) {
            return EngineDecision(hardCap, "CUSTOM target reached ($hardCap connections)")
        }

        // Scale up only if throughput improved meaningfully (>= 5% gain) and error/stall-free
        if (telemetry.failedAttemptsInWindow == 0 && telemetry.stalledConnections == 0 && current < hardCap) {
            val speedNow = maxOf(telemetry.currentSpeedBps, telemetry.rollingSpeedBps)
            val prev = telemetry.previousSpeedBps
            val improved = prev <= 0L || speedNow >= (prev * 1.05).toLong()
            if (improved) {
                val next = nextLadderStepUp(current, hardCap)
                if (next > current) {
                    return EngineDecision(next, "Throughput improved — stepping up to $next connections")
                }
            } else {
                // Additional connections stopped improving throughput: hold steady (avoid wasting sockets)
                return EngineDecision(
                    targetConnections = current,
                    reason = "Throughput plateaued at $current connections — holding steady",
                    plateauReached = true
                )
            }
        }

        return EngineDecision(current, "Optimal sustainable throughput maintained")
    }

    private fun computeHardCap(
        mode: EngineMode,
        userMaxConnections: Int,
        network: NetworkSnapshot,
        batteryAware: Boolean,
        lowMemoryPressure: Boolean
    ): Int {
        var cap = minOf(mode.maxCap, userMaxConnections.coerceIn(1, 64))
        if ((network.type == NetworkType.CELLULAR || network.isMetered) &&
            mode != EngineMode.TURBO && mode != EngineMode.CUSTOM
        ) {
            cap = minOf(cap, 8)
        }
        if (lowMemoryPressure) {
            cap = minOf(cap, 4)
        }
        if (batteryAware && !network.isCharging) {
            when {
                network.isPowerSaveMode || network.batteryPercent <= 15 -> cap = minOf(cap, 2)
                network.batteryPercent <= 25 -> cap = minOf(cap, 4)
            }
        }
        return cap.coerceAtLeast(1)
    }

    fun computeRetryBackoffMs(retryAttempt: Int): Long {
        val clamped = retryAttempt.coerceIn(1, 6)
        return (400L shl (clamped - 1)).coerceAtMost(15_000L)
    }

    /**
     * Classifies the dominant real-time bottleneck using live engine telemetry.
     */
    fun diagnoseBottleneck(
        network: NetworkSnapshot,
        wifiOnlyBlocked: Boolean,
        engineSpeedBps: Long,
        diskWriteSpeedBps: Long,
        activeConnections: Int,
        acceptsRanges: Boolean,
        failedRequests: Int,
        retryCount: Int,
        serverThrottled: Boolean
    ): Pair<BottleneckKind, String> {
        if (!network.isConnected || wifiOnlyBlocked || network.isPowerSaveMode) {
            val detail = when {
                !network.isConnected -> "Device is offline"
                wifiOnlyBlocked -> "Paused by Wi-Fi-only policy"
                else -> "Android battery saver is throttling background work"
            }
            return BottleneckKind.OS_RESTRICTION to detail
        }
        if (engineSpeedBps <= 0L && activeConnections == 0) {
            return BottleneckKind.NONE to "Idle — start a download to measure live bottlenecks"
        }
        if (diskWriteSpeedBps > 0L && engineSpeedBps > 0L && diskWriteSpeedBps < (engineSpeedBps * 0.65).toLong()) {
            return BottleneckKind.STORAGE to "Disk write speed is trailing incoming network throughput"
        }
        if (serverThrottled || (!acceptsRanges && activeConnections == 1)) {
            return BottleneckKind.REMOTE_SERVER to if (serverThrottled) {
                "Server is rate-limiting parallel requests (HTTP 429/503)"
            } else {
                "Server disabled HTTP Range requests — limited to single stream"
            }
        }
        if (failedRequests >= 3 || retryCount >= 4) {
            return BottleneckKind.CONNECTION_MGMT to "Elevated retry/failure rate ($failedRequests failed, $retryCount retries)"
        }
        return BottleneckKind.INTERNET to "Streams are healthy — throughput bounded by available link or server speed"
    }
}
