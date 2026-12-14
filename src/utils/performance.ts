import { PerformanceProfile } from '../types/automation';

export const MIN_POWER_PERCENT = 10;
export const MAX_POWER_PERCENT = 100;
export const DEFAULT_POWER_PERCENT = 75;

export function computeProfile(
  rawPowerPercent: number,
  cpuCores: number = 8
): PerformanceProfile {
  const p = Math.max(MIN_POWER_PERCENT, Math.min(MAX_POWER_PERCENT, rawPowerPercent));
  const t = (p - MIN_POWER_PERCENT) / (MAX_POWER_PERCENT - MIN_POWER_PERCENT);

  let modeLabel = "Équilibré";
  if (p >= 90) modeLabel = "Instantané (~7 ms)";
  else if (p >= 70) modeLabel = "Turbo";
  else if (p >= 45) modeLabel = "Équilibré";
  else modeLabel = "Éco Batterie";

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

  const maxWorkers = Math.max(2, Math.min(4, Math.floor(cpuCores / 2)));
  const workerThreads = p >= 85 ? maxWorkers : p >= 55 ? Math.max(2, maxWorkers - 1) : 1;

  const estimatedClickReactionMs = stepTransitionDelayMs === 0 && loopFloorDelayMs <= 10 ? 7 : (stepTransitionDelayMs + loopFloorDelayMs);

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
}

function lerpLong(start: number, end: number, fraction: number): number {
  const f = Math.max(0, Math.min(1, fraction));
  return Math.round(start + (end - start) * f);
}
