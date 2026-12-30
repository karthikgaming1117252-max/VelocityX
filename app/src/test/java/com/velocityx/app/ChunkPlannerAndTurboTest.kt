package com.velocityx.app

import com.velocityx.app.core.engine.ChunkPlanner
import com.velocityx.app.core.engine.EngineTelemetry
import com.velocityx.app.core.engine.TurboEngine
import com.velocityx.app.core.model.ChunkStatus
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkPlannerAndTurboTest {

    @Test
    fun chunkAllocation_coversExactBytesWithZeroOverlapOrGaps() {
        val sizes = listOf(
            1024L,
            256L * 1024L,
            1_000_003L,
            10L * 1024L * 1024L + 17L,
            4L * 1024L * 1024L * 1024L,       // exact 4 GB
            4L * 1024L * 1024L * 1024L + 77L, // > 4 GB
            10L * 1024L * 1024L * 1024L,      // 10 GB
            50_000_000_003L                   // ~50 GB odd byte count
        )
        for (size in sizes) {
            val chunks = ChunkPlanner.createInitialChunks("dl1", size, acceptsRanges = true, desiredConnections = 32)
            assertTrue("Ranges invalid for size $size", ChunkPlanner.validateRanges(chunks, size))
            assertEquals(size, chunks.sumOf { it.totalBytes })
        }
    }

    @Test
    fun chunkAllocation_fallsBackToSingleWhenRangesUnsupported() {
        val chunks = ChunkPlanner.createInitialChunks("dl2", 5_000_000L, acceptsRanges = false, desiredConnections = 16)
        assertEquals(1, chunks.size)
        assertEquals(0L, chunks[0].startByte)
        assertEquals(4_999_999L, chunks[0].endByte)
    }

    @Test
    fun chunkAllocation_handlesUnknownContentLength() {
        val chunks = ChunkPlanner.createInitialChunks("dl3", -1L, acceptsRanges = true, desiredConnections = 8)
        assertEquals(1, chunks.size)
        assertEquals(-1L, chunks[0].endByte)
        assertTrue(ChunkPlanner.validateRanges(chunks, -1L))
    }

    @Test
    fun chunkAllocation_splitPendingChunkProducesNonOverlappingPair() {
        val original = ChunkPlanner.createInitialChunks("dl4", 2L * 1024L * 1024L, true, 1)[0]
        val pair = ChunkPlanner.splitPendingChunk(original, newIndex = 1)
        assertNotNull(pair)
        val (first, second) = pair!!
        assertEquals(first.endByte + 1L, second.startByte)
        assertEquals(original.totalBytes, first.totalBytes + second.totalBytes)
        assertTrue(ChunkPlanner.validateRanges(listOf(first, second), 2L * 1024L * 1024L))
    }

    @Test
    fun chunkAllocation_refusesSplitWhenTooSmall() {
        val tiny = ChunkPlanner.createInitialChunks("dl5", 100L * 1024L, true, 1)[0]
        assertNull(ChunkPlanner.splitPendingChunk(tiny, 1))
    }

    @Test
    fun areAllChunksComplete_detectsIncompleteChunk() {
        val chunks = ChunkPlanner.createInitialChunks("dl6", 1_048_576L, true, 4)
        val partial = chunks.mapIndexed { idx, c ->
            if (idx == 0) c.copy(status = ChunkStatus.COMPLETED, downloadedBytes = c.totalBytes - 1L)
            else c.copy(status = ChunkStatus.COMPLETED, downloadedBytes = c.totalBytes)
        }
        assertFalse(ChunkPlanner.areAllChunksComplete(partial, 1_048_576L))
    }

    @Test
    fun turboEngine_respectsSingleAndPowerSaveModes() {
        val engine = TurboEngine()
        val wifiGood = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 90)
        val lowBatt = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 10, isPowerSaveMode = true)

        assertEquals(1, engine.computeInitialConnections(EngineMode.SINGLE, 32, true, 50_000_000L, wifiGood, true))
        assertEquals(2, engine.computeInitialConnections(EngineMode.TURBO, 32, true, 50_000_000L, lowBatt, true))
        assertTrue(engine.computeInitialConnections(EngineMode.TURBO, 32, true, 50_000_000L, wifiGood, true) >= 16)
    }

    @Test
    fun turboEngine_scalesUpOnHealthyThroughputAndDownOnThrottling() {
        val engine = TurboEngine(adjustCooldownMs = 1_000L)
        val wifi = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 85)

        val scaleUp = engine.evaluate(
            mode = EngineMode.AUTO,
            userMaxConnections = 16,
            acceptsRanges = true,
            network = wifi,
            batteryAware = true,
            telemetry = EngineTelemetry(
                currentSpeedBps = 5_000_000L,
                previousSpeedBps = 4_000_000L,
                activeConnections = 4,
                failedAttemptsInWindow = 0,
                stalledConnections = 0,
                serverThrottled = false,
                elapsedMsSinceLastAdjust = 3_000L
            )
        )
        assertTrue(scaleUp.targetConnections > 4)

        val scaleDown = engine.evaluate(
            mode = EngineMode.TURBO,
            userMaxConnections = 32,
            acceptsRanges = true,
            network = wifi,
            batteryAware = true,
            telemetry = EngineTelemetry(
                currentSpeedBps = 1_000_000L,
                previousSpeedBps = 4_000_000L,
                activeConnections = 8,
                failedAttemptsInWindow = 1,
                stalledConnections = 0,
                serverThrottled = true,
                elapsedMsSinceLastAdjust = 3_000L
            )
        )
        assertEquals(4, scaleDown.targetConnections)
    }

    @Test
    fun turboEngine_triggersSingleStreamFallbackWhenThrottledAtLowConcurrency() {
        val engine = TurboEngine()
        val wifi = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 85)
        val decision = engine.evaluate(
            mode = EngineMode.AUTO,
            userMaxConnections = 16,
            acceptsRanges = true,
            network = wifi,
            batteryAware = true,
            telemetry = EngineTelemetry(
                currentSpeedBps = 0L,
                previousSpeedBps = 0L,
                activeConnections = 2,
                failedAttemptsInWindow = 2,
                stalledConnections = 0,
                serverThrottled = true,
                elapsedMsSinceLastAdjust = 5_000L
            )
        )
        assertTrue(decision.shouldFallbackToSingle)
        assertEquals(1, decision.targetConnections)
    }

    @Test
    fun turboEngine_detectsStalledConnection() {
        val engine = TurboEngine(stallThresholdSeconds = 10L)
        assertFalse(engine.isConnectionStalled(1_000L, 9_999L))
        assertTrue(engine.isConnectionStalled(1_000L, 12_000L))
    }
}
