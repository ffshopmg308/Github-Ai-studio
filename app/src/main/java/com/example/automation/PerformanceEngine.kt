package com.example.automation

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher

data class DeviceHardwareProfile(
  val cpuCores: Int,
  val totalRamGb: Double,
  val isLowRamDevice: Boolean,
)

data class PerformanceProfile(
  val powerPercent: Int,
  val modeLabel: String,
  val loopFloorDelayMs: Long,
  val stepPollIntervalMs: Long,
  val sameActionDebounceMs: Long,
  val stepTransitionDelayMs: Long,
  val ocrThrottleMs: Long,
  val tapGestureDurationMs: Long,
  val recentsPollMs: Long,
  val returnSettlementMs: Long,
  val postVerifyFollowDelayMs: Long,
  val humanJitterMaxMs: Long,
  val pixelScanStridePx: Int,
  val workerThreads: Int,
  val useUrgentThreadPriority: Boolean,
) {
  val estimatedClickReactionMs: Long
    get() = if (stepTransitionDelayMs == 0L && loopFloorDelayMs <= 10L) 7L else (stepTransitionDelayMs + loopFloorDelayMs)
}

object PerformanceEngine {

  const val MIN_POWER_PERCENT = 10
  const val MAX_POWER_PERCENT = 100
  const val DEFAULT_POWER_PERCENT = 75

  fun detectDeviceHardware(context: Context): DeviceHardwareProfile {
    val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    val hasMem = runCatching { am?.getMemoryInfo(memInfo) }.isSuccess
    val totalRamGb =
      if (hasMem && memInfo.totalMem > 0L) {
        memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
      } else {
        0.0
      }
    val lowRam = if (hasMem) memInfo.lowMemory else false
    return DeviceHardwareProfile(
      cpuCores = cpuCores,
      totalRamGb = totalRamGb,
      isLowRamDevice = lowRam,
    )
  }

  fun computeProfile(
    rawPowerPercent: Int,
    cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
  ): PerformanceProfile {
    val p = rawPowerPercent.coerceIn(MIN_POWER_PERCENT, MAX_POWER_PERCENT)
    // Normalized 0f (at 10%) -> 1f (at 100%)
    val t = (p - MIN_POWER_PERCENT).toFloat() / (MAX_POWER_PERCENT - MIN_POWER_PERCENT).toFloat()

    val modeLabel =
      when {
        p >= 90 -> "Instantané (~7 ms)"
        p >= 70 -> "Turbo"
        p >= 45 -> "Équilibré"
        else -> "Éco Batterie"
      }

    // Smooth non-linear curve so 95-100% unlocks ultra-low ~7ms dispatch latency
    val fastCurve = t * t

    val loopFloorDelayMs = lerpLong(150L, 7L, t)
    val stepPollIntervalMs = lerpLong(750L, 75L, t)
    val sameActionDebounceMs = lerpLong(1_050L, 320L, t)
    val stepTransitionDelayMs =
      if (p >= 95) 0L
      else lerpLong(580L, 12L, fastCurve)
    val ocrThrottleMs = lerpLong(1_100L, 190L, t)
    val tapGestureDurationMs = lerpLong(60L, 12L, t)
    val recentsPollMs = lerpLong(340L, 70L, t)
    val returnSettlementMs = lerpLong(420L, 95L, t)
    val postVerifyFollowDelayMs = lerpLong(160L, 20L, t)
    val humanJitterMaxMs = lerpLong(350L, 18L, t)
    val pixelScanStridePx = if (p >= 70) 2 else 3

    val maxWorkers = (cpuCores / 2).coerceIn(2, 4)
    val workerThreads =
      when {
        p >= 85 -> maxWorkers
        p >= 55 -> maxOf(2, maxWorkers - 1)
        else -> 1
      }.coerceAtMost(cpuCores.coerceAtLeast(1))

    return PerformanceProfile(
      powerPercent = p,
      modeLabel = modeLabel,
      loopFloorDelayMs = loopFloorDelayMs,
      stepPollIntervalMs = stepPollIntervalMs,
      sameActionDebounceMs = sameActionDebounceMs,
      stepTransitionDelayMs = stepTransitionDelayMs,
      ocrThrottleMs = ocrThrottleMs,
      tapGestureDurationMs = tapGestureDurationMs,
      recentsPollMs = recentsPollMs,
      returnSettlementMs = returnSettlementMs,
      postVerifyFollowDelayMs = postVerifyFollowDelayMs,
      humanJitterMaxMs = humanJitterMaxMs,
      pixelScanStridePx = pixelScanStridePx,
      workerThreads = workerThreads,
      useUrgentThreadPriority = p >= 80,
    )
  }

  private fun lerpLong(start: Long, end: Long, fraction: Float): Long {
    val f = fraction.coerceIn(0f, 1f)
    return (start + (end - start) * f).roundToLong().coerceAtLeast(minOf(start, end))
  }
}

object PowerDispatcherManager {
  private var activeThreads: Int = -1
  private var activeUrgent: Boolean = false
  private var executor: ExecutorService? = null
  private var cachedDispatcher: CoroutineDispatcher? = null

  @Synchronized
  fun dispatcherFor(profile: PerformanceProfile): CoroutineDispatcher {
    if (
      cachedDispatcher != null &&
        activeThreads == profile.workerThreads &&
        activeUrgent == profile.useUrgentThreadPriority
    ) {
      return cachedDispatcher!!
    }

    val previous = executor
    val threadCounter = AtomicInteger(1)
    val urgent = profile.useUrgentThreadPriority
    val count = profile.workerThreads.coerceIn(1, 4)

    val newExecutor =
      Executors.newFixedThreadPool(count) { runnable ->
        Thread(
          {
            runCatching {
              Process.setThreadPriority(
                if (urgent) Process.THREAD_PRIORITY_URGENT_DISPLAY
                else Process.THREAD_PRIORITY_MORE_FAVORABLE,
              )
            }
            runnable.run()
          },
          "prbot-worker-${threadCounter.getAndIncrement()}",
        ).apply {
          isDaemon = true
          priority = if (urgent) Thread.MAX_PRIORITY else (Thread.NORM_PRIORITY + 1)
        }
      }

    val nextDispatcher = newExecutor.asCoroutineDispatcher()
    executor = newExecutor
    cachedDispatcher = nextDispatcher
    activeThreads = count
    activeUrgent = urgent
    runCatching { previous?.shutdown() }
    return nextDispatcher
  }

  @Synchronized
  fun shutdown() {
    runCatching { executor?.shutdownNow() }
    executor = null
    cachedDispatcher = null
    activeThreads = -1
  }
}
