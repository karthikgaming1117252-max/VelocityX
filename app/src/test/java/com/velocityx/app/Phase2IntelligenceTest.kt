package com.velocityx.app

import com.velocityx.app.core.engine.EngineTelemetry
import com.velocityx.app.core.engine.RollingThroughputTracker
import com.velocityx.app.core.engine.ServerCapabilities
import com.velocityx.app.core.engine.ServerCapabilityAnalyser
import com.velocityx.app.core.engine.TurboEngine
import com.velocityx.app.core.model.BottleneckKind
import com.velocityx.app.core.model.DownloadItem
import com.velocityx.app.core.model.EngineMode
import com.velocityx.app.core.model.NetworkSnapshot
import com.velocityx.app.core.model.NetworkType
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2IntelligenceTest {

    @Test
    fun turboEngine_ladderEvaluatesAndDetectsThroughputPlateau() {
        val engine = TurboEngine(adjustCooldownMs = 1_000L)
        val wifi = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 90)

        // Gain >= 5% -> steps up along ladder 4 -> 8
        val stepUp = engine.evaluate(
            mode = EngineMode.AUTO,
            userMaxConnections = 32,
            acceptsRanges = true,
            network = wifi,
            batteryAware = true,
            telemetry = EngineTelemetry(
                currentSpeedBps = 10_800_000L,
                previousSpeedBps = 10_000_000L,
                rollingSpeedBps = 10_800_000L,
                activeConnections = 4,
                failedAttemptsInWindow = 0,
                stalledConnections = 0,
                serverThrottled = false,
                elapsedMsSinceLastAdjust = 3_000L
            )
        )
        assertEquals(8, stepUp.targetConnections)
        assertFalse(stepUp.plateauReached)

        // Gain < 5% -> plateau detected, holds at 8 connections instead of thrashing to 16/32
        val plateau = engine.evaluate(
            mode = EngineMode.AUTO,
            userMaxConnections = 32,
            acceptsRanges = true,
            network = wifi,
            batteryAware = true,
            telemetry = EngineTelemetry(
                currentSpeedBps = 10_200_000L,
                previousSpeedBps = 10_000_000L,
                rollingSpeedBps = 10_200_000L,
                activeConnections = 8,
                failedAttemptsInWindow = 0,
                stalledConnections = 0,
                serverThrottled = false,
                elapsedMsSinceLastAdjust = 3_000L
            )
        )
        assertEquals(8, plateau.targetConnections)
        assertTrue(plateau.plateauReached)
    }

    @Test
    fun turboEngine_respectsCustomModeAndLowMemoryCap() {
        val engine = TurboEngine()
        val wifi = NetworkSnapshot(NetworkType.WIFI, isConnected = true, isMetered = false, batteryPercent = 90)

        val customCount = engine.computeInitialConnections(
            mode = EngineMode.CUSTOM,
            userMaxConnections = 12,
            acceptsRanges = true,
            totalBytes = 50L * 1024L * 1024L,
            network = wifi,
            batteryAware = true,
            lowMemoryPressure = false
        )
        assertEquals(12, customCount)

        val memCapped = engine.computeInitialConnections(
            mode = EngineMode.TURBO,
            userMaxConnections = 32,
            acceptsRanges = true,
            totalBytes = 50L * 1024L * 1024L,
            network = wifi,
            batteryAware = true,
            lowMemoryPressure = true
        )
        assertTrue(memCapped <= 4)
    }

    @Test
    fun bottleneckClassifier_identifiesAllBottleneckCategories() {
        val engine = TurboEngine()
        val onlineWifi = NetworkSnapshot(NetworkType.WIFI, isConnected = true, batteryPercent = 80)
        val offline = NetworkSnapshot(NetworkType.NONE, isConnected = false, batteryPercent = 80)

        assertEquals(
            BottleneckKind.OS_RESTRICTION,
            engine.diagnoseBottleneck(offline, false, 0, 0, 0, true, 0, 0, false).first
        )
        assertEquals(
            BottleneckKind.STORAGE,
            engine.diagnoseBottleneck(onlineWifi, false, 10_000_000L, 4_000_000L, 8, true, 0, 0, false).first
        )
        assertEquals(
            BottleneckKind.REMOTE_SERVER,
            engine.diagnoseBottleneck(onlineWifi, false, 1_000_000L, 50_000_000L, 4, true, 0, 0, true).first
        )
        assertEquals(
            BottleneckKind.CONNECTION_MGMT,
            engine.diagnoseBottleneck(onlineWifi, false, 2_000_000L, 50_000_000L, 8, true, 5, 6, false).first
        )
        assertEquals(
            BottleneckKind.INTERNET,
            engine.diagnoseBottleneck(onlineWifi, false, 5_000_000L, 50_000_000L, 8, true, 0, 0, false).first
        )
    }

    @Test
    fun serverCapabilityAnalyser_rejectsResumeOnChangedValidators() {
        val analyser = ServerCapabilityAnalyser(OkHttpClient())
        val existing = DownloadItem(
            id = "d1",
            url = "https://example.com/app.apk",
            fileName = "app.apk",
            savePath = "/tmp/app.apk",
            totalBytes = 10_000L,
            downloadedBytes = 4_000L,
            acceptsRanges = true,
            eTag = "\"v1\""
        )
        val changedETag = ServerCapabilities(
            totalBytes = 10_000L,
            acceptsRanges = true,
            mimeType = "application/vnd.android.package-archive",
            suggestedFileName = "app.apk",
            eTag = "\"v2\"",
            lastModified = null,
            statusCode = 206,
            finalUrl = existing.url
        )
        assertFalse(analyser.validateResume(existing, changedETag).canResume)

        val changedSize = changedETag.copy(eTag = "\"v1\"", totalBytes = 12_000L)
        assertFalse(analyser.validateResume(existing, changedSize).canResume)

        val unchanged = changedETag.copy(eTag = "\"v1\"", totalBytes = 10_000L)
        assertTrue(analyser.validateResume(existing, unchanged).canResume)

        val authRequired = unchanged.copy(requiresAuth = true, statusCode = 401)
        assertFalse(analyser.validateResume(existing, authRequired).canResume)
    }

    @Test
    fun rollingThroughputTracker_computesRealWindowSpeed() {
        val tracker = RollingThroughputTracker(windowMs = 5_000L)
        tracker.record(bytes = 0L, nowMs = 1_000L)
        tracker.record(bytes = 2_000_000L, nowMs = 3_000L)
        val speed = tracker.rollingSpeedBps(nowMs = 3_000L)
        assertEquals(1_000_000L, speed)
    }
}
