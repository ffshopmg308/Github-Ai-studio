export const AutomationPhase = {
  IDLE: 'IDLE',
  OPENING_CHROME: 'OPENING_CHROME',
  SELECTING_TASK: 'SELECTING_TASK',
  STARTING_TASK: 'STARTING_TASK',
  OPENING_PROFILE_LINK: 'OPENING_PROFILE_LINK',
  FOLLOWING_PROFILE: 'FOLLOWING_PROFILE',
  VERIFYING_FOLLOWED: 'VERIFYING_FOLLOWED',
  RETURNING_TO_CHROME: 'RETURNING_TO_CHROME',
  VERIFYING_SUBSCRIPTION: 'VERIFYING_SUBSCRIPTION',
  WAITING_POST_VERIFY: 'WAITING_POST_VERIFY',
  CLICKING_NEXT_TASK: 'CLICKING_NEXT_TASK',
  SKIPPING_FULL_TASK: 'SKIPPING_FULL_TASK',
  COOLDOWN_PAUSE: 'COOLDOWN_PAUSE',
  PAUSED: 'PAUSED',
  ERROR: 'ERROR',
} as const;

export type AutomationPhase = (typeof AutomationPhase)[keyof typeof AutomationPhase];

export const PHASE_LABELS: Record<AutomationPhase, string> = {
  IDLE: 'En attente',
  OPENING_CHROME: 'Ouverture du navigateur',
  SELECTING_TASK: "Sélection d'une tâche d'abonnement",
  STARTING_TASK: 'Clic sur « Commencer »',
  OPENING_PROFILE_LINK: 'Ouverture du lien profil',
  FOLLOWING_PROFILE: 'Clic sur « Suivre » (profil)',
  VERIFYING_FOLLOWED: 'Vérification « Suivi(e) »',
  RETURNING_TO_CHROME: 'Retour via Récents / 3 boutons',
  VERIFYING_SUBSCRIPTION: 'Clic sur « Vérifier mon abonnement »',
  WAITING_POST_VERIFY: 'Attente 5 s avant tâche suivante',
  CLICKING_NEXT_TASK: 'Clic sur « Tâche suivante »',
  SKIPPING_FULL_TASK: 'Places prises → « Tâche suivante »',
  COOLDOWN_PAUSE: 'Pause 35 min (50 boucles atteintes)',
  PAUSED: 'En pause',
  ERROR: 'Intervention requise',
};

export const TaskEventStage = {
  SELECT_TASK: 'SELECT_TASK',
  START_TASK: 'START_TASK',
  OPEN_PROFILE_LINK: 'OPEN_PROFILE_LINK',
  FOLLOW_PROFILE: 'FOLLOW_PROFILE',
  RETURN_TO_BROWSER: 'RETURN_TO_BROWSER',
  VERIFY_SUBSCRIPTION: 'VERIFY_SUBSCRIPTION',
  POST_VERIFY_AND_NEXT: 'POST_VERIFY_AND_NEXT',
} as const;

export type TaskEventStage = (typeof TaskEventStage)[keyof typeof TaskEventStage];

export const TASK_EVENT_STAGE_META: Record<TaskEventStage, { stepIndex: number; label: string }> = {
  SELECT_TASK: { stepIndex: 1, label: 'Sélection tâche IG' },
  START_TASK: { stepIndex: 2, label: 'Clic « Commencer »' },
  OPEN_PROFILE_LINK: { stepIndex: 3, label: 'Ouverture du lien IG' },
  FOLLOW_PROFILE: { stepIndex: 4, label: 'Suivi sur Instagram' },
  RETURN_TO_BROWSER: { stepIndex: 5, label: 'Retour au navigateur' },
  VERIFY_SUBSCRIPTION: { stepIndex: 6, label: 'Vérification abonnement' },
  POST_VERIFY_AND_NEXT: { stepIndex: 7, label: 'Attente 5 s & suivante' },
};

export const NavigationReturnMode = {
  THREE_BUTTON_RECENTS: 'THREE_BUTTON_RECENTS',
  THREE_BUTTON_BACK: 'THREE_BUTTON_BACK',
} as const;

export type NavigationReturnMode = (typeof NavigationReturnMode)[keyof typeof NavigationReturnMode];

export const NAVIGATION_RETURN_MODE_INFO: Record<
  NavigationReturnMode,
  { label: string; description: string }
> = {
  THREE_BUTTON_RECENTS: {
    label: 'Navigation 3 boutons (Récents)',
    description: 'Ouvre les Applis récentes (bouton ▢) et clique Brave/Chrome',
  },
  THREE_BUTTON_BACK: {
    label: 'Navigation 3 boutons (Retour)',
    description: 'Utilise le bouton Retour (◁) puis ramène le navigateur si besoin',
  },
};

export const LogLevel = {
  INFO: 'INFO',
  SUCCESS: 'SUCCESS',
  WARNING: 'WARNING',
  ERROR: 'ERROR',
} as const;

export type LogLevel = (typeof LogLevel)[keyof typeof LogLevel];

export interface AutomationLogEntry {
  id: number;
  timestampMs: number;
  level: LogLevel;
  message: string;
}

export interface DeviceHardwareProfile {
  cpuCores: number;
  totalRamGb: number;
  isLowRamDevice: boolean;
}

export interface PerformanceProfile {
  powerPercent: number;
  modeLabel: string;
  loopFloorDelayMs: number;
  stepPollIntervalMs: number;
  sameActionDebounceMs: number;
  stepTransitionDelayMs: number;
  ocrThrottleMs: number;
  tapGestureDurationMs: number;
  recentsPollMs: number;
  returnSettlementMs: number;
  postVerifyFollowDelayMs: number;
  humanJitterMaxMs: number;
  pixelScanStridePx: number;
  workerThreads: number;
  useUrgentThreadPriority: boolean;
  estimatedClickReactionMs: number;
}

export interface AutomationState {
  isRunning: boolean;
  isPaused: boolean;
  isAccessibilityEnabled: boolean;
  isOverlayPermissionGranted: boolean;
  isBatteryOptimizationIgnored: boolean;
  androidSdkInt: number;
  androidRelease: string;
  isOcrSupportedOnDevice: boolean;
  isInstagramLiteInstalled: boolean;
  useInstagramLiteIfAvailable: boolean;
  navigationReturnMode: NavigationReturnMode;
  phase: AutomationPhase;
  verifiedCount: number;
  currentCycleLoops: number;
  maxLoopsPerCycle: number;
  skippedFullCount: number;
  totalCyclesCompleted: number;
  totalEarnedUsd: number;
  pendingRewardUsd: number;
  cooldownRemainingMs: number;
  postVerifyRemainingMs: number;
  hasFollowedCurrentTask: boolean;
  activeTargetHandle: string | null;
  preferredBrowserPackage: string;
  showOverlayWhenIdle: boolean;
  ocrEnabled: boolean;
  humanModeEnabled: boolean;
  powerLevelPercent: number;
  cpuCores: number;
  totalRamGb: number;
  isLowRamDevice: boolean;
  lastReactionLatencyMs: number;
  isHudClosedByUser: boolean;
  hudTelemetry: string;
  logs: AutomationLogEntry[];
}

export function formatEarningsUsd(amount: number): string {
  return `$${amount.toFixed(4)}`;
}

export function getSuccessRatePercent(verifiedCount: number, skippedFullCount: number): number {
  const total = verifiedCount + skippedFullCount;
  if (total <= 0) return 100;
  return Math.max(0, Math.min(100, Math.trunc((verifiedCount * 100) / total)));
}

export function getEffectiveOcrEnabled(state: AutomationState): boolean {
  return state.isOcrSupportedOnDevice && state.ocrEnabled;
}

export function formatHardwareSummary(cpuCores: number, totalRamGb: number): string {
  if (totalRamGb > 0) {
    return `${cpuCores} cœurs CPU • ${totalRamGb.toFixed(1)} Go RAM`;
  }
  return `${cpuCores} cœurs CPU`;
}
