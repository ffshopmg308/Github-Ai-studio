import { CalibrationCache } from './calibrationCache';
import { AutomationConfig } from './config';
import {
  AutomationLogEntry,
  AutomationPhase,
  AutomationState,
  LogLevel,
  NavigationReturnMode,
  TaskEventStage,
} from './models';
import { NodeCalibrator, UiNodeSnapshot } from './nodeCalibrator';
import { PerformanceEngine } from './performanceEngine';
import { AutomationRepository } from './repository';

const SAMPLE_TASKS = [
  { handle: '@kerim03_celik', rewardUsd: 0.0028 },
  { handle: '@adarpoonawalla', rewardUsd: 0.0043 },
  { handle: '@ann.applesweet', rewardUsd: 0.0031 },
  { handle: '@noahjt0_', rewardUsd: 0.0025 },
  { handle: '@massphere85', rewardUsd: 0.0020 },
  { handle: '@joh_nah_308', rewardUsd: 0.0035 },
];

type StateListener = (state: AutomationState) => void;

function createNode(
  id: number,
  text: string | null,
  top: number,
  bottom: number,
  options?: {
    left?: number;
    right?: number;
    viewId?: string | null;
    clickable?: boolean;
    enabled?: boolean;
  },
): UiNodeSnapshot {
  return {
    id,
    parentId: null,
    viewIdResourceName: options?.viewId ?? null,
    className: 'android.widget.Button',
    text,
    contentDescription: null,
    bounds: {
      left: options?.left ?? 50,
      top,
      right: options?.right ?? 1030,
      bottom,
    },
    isClickable: options?.clickable ?? true,
    isVisibleToUser: true,
    isEnabled: options?.enabled ?? true,
    depth: 2,
  };
}

class AutomationCoordinatorImpl {
  private state: AutomationState;
  private listeners = new Set<StateListener>();
  private nextLogId = 1;
  private loopTimer: number | null = null;
  private cooldownTimer: number | null = null;
  private postVerifyTimer: number | null = null;
  private taskCursor = 0;
  private simStage: TaskEventStage = TaskEventStage.SELECT_TASK;
  private simFollowed = false;
  private simFullSpotTick = false;

  constructor() {
    const saved = AutomationRepository.loadSettings();
    const hw = PerformanceEngine.detectDeviceHardware();
    this.state = {
      isRunning: false,
      isPaused: false,
      isAccessibilityEnabled: false,
      isOverlayPermissionGranted: false,
      isBatteryOptimizationIgnored: false,
      androidSdkInt: 35,
      androidRelease: '15',
      isOcrSupportedOnDevice: AutomationConfig.isOcrSupportedOnDevice(35),
      isInstagramLiteInstalled: true,
      useInstagramLiteIfAvailable: saved.useInstagramLiteIfAvailable,
      navigationReturnMode: saved.navigationReturnMode,
      phase: AutomationPhase.IDLE,
      verifiedCount: saved.verifiedCount,
      currentCycleLoops: saved.currentCycleLoops,
      maxLoopsPerCycle: saved.maxLoopsPerCycle,
      skippedFullCount: saved.skippedFullCount,
      totalCyclesCompleted: saved.totalCyclesCompleted,
      totalEarnedUsd: saved.totalEarnedUsd,
      pendingRewardUsd: 0,
      cooldownRemainingMs: 0,
      postVerifyRemainingMs: 0,
      hasFollowedCurrentTask: false,
      activeTargetHandle: null,
      preferredBrowserPackage: saved.preferredBrowserPackage,
      showOverlayWhenIdle: saved.showOverlayWhenIdle,
      ocrEnabled: saved.ocrEnabled,
      humanModeEnabled: saved.humanModeEnabled,
      powerLevelPercent: saved.powerLevelPercent,
      cpuCores: hw.cpuCores,
      totalRamGb: hw.totalRamGb,
      isLowRamDevice: hw.isLowRamDevice,
      lastReactionLatencyMs: 0,
      isHudClosedByUser: false,
      hudTelemetry: 'Prêt — en attente de démarrage',
      logs: [],
    };
  }

  getState(): AutomationState {
    return this.state;
  }

  subscribe(listener: StateListener): () => void {
    this.listeners.add(listener);
    listener(this.state);
    return () => {
      this.listeners.delete(listener);
    };
  }

  private emit(updater: (prev: AutomationState) => AutomationState): void {
    this.state = updater(this.state);
    this.listeners.forEach((listener) => listener(this.state));
  }

  private persist(): void {
    const s = this.state;
    AutomationRepository.saveAll({
      verifiedCount: s.verifiedCount,
      currentCycleLoops: s.currentCycleLoops,
      skippedFullCount: s.skippedFullCount,
      totalCyclesCompleted: s.totalCyclesCompleted,
      totalEarnedUsd: s.totalEarnedUsd,
      maxLoopsPerCycle: s.maxLoopsPerCycle,
      preferredBrowserPackage: s.preferredBrowserPackage,
      showOverlayWhenIdle: s.showOverlayWhenIdle,
      ocrEnabled: s.ocrEnabled,
      humanModeEnabled: s.humanModeEnabled,
      useInstagramLiteIfAvailable: s.useInstagramLiteIfAvailable,
      navigationReturnMode: s.navigationReturnMode,
      powerLevelPercent: s.powerLevelPercent,
    });
  }

  log(level: LogLevel, message: string): void {
    const now = Date.now();
    this.emit((prev) => {
      const latest = prev.logs[0];
      if (latest && latest.message === message && now - latest.timestampMs < 4000) {
        return { ...prev, hudTelemetry: message };
      }
      const entry: AutomationLogEntry = {
        id: this.nextLogId++,
        timestampMs: now,
        level,
        message,
      };
      return {
        ...prev,
        logs: [entry, ...prev.logs].slice(0, 60),
        hudTelemetry: message,
      };
    });
  }

  enableAccessibility(): void {
    const wasEnabled = this.state.isAccessibilityEnabled;
    if (wasEnabled) return;
    this.emit((prev) => ({ ...prev, isAccessibilityEnabled: true }));
    this.log(
      LogLevel.INFO,
      `Service d'accessibilité connecté (${AutomationConfig.androidCompatibilitySummary(
        this.state.androidSdkInt,
        this.state.androidRelease,
      )}).`,
    );
  }

  grantOverlayPermission(): void {
    if (this.state.isOverlayPermissionGranted) return;
    this.emit((prev) => ({ ...prev, isOverlayPermissionGranted: true }));
    this.log(LogLevel.INFO, 'Superposition flottante OSD autorisée.');
  }

  ignoreBatteryOptimization(): void {
    if (this.state.isBatteryOptimizationIgnored) return;
    this.emit((prev) => ({ ...prev, isBatteryOptimizationIgnored: true }));
    this.log(LogLevel.INFO, 'Restriction batterie désactivée (Sans restriction).');
  }

  closeOverlayFromHud(): void {
    this.emit((prev) => ({
      ...prev,
      isHudClosedByUser: true,
      showOverlayWhenIdle: false,
    }));
    this.persist();
    this.log(LogLevel.INFO, 'Menu flottant fermé (réactivable depuis le tableau de bord).');
  }

  reopenOverlayFromDashboard(): void {
    this.emit((prev) => ({
      ...prev,
      isHudClosedByUser: false,
      showOverlayWhenIdle: true,
    }));
    this.persist();
  }

  setShowOverlayWhenIdle(show: boolean): void {
    if (show) {
      this.reopenOverlayFromDashboard();
    } else {
      this.emit((prev) => ({ ...prev, showOverlayWhenIdle: false }));
      this.persist();
    }
  }

  selectBrowser(packageName: string): void {
    this.emit((prev) => ({ ...prev, preferredBrowserPackage: packageName }));
    this.persist();
  }

  setNavigationReturnMode(mode: NavigationReturnMode): void {
    this.emit((prev) => ({ ...prev, navigationReturnMode: mode }));
    this.persist();
  }

  setUseInstagramLiteIfAvailable(enabled: boolean): void {
    this.emit((prev) => ({ ...prev, useInstagramLiteIfAvailable: enabled }));
    this.persist();
  }

  setOcrEnabled(enabled: boolean): void {
    this.emit((prev) => ({
      ...prev,
      ocrEnabled: prev.isOcrSupportedOnDevice ? enabled : false,
    }));
    this.persist();
  }

  setHumanModeEnabled(enabled: boolean): void {
    this.emit((prev) => ({ ...prev, humanModeEnabled: enabled }));
    this.persist();
  }

  setPowerLevelPercent(percent: number): void {
    const clamped = Math.max(
      PerformanceEngine.MIN_POWER_PERCENT,
      Math.min(PerformanceEngine.MAX_POWER_PERCENT, Math.round(percent)),
    );
    this.emit((prev) => ({ ...prev, powerLevelPercent: clamped }));
    this.persist();
  }

  adjustMaxLoops(delta: number): void {
    const next = Math.max(5, Math.min(100, this.state.maxLoopsPerCycle + delta));
    this.emit((prev) => ({ ...prev, maxLoopsPerCycle: next }));
    this.persist();
  }

  resetStats(): void {
    this.emit((prev) => ({
      ...prev,
      verifiedCount: 0,
      currentCycleLoops: 0,
      skippedFullCount: 0,
      totalCyclesCompleted: 0,
      totalEarnedUsd: 0,
      pendingRewardUsd: 0,
    }));
    this.persist();
    this.log(LogLevel.INFO, 'Compteurs et gains réinitialisés.');
  }

  openBrowserPreview(): void {
    const browserName = AutomationConfig.displayNameForPackage(this.state.preferredBrowserPackage);
    this.log(LogLevel.INFO, `→ Ouverture de pr.social/tasks dans ${browserName}`);
    if (typeof window !== 'undefined') {
      window.open(AutomationConfig.TARGET_TASKS_URL, '_blank', 'noopener,noreferrer');
    }
  }

  startAutomation(): void {
    if (!this.state.isAccessibilityEnabled) {
      this.log(LogLevel.WARNING, "Activez d'abord le service d'accessibilité Android.");
      return;
    }
    this.clearTimers();
    this.simStage = TaskEventStage.SELECT_TASK;
    this.simFollowed = false;
    this.simFullSpotTick = false;

    const current = this.state;
    this.emit((prev) => ({
      ...prev,
      isRunning: true,
      isPaused: false,
      isHudClosedByUser: false,
      hasFollowedCurrentTask: false,
      pendingRewardUsd: 0,
      activeTargetHandle: null,
      phase: AutomationPhase.OPENING_CHROME,
    }));

    this.log(
      LogLevel.INFO,
      `Démarrage (boucle ${current.currentCycleLoops}/${current.maxLoopsPerCycle} tâches vérifiées).`,
    );
    this.scheduleNextTick(150);
  }

  togglePause(): void {
    if (!this.state.isRunning) return;
    const nextPaused = !this.state.isPaused;
    this.emit((prev) => ({
      ...prev,
      isPaused: nextPaused,
      phase: nextPaused ? AutomationPhase.PAUSED : AutomationPhase.SELECTING_TASK,
    }));
    this.log(
      LogLevel.INFO,
      nextPaused ? 'Automatisation mise en pause.' : "Reprise de l'automatisation.",
    );
    if (!nextPaused) {
      if (this.state.cooldownRemainingMs > 0) {
        this.emit((prev) => ({ ...prev, phase: AutomationPhase.COOLDOWN_PAUSE }));
        this.runCooldownTimer();
      } else {
        this.scheduleNextTick(200);
      }
    } else {
      this.clearTimers();
    }
  }

  stopAutomation(): void {
    this.clearTimers();
    this.emit((prev) => ({
      ...prev,
      isRunning: false,
      isPaused: false,
      cooldownRemainingMs: 0,
      postVerifyRemainingMs: 0,
      hasFollowedCurrentTask: false,
      pendingRewardUsd: 0,
      activeTargetHandle: null,
      phase: AutomationPhase.IDLE,
    }));
    this.log(LogLevel.INFO, 'Automatisation arrêtée.');
  }

  private clearTimers(): void {
    if (this.loopTimer !== null) {
      window.clearTimeout(this.loopTimer);
      this.loopTimer = null;
    }
    if (this.cooldownTimer !== null) {
      window.clearInterval(this.cooldownTimer);
      this.cooldownTimer = null;
    }
    if (this.postVerifyTimer !== null) {
      window.clearInterval(this.postVerifyTimer);
      this.postVerifyTimer = null;
    }
  }

  private scheduleNextTick(baseDelayMs?: number): void {
    if (this.loopTimer !== null) {
      window.clearTimeout(this.loopTimer);
    }
    const perf = PerformanceEngine.computeProfile(this.state.powerLevelPercent, this.state.cpuCores);
    const jitter =
      this.state.humanModeEnabled && perf.humanJitterMaxMs > 0
        ? Math.floor(Math.random() * perf.humanJitterMaxMs)
        : 0;
    const delay = (baseDelayMs ?? Math.max(420, perf.stepPollIntervalMs * 2)) + jitter;
    this.loopTimer = window.setTimeout(() => {
      this.runTick();
    }, delay);
  }

  private runTick(): void {
    const s = this.state;
    if (!s.isRunning || s.isPaused) return;

    const perf = PerformanceEngine.computeProfile(s.powerLevelPercent, s.cpuCores);
    const startNs = performance.now();
    const browserPkg = s.preferredBrowserPackage;
    const target = SAMPLE_TASKS[this.taskCursor % SAMPLE_TASKS.length];
    const w = 1080;
    const h = 2400;
    CalibrationCache.ensureScreenSize(w, h);

    // Phase 1: Opening browser -> pr.social/tasks
    if (s.phase === AutomationPhase.OPENING_CHROME) {
      const browserName = AutomationConfig.displayNameForPackage(browserPkg);
      this.emit((prev) => ({
        ...prev,
        phase: AutomationPhase.SELECTING_TASK,
        hudTelemetry: `Page pr.social/tasks prête dans ${browserName}`,
      }));
      this.log(LogLevel.INFO, `→ Ouverture de pr.social/tasks (${browserName})`);
      this.simStage = TaskEventStage.SELECT_TASK;
      this.scheduleNextTick();
      return;
    }

    // Build synthetic UI nodes for the active pipeline stage and pass through NodeCalibrator
    let pkg = browserPkg;
    let nodes: UiNodeSnapshot[] = [];

    switch (this.simStage) {
      case TaskEventStage.SELECT_TASK:
        nodes = [
          createNode(1, 'pr.social/tasks', 110, 200, { viewId: `${browserPkg}:id/url_bar` }),
          createNode(2, 'Abonnement sur Instagram', 1050, 1130),
          createNode(3, 'Abonnement sur Instagram', 1260, 1340),
        ];
        break;
      case TaskEventStage.START_TASK:
        nodes = [
          createNode(1, 'pr.social/tasks', 110, 200, { viewId: `${browserPkg}:id/url_bar` }),
          createNode(2, target.handle, 980, 1040, { clickable: false }),
          createNode(3, 'Le lien apparaît une fois la tâche commencée.', 1480, 1540, {
            clickable: false,
          }),
          createNode(4, `Commencer · $${target.rewardUsd.toFixed(4)}`, 1940, 2080),
        ];
        break;
      case TaskEventStage.OPEN_PROFILE_LINK:
        nodes = [
          createNode(1, 'pr.social/tasks', 110, 200, { viewId: `${browserPkg}:id/url_bar` }),
          createNode(2, target.handle, 940, 1000, { clickable: false }),
          createNode(3, 'Ouvrez le profil et suivez-le', 1180, 1240, { clickable: false }),
          createNode(4, `https://www.instagram.com/${target.handle.slice(1)}`, 1280, 1380, {
            left: 80,
            right: 900,
          }),
          createNode(5, 'Vérifier mon abonnement', 1850, 1980),
        ];
        break;
      case TaskEventStage.FOLLOW_PROFILE:
        pkg =
          s.useInstagramLiteIfAvailable && s.isInstagramLiteInstalled
            ? AutomationConfig.INSTAGRAM_LITE_PACKAGE
            : AutomationConfig.INSTAGRAM_PACKAGE;
        if (!this.simFollowed) {
          nodes = [
            createNode(1, 'publications', 460, 500, { left: 340, right: 540, clickable: false }),
            createNode(2, 'followers', 460, 500, { left: 600, right: 780, clickable: false }),
            createNode(3, 'Suivre', 610, 700, { left: 35, right: 480 }),
            createNode(4, 'Envoyer un message', 610, 700, { left: 495, right: 940 }),
          ];
        } else {
          nodes = [
            createNode(1, 'publications', 460, 500, { left: 340, right: 540, clickable: false }),
            createNode(2, 'followers', 460, 500, { left: 600, right: 780, clickable: false }),
            createNode(3, 'Suivi(e) ⌄', 610, 700, { left: 35, right: 480 }),
            createNode(4, 'Envoyer un message', 610, 700, { left: 495, right: 940 }),
          ];
        }
        break;
      case TaskEventStage.RETURN_TO_BROWSER: {
        const navLabel =
          s.navigationReturnMode === NavigationReturnMode.THREE_BUTTON_RECENTS
            ? 'Récents (▢)'
            : 'Retour (◁)';
        const browserName = AutomationConfig.displayNameForPackage(browserPkg);
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.RETURNING_TO_CHROME,
          hudTelemetry: `Retour vers ${browserName} via ${navLabel}`,
        }));
        this.log(LogLevel.INFO, `↩ Retour ${browserName} (${navLabel})`);
        this.simStage = TaskEventStage.VERIFY_SUBSCRIPTION;
        this.scheduleNextTick();
        return;
      }
      case TaskEventStage.VERIFY_SUBSCRIPTION:
        nodes = [
          createNode(1, 'pr.social/tasks', 110, 200, { viewId: `${browserPkg}:id/url_bar` }),
          createNode(
            2,
            `https://www.instagram.com/${target.handle.slice(1)}`,
            1320,
            1440,
            { left: 80, right: 900 },
          ),
          createNode(3, 'Vérifier mon abonnement', 1850, 1980),
        ];
        break;
      case TaskEventStage.POST_VERIFY_AND_NEXT:
        if (this.simFullSpotTick) {
          nodes = [
            createNode(1, 'Toutes les places sont prises', 1760, 1860, { clickable: false }),
            createNode(2, 'Tâche suivante', 1940, 2070),
          ];
        } else {
          nodes = [
            createNode(1, 'En vérification', 1320, 1390, { clickable: false }),
            createNode(2, 'Tâche suivante', 1800, 1930),
          ];
        }
        break;
    }

    const decision = NodeCalibrator.analyzeScreen({
      packageName: pkg,
      nodes,
      screenWidth: w,
      screenHeight: h,
      hasFollowedCurrentTask: s.hasFollowedCurrentTask,
      preferInstagramLite: s.useInstagramLiteIfAvailable,
      expectedStage: this.simStage,
    });

    const elapsedMs = Math.max(
      perf.estimatedClickReactionMs,
      Math.round(performance.now() - startNs) + perf.estimatedClickReactionMs,
    );

    switch (decision.type) {
      case 'TapSubscriptionTask':
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.SELECTING_TASK,
          hasFollowedCurrentTask: false,
          pendingRewardUsd: 0,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.log(LogLevel.INFO, '→ Tâche IG sélectionnée');
        // Roughly 1 in 6 tasks encounters "Toutes les places sont prises"
        this.simFullSpotTick = (this.taskCursor + 1) % 6 === 0;
        this.simStage = this.simFullSpotTick
          ? TaskEventStage.POST_VERIFY_AND_NEXT
          : TaskEventStage.START_TASK;
        this.scheduleNextTick();
        break;

      case 'TapStartTask':
        CalibrationCache.recordStart(decision.tapX, decision.tapY, w, h);
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.STARTING_TASK,
          activeTargetHandle: decision.targetHandle,
          pendingRewardUsd: decision.rewardUsd ?? 0,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.log(
          LogLevel.INFO,
          `→ Clic « Commencer » ${decision.targetHandle ?? ''} ($${(
            decision.rewardUsd ?? 0
          ).toFixed(4)})`,
        );
        this.simStage = TaskEventStage.OPEN_PROFILE_LINK;
        this.scheduleNextTick();
        break;

      case 'TapProfileLink':
        CalibrationCache.recordProfileLink(decision.tapX, decision.tapY, w, h);
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.OPENING_PROFILE_LINK,
          activeTargetHandle: decision.targetHandle ?? prev.activeTargetHandle,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.log(
          LogLevel.INFO,
          `→ Ouverture du profil ${decision.targetHandle ?? s.activeTargetHandle ?? ''}`,
        );
        this.simFollowed = false;
        this.simStage = TaskEventStage.FOLLOW_PROFILE;
        this.scheduleNextTick();
        break;

      case 'TapFollowButton':
        CalibrationCache.recordFollow(decision.tapX, decision.tapY, w, h);
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.FOLLOWING_PROFILE,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.log(LogLevel.INFO, '→ Clic sur « Suivre »');
        this.simFollowed = true;
        this.scheduleNextTick();
        break;

      case 'FollowVerified':
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.VERIFYING_FOLLOWED,
          hasFollowedCurrentTask: true,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.log(LogLevel.SUCCESS, `✓ Suivi confirmé (${decision.matchedLabel})`);
        this.simStage = TaskEventStage.RETURN_TO_BROWSER;
        this.scheduleNextTick();
        break;

      case 'TapVerifySubscription':
        CalibrationCache.recordVerify(decision.tapX, decision.tapY, w, h);
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.VERIFYING_SUBSCRIPTION,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.log(LogLevel.INFO, '→ Clic sur « Vérifier mon abonnement »');
        this.simStage = TaskEventStage.POST_VERIFY_AND_NEXT;
        this.scheduleNextTick();
        break;

      case 'TapNextTaskImmediate':
        CalibrationCache.recordNextTask(decision.tapX, decision.tapY, w, h);
        this.emit((prev) => ({
          ...prev,
          phase: AutomationPhase.SKIPPING_FULL_TASK,
          skippedFullCount: prev.skippedFullCount + 1,
          pendingRewardUsd: 0,
          activeTargetHandle: null,
          lastReactionLatencyMs: elapsedMs,
        }));
        this.persist();
        this.log(LogLevel.WARNING, 'Places prises → « Tâche suivante » (hors boucle)');
        this.taskCursor += 1;
        this.simFullSpotTick = false;
        this.simFollowed = false;
        this.simStage = TaskEventStage.SELECT_TASK;
        this.scheduleNextTick();
        break;

      case 'WaitAndTapNextTask':
        CalibrationCache.recordNextTask(decision.tapX, decision.tapY, w, h);
        this.runPostVerifyWait(elapsedMs);
        break;

      default:
        this.scheduleNextTick();
        break;
    }
  }

  private runPostVerifyWait(reactionLatencyMs: number): void {
    let remaining: number = AutomationConfig.POST_VERIFY_WAIT_MS;
    this.emit((prev) => ({
      ...prev,
      phase: AutomationPhase.WAITING_POST_VERIFY,
      postVerifyRemainingMs: remaining,
      lastReactionLatencyMs: reactionLatencyMs,
      hudTelemetry: 'Vérification soumise — attente 5 s avant tâche suivante',
    }));

    if (this.postVerifyTimer !== null) {
      window.clearInterval(this.postVerifyTimer);
    }

    this.postVerifyTimer = window.setInterval(() => {
      if (!this.state.isRunning || this.state.isPaused) return;
      remaining = Math.max(0, remaining - 500);
      this.emit((prev) => ({ ...prev, postVerifyRemainingMs: remaining }));

      if (remaining <= 0) {
        if (this.postVerifyTimer !== null) {
          window.clearInterval(this.postVerifyTimer);
          this.postVerifyTimer = null;
        }
        this.completeVerifiedTask();
      }
    }, 500);
  }

  private completeVerifiedTask(): void {
    const earned = this.state.pendingRewardUsd > 0 ? this.state.pendingRewardUsd : 0.0025;
    const nextLoops = this.state.currentCycleLoops + 1;
    const handle = this.state.activeTargetHandle ?? '';

    this.emit((prev) => ({
      ...prev,
      phase: AutomationPhase.CLICKING_NEXT_TASK,
      verifiedCount: prev.verifiedCount + 1,
      currentCycleLoops: nextLoops,
      totalEarnedUsd: prev.totalEarnedUsd + earned,
      pendingRewardUsd: 0,
      hasFollowedCurrentTask: false,
      activeTargetHandle: null,
      postVerifyRemainingMs: 0,
    }));
    this.persist();
    this.log(
      LogLevel.SUCCESS,
      `✓ Tâche ${handle} vérifiée (+$${earned.toFixed(4)}) • Boucle ${nextLoops}/${this.state.maxLoopsPerCycle}`,
    );

    this.taskCursor += 1;
    this.simFollowed = false;
    this.simStage = TaskEventStage.SELECT_TASK;

    if (nextLoops >= this.state.maxLoopsPerCycle) {
      this.beginCooldownCycle();
    } else {
      this.scheduleNextTick();
    }
  }

  private beginCooldownCycle(): void {
    this.emit((prev) => ({
      ...prev,
      totalCyclesCompleted: prev.totalCyclesCompleted + 1,
      phase: AutomationPhase.COOLDOWN_PAUSE,
      cooldownRemainingMs: AutomationConfig.COOLDOWN_DURATION_MS,
    }));
    this.persist();
    this.log(
      LogLevel.INFO,
      `Cycle de ${this.state.maxLoopsPerCycle} tâches vérifiées terminé — Pause de 35 minutes.`,
    );
    this.runCooldownTimer();
  }

  private runCooldownTimer(): void {
    if (this.cooldownTimer !== null) {
      window.clearInterval(this.cooldownTimer);
    }
    this.cooldownTimer = window.setInterval(() => {
      if (!this.state.isRunning || this.state.isPaused) return;
      const nextRemaining = Math.max(0, this.state.cooldownRemainingMs - 1000);
      this.emit((prev) => ({ ...prev, cooldownRemainingMs: nextRemaining }));
      if (nextRemaining <= 0) {
        if (this.cooldownTimer !== null) {
          window.clearInterval(this.cooldownTimer);
          this.cooldownTimer = null;
        }
        this.emit((prev) => ({
          ...prev,
          currentCycleLoops: 0,
          cooldownRemainingMs: 0,
          hasFollowedCurrentTask: false,
          pendingRewardUsd: 0,
          activeTargetHandle: null,
          phase: AutomationPhase.OPENING_CHROME,
        }));
        this.persist();
        this.log(LogLevel.SUCCESS, 'Pause de 35 min terminée — Nouveau cycle lancé.');
        this.simStage = TaskEventStage.SELECT_TASK;
        this.scheduleNextTick(500);
      }
    }, 1000);
  }
}

export const AutomationCoordinator = new AutomationCoordinatorImpl();
