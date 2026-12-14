

export enum AutomationPhase {
  IDLE = "En attente",
  OPENING_CHROME = "Ouverture du navigateur",
  SELECTING_TASK = "Sélection d'une tâche d'abonnement",
  STARTING_TASK = "Clic sur « Commencer »",
  OPENING_PROFILE_LINK = "Ouverture du lien profil",
  FOLLOWING_PROFILE = "Clic sur « Suivre » (profil)",
  VERIFYING_FOLLOWED = "Vérification « Suivi(e) »",
  RETURNING_TO_CHROME = "Retour au navigateur",
  VERIFYING_SUBSCRIPTION = "Clic sur « Vérifier mon abonnement »",
  WAITING_POST_VERIFY = "Attente 5 s avant tâche suivante",
  CLICKING_NEXT_TASK = "Clic sur « Tâche suivante »",
  SKIPPING_FULL_TASK = "Places prises → « Tâche suivante »",
  COOLDOWN_PAUSE = "Pause 35 min (50 boucles atteintes)",
  PAUSED = "En pause",
  ERROR = "Intervention requise",
}

export enum TaskEventStage {
  SELECT_TASK = 1,
  START_TASK = 2,
  OPEN_PROFILE_LINK = 3,
  FOLLOW_PROFILE = 4,
  RETURN_TO_BROWSER = 5,
  VERIFY_SUBSCRIPTION = 6,
  POST_VERIFY_AND_NEXT = 7,
}

export enum NavigationReturnMode {
  THREE_BUTTON_RECENTS = "THREE_BUTTON_RECENTS",
  THREE_BUTTON_BACK = "THREE_BUTTON_BACK",
}

export enum LogLevel {
  INFO = "INFO",
  SUCCESS = "SUCCESS",
  WARNING = "WARNING",
  ERROR = "ERROR",
}

export interface AutomationLogEntry {
  id: number;
  timestampMs: number;
  level: LogLevel;
  message: string;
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

  // Computed properties
  formattedEarningsUsd: string;
  effectiveOcrEnabled: boolean;
  performanceProfile: PerformanceProfile;
  formattedHardwareSummary: string;
}
