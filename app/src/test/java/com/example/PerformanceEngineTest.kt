package com.example

import com.example.automation.PerformanceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceEngineTest {

  @Test
  fun `power 100 unlocks instant click reaction (~7ms) and multi-thread urgent execution`() {
    val profile = PerformanceEngine.computeProfile(rawPowerPercent = 100, cpuCores = 8)

    assertEquals(100, profile.powerPercent)
    assertEquals(0L, profile.stepTransitionDelayMs)
    assertEquals(7L, profile.loopFloorDelayMs)
    assertEquals(7L, profile.estimatedClickReactionMs)
    assertEquals(2, profile.pixelScanStridePx)
    assertEquals(4, profile.workerThreads)
    assertTrue(profile.useUrgentThreadPriority)
  }

  @Test
  fun `higher power strictly decreases poll, ocr, and tap latencies compared to eco`() {
    val eco = PerformanceEngine.computeProfile(rawPowerPercent = 25, cpuCores = 8)
    val balanced = PerformanceEngine.computeProfile(rawPowerPercent = 55, cpuCores = 8)
    val turbo = PerformanceEngine.computeProfile(rawPowerPercent = 90, cpuCores = 8)

    assertTrue(eco.stepPollIntervalMs > balanced.stepPollIntervalMs)
    assertTrue(balanced.stepPollIntervalMs > turbo.stepPollIntervalMs)

    assertTrue(eco.ocrThrottleMs > balanced.ocrThrottleMs)
    assertTrue(balanced.ocrThrottleMs > turbo.ocrThrottleMs)

    assertTrue(eco.tapGestureDurationMs > balanced.tapGestureDurationMs)
    assertTrue(balanced.tapGestureDurationMs > turbo.tapGestureDurationMs)

    assertFalse(eco.useUrgentThreadPriority)
    assertTrue(turbo.useUrgentThreadPriority)
  }

  @Test
  fun `clamps out-of-range power levels safely and respects core count`() {
    val low = PerformanceEngine.computeProfile(rawPowerPercent = -20, cpuCores = 2)
    val high = PerformanceEngine.computeProfile(rawPowerPercent = 250, cpuCores = 2)

    assertEquals(PerformanceEngine.MIN_POWER_PERCENT, low.powerPercent)
    assertEquals(PerformanceEngine.MAX_POWER_PERCENT, high.powerPercent)
    assertTrue(high.workerThreads <= 2)
  }
}
