import { AutomationConfig } from './config';
import { NavigationReturnMode } from './models';
import { PerformanceEngine } from './performanceEngine';

const STORAGE_KEY = 'taskpilot_prefs';

export interface PersistedSettings {
  verifiedCount: number;
  currentCycleLoops: number;
  skippedFullCount: number;
  totalCyclesCompleted: number;
  totalEarnedUsd: number;
  maxLoopsPerCycle: number;
  preferredBrowserPackage: string;
  showOverlayWhenIdle: boolean;
  ocrEnabled: boolean;
  humanModeEnabled: boolean;
  useInstagramLiteIfAvailable: boolean;
  navigationReturnMode: NavigationReturnMode;
  powerLevelPercent: number;
}

export function getDefaultSettings(): PersistedSettings {
  return {
    verifiedCount: 0,
    currentCycleLoops: 0,
    skippedFullCount: 0,
    totalCyclesCompleted: 0,
    totalEarnedUsd: 0,
    maxLoopsPerCycle: AutomationConfig.DEFAULT_MAX_LOOPS_PER_CYCLE,
    preferredBrowserPackage: AutomationConfig.CHROME_PACKAGE,
    showOverlayWhenIdle: true,
    ocrEnabled: AutomationConfig.isOcrSupportedOnDevice(),
    humanModeEnabled: true,
    useInstagramLiteIfAvailable: true,
    navigationReturnMode: NavigationReturnMode.THREE_BUTTON_RECENTS,
    powerLevelPercent: PerformanceEngine.DEFAULT_POWER_PERCENT,
  };
}

export const AutomationRepository = {
  loadSettings(): PersistedSettings {
    const defaults = getDefaultSettings();
    if (typeof window === 'undefined' || !window.localStorage) return defaults;
    try {
      const raw = window.localStorage.getItem(STORAGE_KEY);
      if (!raw) return defaults;
      const parsed = JSON.parse(raw) as Partial<PersistedSettings>;
      const navMode =
        parsed.navigationReturnMode === NavigationReturnMode.THREE_BUTTON_BACK
          ? NavigationReturnMode.THREE_BUTTON_BACK
          : NavigationReturnMode.THREE_BUTTON_RECENTS;
      const rawPower =
        typeof parsed.powerLevelPercent === 'number'
          ? parsed.powerLevelPercent
          : defaults.powerLevelPercent;
      return {
        verifiedCount: typeof parsed.verifiedCount === 'number' ? parsed.verifiedCount : 0,
        currentCycleLoops:
          typeof parsed.currentCycleLoops === 'number' ? parsed.currentCycleLoops : 0,
        skippedFullCount:
          typeof parsed.skippedFullCount === 'number' ? parsed.skippedFullCount : 0,
        totalCyclesCompleted:
          typeof parsed.totalCyclesCompleted === 'number' ? parsed.totalCyclesCompleted : 0,
        totalEarnedUsd: typeof parsed.totalEarnedUsd === 'number' ? parsed.totalEarnedUsd : 0,
        maxLoopsPerCycle:
          typeof parsed.maxLoopsPerCycle === 'number'
            ? Math.max(1, Math.min(200, parsed.maxLoopsPerCycle))
            : defaults.maxLoopsPerCycle,
        preferredBrowserPackage:
          typeof parsed.preferredBrowserPackage === 'string' &&
          parsed.preferredBrowserPackage.length > 0
            ? parsed.preferredBrowserPackage
            : defaults.preferredBrowserPackage,
        showOverlayWhenIdle:
          typeof parsed.showOverlayWhenIdle === 'boolean'
            ? parsed.showOverlayWhenIdle
            : defaults.showOverlayWhenIdle,
        ocrEnabled: AutomationConfig.isOcrSupportedOnDevice()
          ? typeof parsed.ocrEnabled === 'boolean'
            ? parsed.ocrEnabled
            : true
          : false,
        humanModeEnabled:
          typeof parsed.humanModeEnabled === 'boolean'
            ? parsed.humanModeEnabled
            : defaults.humanModeEnabled,
        useInstagramLiteIfAvailable:
          typeof parsed.useInstagramLiteIfAvailable === 'boolean'
            ? parsed.useInstagramLiteIfAvailable
            : defaults.useInstagramLiteIfAvailable,
        navigationReturnMode: navMode,
        powerLevelPercent: Math.max(
          PerformanceEngine.MIN_POWER_PERCENT,
          Math.min(PerformanceEngine.MAX_POWER_PERCENT, rawPower),
        ),
      };
    } catch {
      return defaults;
    }
  },

  saveAll(settings: PersistedSettings): void {
    if (typeof window === 'undefined' || !window.localStorage) return;
    try {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(settings));
    } catch {
      // Ignore quota errors
    }
  },
};
