import React from 'react';
import { 
  Play, Pause, Square, Sliders, RotateCcw, CheckCircle2, AlertTriangle, 
  Smartphone, ShieldCheck, Layers, BatteryCharging, Plus, Minus, ExternalLink, Terminal, Sparkles
} from 'lucide-react';
import { AutomationState, AutomationPhase, NavigationReturnMode, LogLevel } from '../types/automation';
import { PowerPerformanceCard } from './PowerPerformanceCard';

interface ControlPanelTabProps {
  state: AutomationState;
  onStart: () => void;
  onTogglePause: () => void;
  onStop: () => void;
  onOpenBrowserPreview: () => void;
  onSelectBrowser: (pkg: string) => void;
  onSelectNavigationMode: (mode: NavigationReturnMode) => void;
  onToggleInstagramLite: (enabled: boolean) => void;
  onToggleOverlay: (enabled: boolean) => void;
  onToggleOcr: (enabled: boolean) => void;
  onToggleHumanMode: (enabled: boolean) => void;
  onAdjustLoops: (delta: number) => void;
  onResetStats: () => void;
  onOpenAccessibilitySettings: () => void;
  onOpenOverlaySettings: () => void;
  onOpenBatteryOptimizationSettings: () => void;
  onOpenSimulator: () => void;
  onPowerLevelChange: (val: number) => void;
}

export const ControlPanelTab: React.FC<ControlPanelTabProps> = ({
  state,
  onStart,
  onTogglePause,
  onStop,
  onOpenBrowserPreview,
  onSelectBrowser,
  onSelectNavigationMode,
  onToggleInstagramLite,
  onToggleOverlay,
  onToggleOcr,
  onToggleHumanMode,
  onAdjustLoops,
  onResetStats,
  onOpenAccessibilitySettings,
  onOpenOverlaySettings,
  onOpenBatteryOptimizationSettings,
  onOpenSimulator,
  onPowerLevelChange,
}) => {
  return (
    <div className="max-w-[680px] w-full mx-auto p-4 space-y-4">
      
      {/* 1. Device Compatibility Banner Card */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-5 shadow-xl flex items-center justify-between">
        <div className="flex items-center space-x-3.5">
          <div className="w-10 h-10 rounded-2xl bg-cyan-500/15 flex items-center justify-center text-cyan-400">
            <Smartphone className="w-5 h-5" />
          </div>
          <div>
            <div className="text-xs font-semibold text-slate-400">Environnement & Appareil</div>
            <div className="text-sm font-bold text-white">
              {state.isOcrSupportedOnDevice ? `Android ${state.androidRelease} • Mode Complet (OCR + Arbre)` : `Android ${state.androidRelease} • Mode Compatibilité 7.1–10`}
            </div>
          </div>
        </div>
        <button
          onClick={onOpenSimulator}
          className="px-3 py-1.5 bg-cyan-500/15 hover:bg-cyan-500/25 border border-cyan-500/30 text-cyan-300 rounded-xl text-xs font-semibold transition-colors flex items-center space-x-1"
        >
          <ExternalLink className="w-3.5 h-3.5" />
          <span>Simulateur</span>
        </button>
      </div>

      {/* 2. Accessibility Permission Banner Card */}
      <div className={`border rounded-3xl p-4 flex items-center justify-between shadow-xl ${
        state.isAccessibilityEnabled ? 'bg-emerald-500/10 border-emerald-500/30' : 'bg-amber-500/10 border-amber-500/30'
      }`}>
        <div className="flex items-center space-x-3">
          <div className={`w-9 h-9 rounded-2xl flex items-center justify-center ${
            state.isAccessibilityEnabled ? 'bg-emerald-500/20 text-emerald-400' : 'bg-amber-500/20 text-amber-400'
          }`}>
            {state.isAccessibilityEnabled ? <CheckCircle2 className="w-5 h-5" /> : <AlertTriangle className="w-5 h-5" />}
          </div>
          <div>
            <div className="text-xs font-semibold text-slate-300">Service d'Accessibilité</div>
            <div className={`text-sm font-bold ${state.isAccessibilityEnabled ? 'text-emerald-400' : 'text-amber-400'}`}>
              {state.isAccessibilityEnabled ? "Activé et opérationnel ✓" : "Désactivé — requis pour automatiser les clics"}
            </div>
          </div>
        </div>
        {!state.isAccessibilityEnabled && (
          <button
            onClick={onOpenAccessibilitySettings}
            className="px-3 py-1.5 bg-amber-500 hover:bg-amber-600 text-slate-950 rounded-xl text-xs font-bold transition-colors"
          >
            Activer
          </button>
        )}
      </div>

      {/* 3. Hero Telemetry Card */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 shadow-xl relative overflow-hidden space-y-4">
        <div className="absolute top-0 right-0 w-48 h-48 bg-orange-500/5 rounded-full blur-3xl pointer-events-none" />
        
        <div className="flex items-center justify-between">
          <div className="space-y-1">
            <span className="text-xs font-bold uppercase tracking-wider text-orange-400">Statut d'Automatisation</span>
            <div className="text-xl font-extrabold text-white flex items-center space-x-2.5">
              <span className={`w-3 h-3 rounded-full ${
                state.isRunning && !state.isPaused ? 'bg-emerald-400 animate-ping' : state.isPaused ? 'bg-amber-400' : 'bg-slate-500'
              }`} />
              <span>{state.phase}</span>
            </div>
          </div>
          <div className="text-right">
            <div className="text-xs text-slate-400">Progression Cycle</div>
            <div className="text-lg font-mono font-bold text-orange-400">
              {state.currentCycleLoops} / {state.maxLoopsPerCycle}
            </div>
          </div>
        </div>

        <div className="bg-[#1A2234] border border-slate-800 rounded-2xl p-3.5 text-xs text-slate-300 font-mono flex items-center justify-between">
          <span>{state.hudTelemetry}</span>
          {state.activeTargetHandle && (
            <span className="text-pink-400 font-semibold">{state.activeTargetHandle}</span>
          )}
        </div>
      </div>

      {/* 4. Control Action Bar */}
      <div className="flex items-center gap-3">
        {!state.isRunning ? (
          <button
            onClick={onStart}
            disabled={!state.isAccessibilityEnabled}
            className={`flex-1 flex items-center justify-center space-x-2 py-3.5 px-6 rounded-2xl text-sm font-bold text-white transition-all shadow-lg ${
              state.isAccessibilityEnabled
                ? 'bg-orange-500 hover:bg-orange-600 shadow-orange-500/20'
                : 'bg-slate-800 text-slate-500 cursor-not-allowed border border-slate-700'
            }`}
          >
            <Play className="w-5 h-5 fill-white" />
            <span>Démarrer l'automatisation</span>
          </button>
        ) : (
          <>
            <button
              onClick={onTogglePause}
              className={`flex-1 flex items-center justify-center space-x-2 py-3.5 px-6 rounded-2xl text-sm font-bold transition-all shadow-lg ${
                state.isPaused
                  ? 'bg-emerald-500 hover:bg-emerald-600 text-slate-950 shadow-emerald-500/20'
                  : 'bg-amber-500 hover:bg-amber-600 text-slate-950 shadow-amber-500/20'
              }`}
            >
              {state.isPaused ? <Play className="w-5 h-5 fill-current" /> : <Pause className="w-5 h-5 fill-current" />}
              <span>{state.isPaused ? "Reprendre" : "Pause"}</span>
            </button>
            <button
              onClick={onStop}
              className="flex items-center justify-center py-3.5 px-6 bg-red-500/20 hover:bg-red-500/30 border border-red-500/40 text-red-400 rounded-2xl text-sm font-bold transition-colors"
            >
              <Square className="w-5 h-5 fill-current" />
              <span>Arrêter</span>
            </button>
          </>
        )}
      </div>

      {/* 5. Metrics Strip */}
      <div className="grid grid-cols-4 gap-2 text-center">
        <div className="bg-[#121824] border border-slate-800 rounded-2xl p-3 space-y-1">
          <div className="text-[10px] text-slate-400 uppercase tracking-wider">Vérifiées</div>
          <div className="text-base font-bold text-emerald-400 font-mono">{state.verifiedCount}</div>
        </div>
        <div className="bg-[#121824] border border-slate-800 rounded-2xl p-3 space-y-1">
          <div className="text-[10px] text-slate-400 uppercase tracking-wider">Sautées Plein</div>
          <div className="text-base font-bold text-amber-400 font-mono">{state.skippedFullCount}</div>
        </div>
        <div className="bg-[#121824] border border-slate-800 rounded-2xl p-3 space-y-1">
          <div className="text-[10px] text-slate-400 uppercase tracking-wider">Cycles</div>
          <div className="text-base font-bold text-cyan-400 font-mono">{state.totalCyclesCompleted}</div>
        </div>
        <div className="bg-[#121824] border border-slate-800 rounded-2xl p-3 space-y-1">
          <div className="text-[10px] text-slate-400 uppercase tracking-wider">Gains USD</div>
          <div className="text-base font-bold text-orange-400 font-mono">{state.formattedEarningsUsd}</div>
        </div>
      </div>

      {/* 6. Calibrated Pipeline Card */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-3 shadow-xl">
        <div className="flex items-center space-x-2.5">
          <Sliders className="w-5 h-5 text-orange-400" />
          <h3 className="text-base font-bold text-white">Séquence calibrée (1 tâche vérifiée = 1 boucle)</h3>
        </div>
        
        <div className="space-y-2 pt-1">
          {[
            { num: 1, title: "Ouvrir navigateur → pr.social/tasks", detail: "Lance Brave ou Chrome", active: state.phase === AutomationPhase.OPENING_CHROME },
            { num: 2, title: "Cliquer « Abonnement sur Instagram »", detail: "Sélectionne la tâche en haut de liste", active: state.phase === AutomationPhase.SELECTING_TASK },
            { num: 3, title: "Cliquer sur « Commencer »", detail: "Bouton orange principal", active: state.phase === AutomationPhase.STARTING_TASK },
            { num: 4, title: "Ouvrir le lien profil donné", detail: "Ciblage gauche (évite l'icône copier)", active: state.phase === AutomationPhase.OPENING_PROFILE_LINK },
            { num: 5, title: "Cliquer « Suivre » (haut du profil)", detail: "Filtré au-dessus de « Suggestions »", active: state.phase === AutomationPhase.FOLLOWING_PROFILE },
            { num: 6, title: "Vérifier « Suivi(e) » → Retour 3 boutons", detail: "Passe par Récents (▢) vers le navigateur", active: state.phase === AutomationPhase.VERIFYING_FOLLOWED || state.phase === AutomationPhase.RETURNING_TO_CHROME },
            { num: 7, title: "Cliquer « Vérifier mon abonnement »", detail: "Uniquement après passage réel", active: state.phase === AutomationPhase.VERIFYING_SUBSCRIPTION },
            { num: 8, title: "Attendre 5 s → « Tâche suivante »", detail: "Les places prises sont sautées", active: state.phase === AutomationPhase.WAITING_POST_VERIFY || state.phase === AutomationPhase.CLICKING_NEXT_TASK || state.phase === AutomationPhase.SKIPPING_FULL_TASK },
          ].map((step) => (
            <div
              key={step.num}
              style={{
                backgroundColor: step.active ? '#1A2234' : '#121824',
                borderColor: step.active ? '#F97316' : '#1E293B',
              }}
              className="p-3 rounded-2xl border transition-colors flex items-start space-x-3"
            >
              <div className={`w-6 h-6 rounded-full flex items-center justify-center text-xs font-bold font-mono ${
                step.active ? 'bg-orange-500 text-white' : 'bg-slate-800 text-slate-400'
              }`}>
                {step.num}
              </div>
              <div className="flex-1">
                <div className={`text-xs font-bold ${step.active ? 'text-orange-400' : 'text-white'}`}>
                  {step.title}
                </div>
                <div className="text-[11px] text-slate-400">{step.detail}</div>
              </div>
            </div>
          ))}
        </div>
      </div>

      {/* 7. Power Performance Card */}
      <PowerPerformanceCard state={state} onPowerLevelChange={onPowerLevelChange} />

      {/* 8. Calibration & Settings Card */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-4 shadow-xl">
        <h3 className="text-base font-bold text-white">Calibration & Cycle</h3>

        {/* Browser selection */}
        <div className="space-y-2">
          <div className="text-xs font-semibold text-slate-300">Navigateur cible</div>
          <div className="flex gap-2">
            {[
              { pkg: "com.android.chrome", label: "Chrome" },
              { pkg: "com.brave.browser", label: "Brave" },
            ].map((b) => (
              <button
                key={b.pkg}
                onClick={() => onSelectBrowser(b.pkg)}
                style={{
                  backgroundColor: state.preferredBrowserPackage === b.pkg ? '#F9731625' : '#1A2234',
                  borderColor: state.preferredBrowserPackage === b.pkg ? '#F97316' : '#2A344A',
                  color: state.preferredBrowserPackage === b.pkg ? '#F97316' : '#94A3B8',
                }}
                className="px-4 py-2 rounded-xl border text-xs font-semibold transition-colors"
              >
                {b.label}
              </button>
            ))}
          </div>
        </div>

        <div className="border-t border-slate-800 pt-3 space-y-2">
          <div className="text-xs font-semibold text-slate-300">Mode de retour (Navigation 3 boutons)</div>
          <div className="flex gap-2">
            {[
              { mode: NavigationReturnMode.THREE_BUTTON_RECENTS, label: "Récents (▢)" },
              { mode: NavigationReturnMode.THREE_BUTTON_BACK, label: "Retour (◁)" },
            ].map((nav) => (
              <button
                key={nav.mode}
                onClick={() => onSelectNavigationMode(nav.mode)}
                style={{
                  backgroundColor: state.navigationReturnMode === nav.mode ? '#F9731625' : '#1A2234',
                  borderColor: state.navigationReturnMode === nav.mode ? '#F97316' : '#2A344A',
                  color: state.navigationReturnMode === nav.mode ? '#F97316' : '#94A3B8',
                }}
                className="px-4 py-2 rounded-xl border text-xs font-semibold transition-colors"
              >
                {nav.label}
              </button>
            ))}
          </div>
        </div>

        {/* Switches */}
        <div className="border-t border-slate-800 pt-3 space-y-3">
          <div className="flex items-center justify-between">
            <div>
              <div className="text-sm font-semibold text-white">Privilégier Instagram Lite</div>
              <div className="text-[11px] text-slate-400">Ouvre IG Lite si disponible puis revient par Récents</div>
            </div>
            <input
              type="checkbox"
              checked={state.useInstagramLiteIfAvailable}
              onChange={(e) => onToggleInstagramLite(e.target.checked)}
              className="w-5 h-5 accent-orange-500 rounded cursor-pointer"
            />
          </div>

          <div className="flex items-center justify-between">
            <div>
              <div className="text-sm font-semibold text-white">Reconnaissance OCR + Couleur</div>
              <div className="text-[11px] text-slate-400">Lit le texte à l'écran et repère les boutons orange/bleu</div>
            </div>
            <input
              type="checkbox"
              checked={state.effectiveOcrEnabled}
              disabled={!state.isOcrSupportedOnDevice}
              onChange={(e) => onToggleOcr(e.target.checked)}
              className="w-5 h-5 accent-orange-500 rounded cursor-pointer disabled:opacity-50"
            />
          </div>

          <div className="flex items-center justify-between">
            <div>
              <div className="text-sm font-semibold text-white">Mode anti-détection humain</div>
              <div className="text-[11px] text-slate-400">Micro-variations aléatoires de délais et de clics</div>
            </div>
            <input
              type="checkbox"
              checked={state.humanModeEnabled}
              onChange={(e) => onToggleHumanMode(e.target.checked)}
              className="w-5 h-5 accent-orange-500 rounded cursor-pointer"
            />
          </div>

          <div className="flex items-center justify-between">
            <div>
              <div className="text-sm font-semibold text-white">Menu flottant OSD permanent</div>
              <div className="text-[11px] text-slate-400">Affiche le panneau temps réel même à l'arrêt</div>
            </div>
            <input
              type="checkbox"
              checked={state.showOverlayWhenIdle}
              onChange={(e) => onToggleOverlay(e.target.checked)}
              className="w-5 h-5 accent-orange-500 rounded cursor-pointer"
            />
          </div>
        </div>

        {/* Max loops adjuster */}
        <div className="border-t border-slate-800 pt-3 flex items-center justify-between">
          <div>
            <div className="text-sm font-semibold text-white">Boucles par cycle (tâches vérifiées)</div>
            <div className="text-[11px] text-slate-400">Pause auto de 35 min après {state.maxLoopsPerCycle} tâches</div>
          </div>
          <div className="flex items-center space-x-2">
            <button
              onClick={() => onAdjustLoops(-5)}
              className="p-1.5 bg-[#1A2234] hover:bg-slate-800 border border-slate-700 rounded-xl text-white"
            >
              <Minus className="w-4 h-4" />
            </button>
            <span className="text-base font-bold font-mono text-white w-8 text-center">{state.maxLoopsPerCycle}</span>
            <button
              onClick={() => onAdjustLoops(5)}
              className="p-1.5 bg-[#1A2234] hover:bg-slate-800 border border-slate-700 rounded-xl text-white"
            >
              <Plus className="w-4 h-4" />
            </button>
          </div>
        </div>

        <button
          onClick={onResetStats}
          className="w-full flex items-center justify-center space-x-2 py-2.5 px-4 bg-[#1A2234] hover:bg-slate-800 border border-slate-700 rounded-2xl text-xs font-semibold text-slate-300 hover:text-white transition-colors"
        >
          <RotateCcw className="w-4 h-4" />
          <span>Réinitialiser les compteurs</span>
        </button>
      </div>

      {/* 9. Live Execution Logs Card */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-3 shadow-xl">
        <div className="flex items-center justify-between">
          <div className="flex items-center space-x-2">
            <Terminal className="w-5 h-5 text-orange-400" />
            <h3 className="text-base font-bold text-white">Journal d'exécution</h3>
          </div>
          <span className="text-xs text-slate-400 font-mono">{state.logs.length} entrées</span>
        </div>

        <div className="bg-[#0A0E17] border border-slate-800/80 rounded-2xl p-3 space-y-2 max-h-60 overflow-y-auto font-mono text-xs">
          {state.logs.length === 0 ? (
            <div className="text-slate-500 text-center py-4">Aucun événement enregistré. Appuyez sur Démarrer.</div>
          ) : (
            state.logs.map((log) => {
              let color = "text-slate-300";
              if (log.level === LogLevel.SUCCESS) color = "text-emerald-400";
              else if (log.level === LogLevel.WARNING) color = "text-amber-400";
              else if (log.level === LogLevel.ERROR) color = "text-red-400";

              const timeStr = new Date(log.timestampMs).toLocaleTimeString();
              return (
                <div key={log.id} className="flex space-x-2 border-b border-slate-900 pb-1.5 last:border-0">
                  <span className="text-slate-500">[{timeStr}]</span>
                  <span className={`flex-1 ${color}`}>{log.message}</span>
                </div>
              );
            })
          )}
        </div>
      </div>

      {/* Footer credit */}
      <div className="text-center py-4 text-xs text-slate-500 font-medium">
        Développé par Joh Nah • PR BOT v0.1.4-pre1
      </div>

    </div>
  );
};
