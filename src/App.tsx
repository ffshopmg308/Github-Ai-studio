import React, { useState, useEffect, useCallback } from 'react';
import { Sliders, BookOpen, ExternalLink, ShieldCheck } from 'lucide-react';
import { AutomationState, AutomationPhase, NavigationReturnMode, LogLevel, AutomationLogEntry } from './types/automation';
import { computeProfile } from './utils/performance';
import { ControlPanelTab } from './components/ControlPanelTab';
import { TutorialsTab } from './components/TutorialsTab';
import { FloatingCounterOverlay } from './components/FloatingCounterOverlay';
import { TaskSimulatorModal } from './components/TaskSimulatorModal';

function makeState(partial: Partial<AutomationState>, prev?: AutomationState): AutomationState {
  const base = prev ?? {
    isRunning: false,
    isPaused: false,
    isAccessibilityEnabled: true,
    isOverlayPermissionGranted: true,
    isBatteryOptimizationIgnored: true,
    androidSdkInt: 34,
    androidRelease: "14",
    isOcrSupportedOnDevice: true,
    isInstagramLiteInstalled: true,
    useInstagramLiteIfAvailable: true,
    navigationReturnMode: NavigationReturnMode.THREE_BUTTON_RECENTS,
    phase: AutomationPhase.IDLE,
    verifiedCount: 0,
    currentCycleLoops: 0,
    maxLoopsPerCycle: 10,
    skippedFullCount: 0,
    totalCyclesCompleted: 0,
    totalEarnedUsd: 0.0,
    pendingRewardUsd: 0.0,
    cooldownRemainingMs: 0,
    postVerifyRemainingMs: 0,
    hasFollowedCurrentTask: false,
    activeTargetHandle: "@creator_lifestyle",
    preferredBrowserPackage: "com.android.chrome",
    showOverlayWhenIdle: true,
    ocrEnabled: true,
    humanModeEnabled: true,
    powerLevelPercent: 75,
    cpuCores: 8,
    totalRamGb: 8.0,
    isLowRamDevice: false,
    lastReactionLatencyMs: 14,
    isHudClosedByUser: false,
    hudTelemetry: "Prêt — en attente de démarrage",
    logs: [],
  };

  const merged = { ...base, ...partial };
  const totalEarnedUsd = merged.totalEarnedUsd;
  const formattedEarningsUsd = `$${totalEarnedUsd.toFixed(4)}`;
  const effectiveOcrEnabled = merged.isOcrSupportedOnDevice && merged.ocrEnabled;
  const performanceProfile = computeProfile(merged.powerLevelPercent, merged.cpuCores);
  const formattedHardwareSummary = merged.totalRamGb > 0
    ? `${merged.cpuCores} cœurs CPU • ${merged.totalRamGb.toFixed(1)} Go RAM`
    : `${merged.cpuCores} cœurs CPU`;

  return {
    ...merged,
    formattedEarningsUsd,
    effectiveOcrEnabled,
    performanceProfile,
    formattedHardwareSummary,
  };
}

export function App() {
  const [selectedTab, setSelectedTab] = useState<'control' | 'tutorials'>('control');
  const [showSimulator, setShowSimulator] = useState(false);

  const [state, setState] = useState<AutomationState>(() => makeState({
    logs: [
      { id: 1, timestampMs: Date.now() - 5000, level: LogLevel.INFO, message: "PR BOT initialisé avec succès." },
      { id: 2, timestampMs: Date.now() - 2000, level: LogLevel.SUCCESS, message: "Services d'accessibilité et OCR prêts." },
    ],
  }));

  const addLog = useCallback((message: string, level: LogLevel = LogLevel.INFO) => {
    setState((prev) => makeState({
      logs: [
        { id: Date.now() + Math.random(), timestampMs: Date.now(), level, message },
        ...prev.logs.slice(0, 99),
      ],
    }, prev));
  }, []);

  const startAutomation = () => {
    setState((prev) => makeState({
      isRunning: true,
      isPaused: false,
      phase: AutomationPhase.OPENING_CHROME,
      hudTelemetry: "Ouverture du navigateur sur pr.social/tasks",
    }, prev));
    addLog("Démarrage de l'automatisation PR BOT.", LogLevel.SUCCESS);
  };

  const stopAutomation = () => {
    setState((prev) => makeState({
      isRunning: false,
      isPaused: false,
      phase: AutomationPhase.IDLE,
      hudTelemetry: "Arrêté par l'utilisateur",
    }, prev));
    addLog("Automatisation arrêtée.", LogLevel.WARNING);
  };

  const togglePause = () => {
    setState((prev) => {
      const nextPaused = !prev.isPaused;
      return makeState({
        isPaused: nextPaused,
        phase: nextPaused ? AutomationPhase.PAUSED : AutomationPhase.SELECTING_TASK,
        hudTelemetry: nextPaused ? "En pause" : "Reprise de l'automatisation",
      }, prev);
    });
    addLog(state.isPaused ? "Automatisation reprise." : "Automatisation mise en pause.", LogLevel.INFO);
  };

  const triggerManualTask = () => {
    setState((prev) => {
      const nextVerified = prev.verifiedCount + 1;
      const nextLoops = prev.currentCycleLoops + 1;
      const nextEarnings = prev.totalEarnedUsd + 0.0050;
      addLog(`Tâche vérifiée #${nextVerified} validée (+0.0050 $).`, LogLevel.SUCCESS);

      if (nextLoops >= prev.maxLoopsPerCycle) {
        addLog(`Cycle de ${prev.maxLoopsPerCycle} boucles atteint. Pause de 35 min en cours.`, LogLevel.WARNING);
        return makeState({
          verifiedCount: nextVerified,
          currentCycleLoops: 0,
          totalCyclesCompleted: prev.totalCyclesCompleted + 1,
          totalEarnedUsd: nextEarnings,
          phase: AutomationPhase.COOLDOWN_PAUSE,
          hudTelemetry: "Pause 35 min (cycle atteint)",
        }, prev);
      }

      return makeState({
        verifiedCount: nextVerified,
        currentCycleLoops: nextLoops,
        totalEarnedUsd: nextEarnings,
        phase: AutomationPhase.SELECTING_TASK,
        hudTelemetry: `Tâche validée (${nextLoops}/${prev.maxLoopsPerCycle})`,
      }, prev);
    });
  };

  // Automation ticker loop when running
  useEffect(() => {
    if (!state.isRunning || state.isPaused) return;

    const timer = setInterval(() => {
      setState((prev) => {
        let nextPhase = prev.phase;
        let telemetry = prev.hudTelemetry;
        let verified = prev.verifiedCount;
        let loops = prev.currentCycleLoops;
        let cycles = prev.totalCyclesCompleted;
        let earnings = prev.totalEarnedUsd;

        switch (prev.phase) {
          case AutomationPhase.OPENING_CHROME:
            nextPhase = AutomationPhase.SELECTING_TASK;
            telemetry = "Navigateur ouvert • recherche de tâche";
            break;
          case AutomationPhase.SELECTING_TASK:
            nextPhase = AutomationPhase.STARTING_TASK;
            telemetry = "Tâche d'abonnement sélectionnée";
            break;
          case AutomationPhase.STARTING_TASK:
            nextPhase = AutomationPhase.OPENING_PROFILE_LINK;
            telemetry = "Clic sur « Commencer »";
            break;
          case AutomationPhase.OPENING_PROFILE_LINK:
            nextPhase = AutomationPhase.FOLLOWING_PROFILE;
            telemetry = "Ouverture du profil Instagram";
            break;
          case AutomationPhase.FOLLOWING_PROFILE:
            nextPhase = AutomationPhase.VERIFYING_FOLLOWED;
            telemetry = "Clic sur « Suivre »";
            break;
          case AutomationPhase.VERIFYING_FOLLOWED:
            nextPhase = AutomationPhase.RETURNING_TO_CHROME;
            telemetry = "Vérification « Suivi(e) »";
            break;
          case AutomationPhase.RETURNING_TO_CHROME:
            nextPhase = AutomationPhase.VERIFYING_SUBSCRIPTION;
            telemetry = "Retour via Récents (▢)";
            break;
          case AutomationPhase.VERIFYING_SUBSCRIPTION:
            nextPhase = AutomationPhase.WAITING_POST_VERIFY;
            telemetry = "Clic sur « Vérifier mon abonnement »";
            break;
          case AutomationPhase.WAITING_POST_VERIFY:
          case AutomationPhase.CLICKING_NEXT_TASK:
            verified += 1;
            loops += 1;
            earnings += 0.0050;
            addLog(`Tâche vérifiée #${verified} validée automatiquement.`, LogLevel.SUCCESS);

            if (loops >= prev.maxLoopsPerCycle) {
              addLog(`Cycle de ${prev.maxLoopsPerCycle} boucles atteint. Pause de sécurité.`, LogLevel.WARNING);
              return makeState({
                verifiedCount: verified,
                currentCycleLoops: 0,
                totalCyclesCompleted: cycles + 1,
                totalEarnedUsd: earnings,
                phase: AutomationPhase.COOLDOWN_PAUSE,
                hudTelemetry: "Pause 35 min (cycle atteint)",
              }, prev);
            }

            nextPhase = AutomationPhase.SELECTING_TASK;
            telemetry = `Boucle ${loops}/${prev.maxLoopsPerCycle} en cours`;
            break;
          case AutomationPhase.COOLDOWN_PAUSE:
            nextPhase = AutomationPhase.SELECTING_TASK;
            telemetry = "Fin de pause • reprise du cycle";
            break;
          default:
            nextPhase = AutomationPhase.SELECTING_TASK;
            break;
        }

        return makeState({
          phase: nextPhase,
          hudTelemetry: telemetry,
          verifiedCount: verified,
          currentCycleLoops: loops,
          totalEarnedUsd: earnings,
        }, prev);
      });
    }, 2500);

    return () => clearInterval(timer);
  }, [state.isRunning, state.isPaused, addLog]);

  return (
    <div className="min-h-screen bg-[#0A0E17] text-slate-100 flex flex-col font-['Plus_Jakarta_Sans',sans-serif]">
      
      {/* Top Navbar */}
      <header className="sticky top-0 z-40 bg-[#0A0E17]/90 backdrop-blur-md border-b border-slate-800">
        <div className="max-w-[1200px] mx-auto px-4 h-16 flex items-center justify-between">
          <div className="flex items-center space-x-3">
            <div className="w-10 h-10 rounded-2xl bg-gradient-to-br from-orange-500 to-amber-500 flex items-center justify-center text-slate-950 font-extrabold shadow-lg shadow-orange-500/20">
              PR
            </div>
            <div>
              <div className="flex items-center space-x-2">
                <span className="text-lg font-extrabold tracking-tight text-white">PR BOT</span>
                <span className="px-2 py-0.5 bg-amber-500/20 border border-amber-500/40 text-amber-400 rounded-full text-[10px] font-bold">
                  BÊTA
                </span>
              </div>
              <div className="text-[11px] text-slate-400">
                Pilote {state.preferredBrowserPackage.includes('brave') ? 'Brave' : 'Chrome'} • pr.social/tasks
              </div>
            </div>
          </div>

          <div className="flex items-center space-x-3">
            <button
              onClick={() => setShowSimulator(true)}
              className="px-3.5 py-2 bg-orange-500/15 hover:bg-orange-500/25 border border-orange-500/30 text-orange-300 rounded-xl text-xs font-bold transition-colors flex items-center space-x-1.5"
            >
              <ExternalLink className="w-4 h-4" />
              <span>Simulateur Live</span>
            </button>
            <div className="hidden sm:flex items-center space-x-2 px-3 py-1.5 bg-[#121824] border border-slate-800 rounded-xl text-xs font-mono">
              <ShieldCheck className="w-4 h-4 text-emerald-400" />
              <span className="text-emerald-400 font-bold">{state.formattedEarningsUsd}</span>
            </div>
          </div>
        </div>
      </header>

      {/* Main Content Body */}
      <main className="flex-1 pb-24">
        {selectedTab === 'tutorials' ? (
          <TutorialsTab
            state={state}
            onOpenAccessibilitySettings={() => addLog("Ouverture des paramètres d'accessibilité.", LogLevel.INFO)}
            onOpenOverlaySettings={() => addLog("Ouverture des paramètres de superposition.", LogLevel.INFO)}
            onOpenSystemSettings={() => addLog("Ouverture des paramètres système Android.", LogLevel.INFO)}
          />
        ) : (
          <ControlPanelTab
            state={state}
            onStart={startAutomation}
            onTogglePause={togglePause}
            onStop={stopAutomation}
            onOpenBrowserPreview={() => setShowSimulator(true)}
            onSelectBrowser={(pkg) => {
              setState((prev) => makeState({ preferredBrowserPackage: pkg }, prev));
              addLog(`Navigateur défini sur : ${pkg.includes('brave') ? 'Brave' : 'Chrome'}`, LogLevel.INFO);
            }}
            onSelectNavigationMode={(mode) => {
              setState((prev) => makeState({ navigationReturnMode: mode }, prev));
              addLog(`Mode de retour défini : ${mode}`, LogLevel.INFO);
            }}
            onToggleInstagramLite={(enabled) => {
              setState((prev) => makeState({ useInstagramLiteIfAvailable: enabled }, prev));
              addLog(`Instagram Lite : ${enabled ? 'Activé' : 'Désactivé'}`, LogLevel.INFO);
            }}
            onToggleOverlay={(enabled) => {
              setState((prev) => makeState({ showOverlayWhenIdle: enabled }, prev));
            }}
            onToggleOcr={(enabled) => {
              setState((prev) => makeState({ ocrEnabled: enabled }, prev));
              addLog(`Reconnaissance OCR : ${enabled ? 'Activée' : 'Désactivée'}`, LogLevel.INFO);
            }}
            onToggleHumanMode={(enabled) => {
              setState((prev) => makeState({ humanModeEnabled: enabled }, prev));
              addLog(`Mode anti-détection humain : ${enabled ? 'Activé' : 'Désactivé'}`, LogLevel.INFO);
            }}
            onAdjustLoops={(delta) => {
              setState((prev) => makeState({
                maxLoopsPerCycle: Math.max(5, Math.min(200, prev.maxLoopsPerCycle + delta)),
              }, prev));
            }}
            onResetStats={() => {
              setState((prev) => makeState({
                verifiedCount: 0,
                currentCycleLoops: 0,
                skippedFullCount: 0,
                totalCyclesCompleted: 0,
                totalEarnedUsd: 0.0,
              }, prev));
              addLog("Compteurs réinitialisés.", LogLevel.WARNING);
            }}
            onPowerLevelChange={(val) => {
              setState((prev) => makeState({ powerLevelPercent: val }, prev));
            }}
            onOpenAccessibilitySettings={() => addLog("Paramètres d'accessibilité requis.", LogLevel.INFO)}
            onOpenOverlaySettings={() => addLog("Paramètres de superposition requis.", LogLevel.INFO)}
            onOpenBatteryOptimizationSettings={() => addLog("Paramètres de batterie sans restriction requis.", LogLevel.INFO)}
            onOpenSimulator={() => setShowSimulator(true)}
          />
        )}
      </main>

      {/* Floating OSD Overlay HUD */}
      <FloatingCounterOverlay
        state={state}
        onTogglePause={togglePause}
        onStop={stopAutomation}
        onStart={startAutomation}
        onCloseHud={() => setState((prev) => makeState({ showOverlayWhenIdle: false }, prev))}
        onOpenSimulator={() => setShowSimulator(true)}
      />

      {/* Task Simulator Modal */}
      {showSimulator && (
        <TaskSimulatorModal
          state={state}
          onClose={() => setShowSimulator(false)}
          onTriggerManualTask={triggerManualTask}
        />
      )}

      {/* Bottom Navigation Bar */}
      <nav className="fixed bottom-0 left-0 right-0 z-40 bg-[#121824]/95 backdrop-blur-md border-t border-slate-800">
        <div className="max-w-[680px] mx-auto flex items-center justify-around h-16 px-4">
          <button
            onClick={() => setSelectedTab('control')}
            className={`flex flex-col items-center justify-center space-y-1 w-full h-full transition-colors ${
              selectedTab === 'control' ? 'text-orange-500' : 'text-slate-400 hover:text-white'
            }`}
          >
            <Sliders className="w-5 h-5" />
            <span className="text-xs font-semibold">Contrôle</span>
          </button>
          <button
            onClick={() => setSelectedTab('tutorials')}
            className={`flex flex-col items-center justify-center space-y-1 w-full h-full transition-colors ${
              selectedTab === 'tutorials' ? 'text-orange-500' : 'text-slate-400 hover:text-white'
            }`}
          >
            <BookOpen className="w-5 h-5" />
            <span className="text-xs font-semibold">Tutoriels</span>
          </button>
        </div>
      </nav>

    </div>
  );
}
export default App;
