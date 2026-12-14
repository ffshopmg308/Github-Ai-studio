import type { DeviceHardwareProfile, PerformanceProfile } from './models';

function lerpLong(start: number, end: number, fraction: number): number {
  const f = Math.max(0, Math.min(1, fraction));
  return Math.max(Math.min(start, end), Math.round(start + (end - start) * f));
}

export const PerformanceEngine = {
  MIN_POWER_PERCENT: 10,
  MAX_POWER_PERCENT: 100,
  DEFAULT_POWER_PERCENT: 75,

  detectDeviceHardware(): DeviceHardwareProfile {
    const cpuCores =
      typeof navigator !== 'undefined' && typeof navigator.hardwareConcurrency === 'number'
        ? Math.max(1, navigator.hardwareConcurrency)
        : 4;
    const navWithMem =
      typeof navigator !== 'undefined'
        ? (navigator as Navigator & { deviceMemory?: number })
        : undefined;
    const totalRamGb =
      navWithMem && typeof navWithMem.deviceMemory === 'number' && navWithMem.deviceMemory > 0
        ? navWithMem.deviceMemory
        : 0;
    const isLowRamDevice = totalRamGb > 0 && totalRamGb <= 2;

    return {
      cpuCores,
      totalRamGb,
      isLowRamDevice,
    };
  },

  computeProfile(rawPowerPercent: number, cpuCores = 4): PerformanceProfile {
    const safeCores = Math.max(1, cpuCores);
    const p = Math.max(
      this.MIN_POWER_PERCENT,
      Math.min(this.MAX_POWER_PERCENT, Math.round(rawPowerPercent)),
    );
    const t = (p - this.MIN_POWER_PERCENT) / (this.MAX_POWER_PERCENT - this.MIN_POWER_PERCENT);

    let modeLabel: string;
    if (p >= 90) {
      modeLabel = 'Instantané (~7 ms)';
    } else if (p >= 70) {
      modeLabel = 'Turbo';
    } else if (p >= 45) {
      modeLabel = 'Équilibré';
    } else {
      modeLabel = 'Éco Batterie';
    }

    const fastCurve = t * t;

    const loopFloorDelayMs = lerpLong(150, 7, t);
    const stepPollIntervalMs = lerpLong(750, 75, t);
    const sameActionDebounceMs = lerpLong(1050, 320, t);
    const stepTransitionDelayMs = p >= 95 ? 0 : lerpLong(580, 12, fastCurve);
    const ocrThrottleMs = lerpLong(1100, 190, t);
    const tapGestureDurationMs = lerpLong(60, 12, t);
    const recentsPollMs = lerpLong(340, 70, t);
    const returnSettlementMs = lerpLong(420, 95, t);
    const postVerifyFollowDelayMs = lerpLong(160, 20, t);
    const humanJitterMaxMs = lerpLong(350, 18, t);
    const pixelScanStridePx = p >= 70 ? 2 : 3;

    const maxWorkers = Math.max(2, Math.min(4, Math.floor(safeCores / 2)));
    let rawWorkers: number;
    if (p >= 85) {
      rawWorkers = maxWorkers;
    } else if (p >= 55) {
      rawWorkers = Math.max(2, maxWorkers - 1);
    } else {
      rawWorkers = 1;
    }
    const workerThreads = Math.min(safeCores, rawWorkers);

    const estimatedClickReactionMs =
      stepTransitionDelayMs === 0 && loopFloorDelayMs <= 10
        ? 7
        : stepTransitionDelayMs + loopFloorDelayMs;

    return {
      powerPercent: p,
      modeLabel,
      loopFloorDelayMs,
      stepPollIntervalMs,
      sameActionDebounceMs,
      stepTransitionDelayMs,
      ocrThrottleMs,
      tapGestureDurationMs,
      recentsPollMs,
      returnSettlementMs,
      postVerifyFollowDelayMs,
      humanJitterMaxMs,
      pixelScanStridePx,
      workerThreads,
      useUrgentThreadPriority: p >= 80,
      estimatedClickReactionMs,
    };
  },
};
