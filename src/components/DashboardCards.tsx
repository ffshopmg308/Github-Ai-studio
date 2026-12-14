import {
  Accessibility,
  AlertTriangle,
  BatteryCharging,
  CheckCircle2,
  Clock,
  DollarSign,
  Info,
  Layers,
  Minus,
  Pause,
  Play,
  Plus,
  Repeat,
  RotateCcw,
  ShieldCheck,
  SkipForward,
  Sliders,
  Square,
  Zap,
} from 'lucide-react';
import { AutomationConfig } from '../automation/config';
import {
  AutomationPhase,
  AutomationState,
  formatEarningsUsd,
  getEffectiveOcrEnabled,
  getSuccessRatePercent,
  LogLevel,
  NavigationReturnMode,
  PHASE_LABELS,
} from '../automation/models';

function formatDurationMs(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const min = Math.floor(totalSec / 60);
  const sec = totalSec % 60;
  return `${String(min).padStart(2, '0')}:${String(sec).padStart(2, '0')}`;
}

function formatTimestamp(ms: number): string {
  const d = new Date(ms);
  return d.toLocaleTimeString('fr-FR', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

export function DeviceCompatibilityBannerCard({ state }: { state: AutomationState }) {
  const isFullMode = state.isOcrSupportedOnDevice;
  const accentColor = isFullMode ? '#38BDF8' : '#F59E0B';

  return (
    <section
      className="rounded-[18px] bg-[#121826] p-3.5"
      style={{ border: `1px solid ${accentColor}59` }}
    >
      <div className="flex flex-col gap-1.5">
        <div className="flex items-center justify-between gap-2">
          <span className="text-sm font-bold text-[#F8FAFC]">
            Android {state.androidRelease} (API {state.androidSdkInt})
          </span>
          <span
            className="font-mono-tabular rounded-full px-2.5 py-1 text-[11px] font-semibold whitespace-nowrap"
            style={{
              backgroundColor: `${accentColor}24`,
              border: `1px solid ${accentColor}66`,
              color: accentColor,
            }}
          >
            {isFullMode ? 'Mode Complet 11+' : 'Compatibilité 7.1–10'}
          </span>
        </div>
        <p className="font-mono-tabular text-[11px] leading-relaxed text-[#94A3B8]">
          {isFullMode
            ? "Arbre d'accessibilité + OCR ML Kit + détection couleur actifs sur cet appareil."
            : "OCR indisponible avant Android 11 : mode Arbre avancé activé (menu flottant automatique sans permission extra sur Android 7.1). Installez Instagram Lite pour une fiabilité maximale sur Android 7.1–10."}
        </p>
        <p
          className="font-mono-tabular text-[11px]"
          style={{ color: state.isInstagramLiteInstalled ? '#22C55E' : '#94A3B8' }}
        >
          {state.isInstagramLiteInstalled
            ? 'Instagram Lite : détecté ✓ (bascule via Applis récentes 3 boutons)'
            : 'Instagram Lite : non installé (fonctionne directement dans le navigateur)'}
        </p>
      </div>
    </section>
  );
}

export function AccessibilityBannerCard({
  isEnabled,
  onEnableClick,
}: {
  isEnabled: boolean;
  onEnableClick: () => void;
}) {
  const accent = isEnabled ? '#22C55E' : '#F59E0B';

  return (
    <section
      className="rounded-[18px] bg-[#121826] p-4 transition-colors"
      style={{ border: `1px solid ${accent}66` }}
    >
      <div className="flex flex-col gap-3">
        <div className="flex items-center gap-3">
          <div
            className="flex h-[42px] w-[42px] shrink-0 items-center justify-center rounded-xl"
            style={{ backgroundColor: `${accent}24`, color: accent }}
          >
            {isEnabled ? (
              <CheckCircle2 className="h-5 w-5" />
            ) : (
              <Accessibility className="h-5 w-5" />
            )}
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-base font-semibold text-[#F8FAFC]">
              {isEnabled ? 'Accessibilité active' : "Permission d'accessibilité requise"}
            </h3>
            <p className="text-[13.5px] leading-snug text-[#94A3B8]">
              {isEnabled
                ? "PR BOT peut lire l'écran, piloter Chrome/Brave/Instagram et afficher le compteur flottant."
                : 'Paramètres → Accessibilité → PR BOT Automatisation → Activer pour autoriser les clics.'}
            </p>
          </div>
        </div>

        {!isEnabled && (
          <button
            type="button"
            onClick={onEnableClick}
            className="flex h-12 w-full items-center justify-center gap-2 rounded-xl bg-[#F59E0B] px-4 text-sm font-bold text-[#0A0E17] transition hover:bg-[#fbbf24] active:scale-[0.98]"
          >
            <Accessibility className="h-[18px] w-[18px]" />
            <span>Activer l&apos;accessibilité</span>
          </button>
        )}
      </div>
    </section>
  );
}

export function OverlayPermissionBannerCard({
  isGranted,
  onEnableClick,
}: {
  isGranted: boolean;
  onEnableClick: () => void;
}) {
  const accent = isGranted ? '#22C55E' : '#FF6B2C';

  return (
    <section
      className="rounded-[18px] bg-[#121826] p-4 transition-colors"
      style={{ border: `1px solid ${accent}66` }}
    >
      <div className="flex flex-col gap-3">
        <div className="flex items-center gap-3">
          <div
            className="flex h-[42px] w-[42px] shrink-0 items-center justify-center rounded-xl"
            style={{ backgroundColor: `${accent}24`, color: accent }}
          >
            {isGranted ? <CheckCircle2 className="h-5 w-5" /> : <Layers className="h-5 w-5" />}
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-base font-semibold text-[#F8FAFC]">
              {isGranted ? 'Superposition flottante active' : "Superposition sur d'autres applis"}
            </h3>
            <p className="text-[13.5px] leading-snug text-[#94A3B8]">
              {isGranted
                ? "Le menu OSD style MSI Afterburner peut s'afficher au-dessus de Brave, Chrome et Instagram."
                : 'Autorisez « Superposer aux autres applis » pour afficher le menu flottant et ses contrôles partout.'}
            </p>
          </div>
        </div>

        {!isGranted && (
          <button
            type="button"
            onClick={onEnableClick}
            className="flex h-12 w-full items-center justify-center gap-2 rounded-xl bg-[#FF6B2C] px-4 text-sm font-bold text-white transition hover:bg-[#ff7d47] active:scale-[0.98]"
          >
            <Layers className="h-[18px] w-[18px]" />
            <span>Autoriser la superposition</span>
          </button>
        )}
      </div>
    </section>
  );
}

export function BatteryOptimizationBannerCard({
  isIgnored,
  onEnableClick,
}: {
  isIgnored: boolean;
  onEnableClick: () => void;
}) {
  if (isIgnored) return null;

  return (
    <section className="rounded-[18px] border border-[#F59E0B]/45 bg-[#121826] p-4">
      <div className="flex flex-col gap-3">
        <div className="flex items-center gap-3">
          <div className="flex h-[42px] w-[42px] shrink-0 items-center justify-center rounded-xl bg-[#F59E0B]/15 text-[#F59E0B]">
            <BatteryCharging className="h-5 w-5" />
          </div>
          <div className="min-w-0 flex-1">
            <h3 className="text-base font-semibold text-[#F8FAFC]">
              Éviter l&apos;arrêt en arrière-plan
            </h3>
            <p className="text-[13.5px] leading-snug text-[#94A3B8]">
              Réglez la batterie de PR BOT sur « Sans restriction » / « Ne pas optimiser » pour éviter
              la fermeture du bot et du menu flottant par le système.
            </p>
          </div>
        </div>

        <button
          type="button"
          onClick={onEnableClick}
          className="flex h-12 w-full items-center justify-center gap-2 rounded-xl bg-[#F59E0B] px-4 text-sm font-bold text-[#0A0E17] transition hover:bg-[#fbbf24] active:scale-[0.98]"
        >
          <BatteryCharging className="h-[18px] w-[18px]" />
          <span>Désactiver la restriction batterie</span>
        </button>
      </div>
    </section>
  );
}

export function HeroTelemetryCard({ state }: { state: AutomationState }) {
  const progress = Math.max(
    0,
    Math.min(1, state.currentCycleLoops / Math.max(1, state.maxLoopsPerCycle)),
  );
  const successRate = getSuccessRatePercent(state.verifiedCount, state.skippedFullCount);

  const phaseColor = !state.isRunning
    ? '#94A3B8'
    : state.isPaused || state.phase === AutomationPhase.COOLDOWN_PAUSE
      ? '#F59E0B'
      : state.phase === AutomationPhase.ERROR
        ? '#EF4444'
        : '#22C55E';

  const statusText = !state.isRunning ? 'Prêt' : state.isPaused ? 'Pause' : 'Actif';

  const subDetail =
    state.phase === AutomationPhase.COOLDOWN_PAUSE
      ? `Reprise automatique dans ${formatDurationMs(state.cooldownRemainingMs)}`
      : state.phase === AutomationPhase.WAITING_POST_VERIFY
        ? `Attente calibrée : ${Math.floor(state.postVerifyRemainingMs / 1000) + 1} s`
        : state.activeTargetHandle
          ? `Profil ciblé : ${state.activeTargetHandle}`
          : 'Cible : pr.social/tasks';

  return (
    <section className="relative overflow-hidden rounded-[24px] border border-[#283248] bg-[#121826] p-5">
      <div
        className="pointer-events-none absolute -right-12 -top-12 h-56 w-56 rounded-full"
        style={{
          background:
            'radial-gradient(circle, rgba(255,107,44,0.18) 0%, rgba(255,107,44,0) 70%)',
        }}
        aria-hidden="true"
      />

      <div className="relative flex flex-col gap-4">
        <div className="flex items-start justify-between gap-3">
          <div>
            <p className="font-mono-tabular text-[11px] text-[#94A3B8]">TÂCHES RÉUSSIES &amp; GAINS</p>
            <p className="font-display mt-0.5 text-[32px] font-bold leading-tight tracking-tight text-[#F8FAFC] tabular-nums">
              Vérifiées : {state.verifiedCount}
            </p>
            <p className="font-mono-tabular mt-1 text-xs font-medium text-[#22C55E]">
              Gains estimés : {formatEarningsUsd(state.totalEarnedUsd)} • Réussite : {successRate}%
            </p>
          </div>

          <div
            className="flex shrink-0 items-center gap-1.5 rounded-full px-3 py-1.5"
            style={{
              backgroundColor: `${phaseColor}24`,
              border: `1px solid ${phaseColor}73`,
            }}
          >
            <span
              className="h-2 w-2 rounded-full"
              style={{ backgroundColor: phaseColor }}
            />
            <span className="font-mono-tabular text-xs font-medium" style={{ color: phaseColor }}>
              {statusText}
            </span>
          </div>
        </div>

        {/* Active Phase box */}
        <div className="flex items-center gap-2.5 rounded-[14px] bg-[#1A2234] px-3.5 py-3">
          {state.phase === AutomationPhase.COOLDOWN_PAUSE ||
          state.phase === AutomationPhase.WAITING_POST_VERIFY ? (
            <Clock className="h-5 w-5 shrink-0 text-[#FF6B2C]" />
          ) : (
            <Zap className="h-5 w-5 shrink-0 text-[#FF6B2C]" />
          )}
          <div className="min-w-0 flex-1">
            <p className="text-base font-semibold text-[#F8FAFC] truncate">
              {PHASE_LABELS[state.phase]}
            </p>
            <p className="font-mono-tabular text-xs text-[#94A3B8] truncate">{subDetail}</p>
          </div>
        </div>

        {/* 50-loop cycle progress bar */}
        <div className="flex flex-col gap-1.5">
          <div className="flex items-center justify-between text-[13.5px]">
            <span className="text-[#94A3B8]">Cycle en cours avant pause 35 min</span>
            <span className="font-mono-tabular text-xs font-medium text-[#38BDF8]">
              {state.currentCycleLoops} / {state.maxLoopsPerCycle}
            </span>
          </div>
          <div className="h-2 w-full overflow-hidden rounded-full bg-[#1A2234]">
            <div
              className="h-full rounded-full bg-[#FF6B2C] transition-all duration-300"
              style={{ width: `${progress * 100}%` }}
            />
          </div>
        </div>
      </div>
    </section>
  );
}

export function ControlActionBar({
  state,
  onStart,
  onTogglePause,
  onStop,
}: {
  state: AutomationState;
  onStart: () => void;
  onTogglePause: () => void;
  onStop: () => void;
}) {
  if (!state.isRunning) {
    return (
      <button
        type="button"
        disabled={!state.isAccessibilityEnabled}
        onClick={onStart}
        className="flex h-[52px] w-full items-center justify-center gap-2 rounded-[14px] bg-[#FF6B2C] px-4 text-sm font-bold text-white transition hover:bg-[#ff7d47] active:scale-[0.98] disabled:cursor-not-allowed disabled:bg-[#1A2234] disabled:text-[#94A3B8]"
      >
        <Play className="h-[22px] w-[22px]" />
        <span className="truncate">Démarrer l&apos;automatisation</span>
      </button>
    );
  }

  return (
    <div className="flex items-center gap-2.5">
      <button
        type="button"
        onClick={onTogglePause}
        className="flex h-[52px] flex-1 items-center justify-center gap-2 rounded-[14px] px-4 text-sm font-bold text-[#0A0E17] transition active:scale-[0.98]"
        style={{ backgroundColor: state.isPaused ? '#22C55E' : '#F59E0B' }}
      >
        {state.isPaused ? <Play className="h-5 w-5" /> : <Pause className="h-5 w-5" />}
        <span>{state.isPaused ? 'Reprendre' : 'Pause'}</span>
      </button>

      <button
        type="button"
        onClick={onStop}
        className="flex h-[52px] items-center justify-center gap-1.5 rounded-[14px] border border-[#EF4444]/65 px-4 text-sm font-semibold text-[#EF4444] transition hover:bg-[#EF4444]/10 active:scale-[0.98]"
      >
        <Square className="h-4 w-4 fill-current" />
        <span>Arrêter</span>
      </button>
    </div>
  );
}

export function MetricsStrip({ state }: { state: AutomationState }) {
  const successRate = getSuccessRatePercent(state.verifiedCount, state.skippedFullCount);

  const tiles = [
    {
      title: 'Gains estimés',
      value: formatEarningsUsd(state.totalEarnedUsd),
      accent: '#22C55E',
      icon: DollarSign,
    },
    {
      title: 'Taux de réussite',
      value: `${successRate}%`,
      accent: '#22C55E',
      icon: ShieldCheck,
    },
    {
      title: 'Boucles cycle',
      value: `${state.currentCycleLoops}/${state.maxLoopsPerCycle}`,
      accent: '#38BDF8',
      icon: Repeat,
    },
    {
      title: 'Places prises',
      value: `${state.skippedFullCount}`,
      accent: '#F59E0B',
      icon: SkipForward,
    },
  ];

  return (
    <div className="grid grid-cols-2 gap-2.5">
      {tiles.map((tile) => {
        const IconComp = tile.icon;
        return (
          <div
            key={tile.title}
            className="flex flex-col gap-1.5 rounded-2xl border border-[#283248] bg-[#121826] p-3"
          >
            <IconComp className="h-[18px] w-[18px]" style={{ color: tile.accent }} />
            <p className="font-display text-[19px] font-semibold text-[#F8FAFC] tabular-nums truncate">
              {tile.value}
            </p>
            <p className="font-mono-tabular text-[11px] text-[#94A3B8] truncate">{tile.title}</p>
          </div>
        );
      })}
    </div>
  );
}

export function CalibratedPipelineCard({ currentPhase }: { currentPhase: AutomationPhase }) {
  const steps = [
    {
      stepNumber: 1,
      title: 'Ouvrir navigateur → pr.social/tasks',
      detail: 'Lance Brave ou Chrome selon votre sélection',
      active: currentPhase === AutomationPhase.OPENING_CHROME,
    },
    {
      stepNumber: 2,
      title: 'Cliquer « Abonnement sur Instagram »',
      detail: 'Sélectionne la tâche en haut de liste',
      active: currentPhase === AutomationPhase.SELECTING_TASK,
    },
    {
      stepNumber: 3,
      title: 'Cliquer sur « Commencer »',
      detail: 'Bouton orange principal du panneau tâche',
      active: currentPhase === AutomationPhase.STARTING_TASK,
    },
    {
      stepNumber: 4,
      title: 'Ouvrir le lien profil donné',
      detail: "Ciblage gauche (évite l'icône copier) → IG Lite ou navigateur",
      active: currentPhase === AutomationPhase.OPENING_PROFILE_LINK,
    },
    {
      stepNumber: 5,
      title: 'Cliquer « Suivre » (haut du profil)',
      detail: 'Filtré au-dessus de « Suggestions », demi ou pleine largeur',
      active: currentPhase === AutomationPhase.FOLLOWING_PROFILE,
    },
    {
      stepNumber: 6,
      title: 'Vérifier « Suivi(e) » → Retour 3 boutons',
      detail: 'Passe par Récents (▢) vers Brave/Chrome après IG Lite/IG',
      active:
        currentPhase === AutomationPhase.VERIFYING_FOLLOWED ||
        currentPhase === AutomationPhase.RETURNING_TO_CHROME,
    },
    {
      stepNumber: 7,
      title: 'Cliquer « Vérifier mon abonnement »',
      detail: 'Uniquement après passage réel sur le profil',
      active: currentPhase === AutomationPhase.VERIFYING_SUBSCRIPTION,
    },
    {
      stepNumber: 8,
      title: 'Attendre 5 s → « Tâche suivante »',
      detail: 'Les « Places prises » sont sautées sans compter dans la boucle',
      active:
        currentPhase === AutomationPhase.WAITING_POST_VERIFY ||
        currentPhase === AutomationPhase.CLICKING_NEXT_TASK ||
        currentPhase === AutomationPhase.SKIPPING_FULL_TASK,
    },
  ];

  return (
    <section className="rounded-[20px] border border-[#283248] bg-[#121826] p-4">
      <div className="flex flex-col gap-2">
        <div className="mb-1 flex items-center gap-2">
          <Sliders className="h-5 w-5 shrink-0 text-[#FF6B2C]" />
          <h2 className="text-base font-semibold text-[#F8FAFC]">
            Séquence calibrée (1 tâche vérifiée = 1 boucle)
          </h2>
        </div>

        {steps.map((step) => (
          <div
            key={step.stepNumber}
            className="flex items-center gap-3 rounded-xl px-3 py-2.5 transition-colors"
            style={{
              backgroundColor: step.active ? 'rgba(255, 107, 44, 0.14)' : '#1A2234',
              border: `1px solid ${step.active ? '#FF6B2C' : 'transparent'}`,
            }}
          >
            <div
              className="font-mono-tabular flex h-[26px] w-[26px] shrink-0 items-center justify-center rounded-full text-xs font-medium"
              style={{
                backgroundColor: step.active ? '#FF6B2C' : '#121826',
                color: step.active ? '#FFFFFF' : '#94A3B8',
              }}
            >
              {step.stepNumber}
            </div>
            <div className="min-w-0 flex-1">
              <p className="text-[13.5px] font-semibold text-[#F8FAFC]">{step.title}</p>
              <p className="font-mono-tabular text-[11px] text-[#94A3B8]">{step.detail}</p>
            </div>
          </div>
        ))}
      </div>
    </section>
  );
}

function ToggleSwitch({
  checked,
  disabled = false,
  onChange,
  label,
}: {
  checked: boolean;
  disabled?: boolean;
  onChange: (next: boolean) => void;
  label: string;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={`relative inline-flex h-7 w-12 shrink-0 items-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-40 ${
        checked ? 'bg-[#FF6B2C]' : 'bg-[#283248]'
      }`}
    >
      <span
        className={`inline-block h-5 w-5 transform rounded-full bg-white transition-transform ${
          checked ? 'translate-x-6' : 'translate-x-1'
        }`}
      />
    </button>
  );
}

export function CalibrationSettingsCard({
  state,
  onSelectBrowser,
  onSelectNavigationMode,
  onToggleInstagramLite,
  onToggleOverlay,
  onToggleOcr,
  onToggleHumanMode,
  onAdjustLoops,
  onResetStats,
}: {
  state: AutomationState;
  onSelectBrowser: (pkg: string) => void;
  onSelectNavigationMode: (mode: NavigationReturnMode) => void;
  onToggleInstagramLite: (enabled: boolean) => void;
  onToggleOverlay: (show: boolean) => void;
  onToggleOcr: (enabled: boolean) => void;
  onToggleHumanMode: (enabled: boolean) => void;
  onAdjustLoops: (delta: number) => void;
  onResetStats: () => void;
}) {
  const effectiveOcr = getEffectiveOcrEnabled(state);

  return (
    <section className="rounded-[20px] border border-[#283248] bg-[#121826] p-4">
      <div className="flex flex-col gap-3">
        <h2 className="text-base font-semibold text-[#F8FAFC]">Calibration &amp; Cycle</h2>

        <div>
          <p className="mb-2 text-[13.5px] text-[#94A3B8]">Navigateur cible</p>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => onSelectBrowser(AutomationConfig.CHROME_PACKAGE)}
              className="min-h-[38px] rounded-lg border px-3.5 py-1.5 text-xs font-semibold transition-colors"
              style={
                state.preferredBrowserPackage === AutomationConfig.CHROME_PACKAGE
                  ? {
                      backgroundColor: 'rgba(255,107,44,0.2)',
                      borderColor: 'rgba(255,107,44,0.6)',
                      color: '#FF6B2C',
                    }
                  : {
                      backgroundColor: '#1A2234',
                      borderColor: '#283248',
                      color: '#94A3B8',
                    }
              }
            >
              Chrome
            </button>
            <button
              type="button"
              onClick={() => onSelectBrowser(AutomationConfig.BRAVE_PACKAGE)}
              className="min-h-[38px] rounded-lg border px-3.5 py-1.5 text-xs font-semibold transition-colors"
              style={
                state.preferredBrowserPackage === AutomationConfig.BRAVE_PACKAGE
                  ? {
                      backgroundColor: 'rgba(255,107,44,0.2)',
                      borderColor: 'rgba(255,107,44,0.6)',
                      color: '#FF6B2C',
                    }
                  : {
                      backgroundColor: '#1A2234',
                      borderColor: '#283248',
                      color: '#94A3B8',
                    }
              }
            >
              Brave
            </button>
          </div>
        </div>

        <hr className="border-[#283248]" />

        <div>
          <p className="mb-2 text-[13.5px] text-[#94A3B8]">
            Mode de retour (Navigation 3 boutons)
          </p>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => onSelectNavigationMode(NavigationReturnMode.THREE_BUTTON_RECENTS)}
              className="min-h-[38px] rounded-lg border px-3.5 py-1.5 text-xs font-semibold transition-colors whitespace-nowrap"
              style={
                state.navigationReturnMode === NavigationReturnMode.THREE_BUTTON_RECENTS
                  ? {
                      backgroundColor: 'rgba(255,107,44,0.2)',
                      borderColor: 'rgba(255,107,44,0.6)',
                      color: '#FF6B2C',
                    }
                  : {
                      backgroundColor: '#1A2234',
                      borderColor: '#283248',
                      color: '#94A3B8',
                    }
              }
            >
              Récents (▢)
            </button>
            <button
              type="button"
              onClick={() => onSelectNavigationMode(NavigationReturnMode.THREE_BUTTON_BACK)}
              className="min-h-[38px] rounded-lg border px-3.5 py-1.5 text-xs font-semibold transition-colors whitespace-nowrap"
              style={
                state.navigationReturnMode === NavigationReturnMode.THREE_BUTTON_BACK
                  ? {
                      backgroundColor: 'rgba(255,107,44,0.2)',
                      borderColor: 'rgba(255,107,44,0.6)',
                      color: '#FF6B2C',
                    }
                  : {
                      backgroundColor: '#1A2234',
                      borderColor: '#283248',
                      color: '#94A3B8',
                    }
              }
            >
              Retour (◁)
            </button>
          </div>
        </div>

        <hr className="border-[#283248]" />

        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            <p className="text-[15px] text-[#F8FAFC]">
              Privilégier Instagram Lite (via navigateur)
            </p>
            <p className="font-mono-tabular text-[11px] leading-snug text-[#94A3B8]">
              {state.isInstagramLiteInstalled
                ? "Installé ✓ — si le navigateur redirige, choisit IG Lite puis revient par Récents (désactiver liens externes pour rester 100% Web)"
                : "Non installé — le navigateur gère directement l'ouverture"}
            </p>
          </div>
          <ToggleSwitch
            checked={state.useInstagramLiteIfAvailable}
            onChange={onToggleInstagramLite}
            label="Privilégier Instagram Lite"
          />
        </div>

        <hr className="border-[#283248]" />

        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            <p className="text-[15px] text-[#F8FAFC]">Reconnaissance OCR + Couleur</p>
            <p className="font-mono-tabular text-[11px] leading-snug text-[#94A3B8]">
              {state.isOcrSupportedOnDevice
                ? "Lit le texte à l'écran et repère les boutons orange/bleu"
                : 'Indisponible avant Android 11 (mode Arbre avancé actif)'}
            </p>
          </div>
          <ToggleSwitch
            checked={effectiveOcr}
            disabled={!state.isOcrSupportedOnDevice}
            onChange={onToggleOcr}
            label="Reconnaissance OCR + Couleur"
          />
        </div>

        <hr className="border-[#283248]" />

        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            <p className="text-[15px] text-[#F8FAFC]">Mode anti-détection humain</p>
            <p className="font-mono-tabular text-[11px] leading-snug text-[#94A3B8]">
              Micro-variations aléatoires de délais et coordonnées de clic
            </p>
          </div>
          <ToggleSwitch
            checked={state.humanModeEnabled}
            onChange={onToggleHumanMode}
            label="Mode anti-détection humain"
          />
        </div>

        <hr className="border-[#283248]" />

        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            <p className="text-[15px] text-[#F8FAFC]">Boucles par cycle (tâches vérifiées)</p>
            <p className="font-mono-tabular text-[11px] leading-snug text-[#94A3B8]">
              Pause auto de 35 min après {state.maxLoopsPerCycle} tâches vérifiées
            </p>
          </div>
          <div className="flex shrink-0 items-center gap-1">
            <button
              type="button"
              onClick={() => onAdjustLoops(-5)}
              aria-label="Diminuer"
              className="flex h-11 w-11 items-center justify-center rounded-xl text-[#F8FAFC] hover:bg-[#1A2234]"
            >
              <Minus className="h-4 w-4" />
            </button>
            <span className="font-mono-tabular min-w-[2.2rem] text-center text-base font-semibold text-[#F8FAFC]">
              {state.maxLoopsPerCycle}
            </span>
            <button
              type="button"
              onClick={() => onAdjustLoops(5)}
              aria-label="Augmenter"
              className="flex h-11 w-11 items-center justify-center rounded-xl text-[#F8FAFC] hover:bg-[#1A2234]"
            >
              <Plus className="h-4 w-4" />
            </button>
          </div>
        </div>

        <hr className="border-[#283248]" />

        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            <p className="text-[15px] text-[#F8FAFC]">Menu flottant OSD permanent</p>
            <p className="font-mono-tabular text-[11px] leading-snug text-[#94A3B8]">
              Affiche le panneau temps réel (étape + compteurs) même à l&apos;arrêt
            </p>
          </div>
          <ToggleSwitch
            checked={state.showOverlayWhenIdle}
            onChange={onToggleOverlay}
            label="Menu flottant OSD permanent"
          />
        </div>

        <button
          type="button"
          onClick={onResetStats}
          className="mt-1 flex h-12 w-full items-center justify-center gap-2 rounded-xl border border-[#283248] text-sm font-medium text-[#F8FAFC] transition hover:bg-[#1A2234] active:scale-[0.98]"
        >
          <RotateCcw className="h-[18px] w-[18px]" />
          <span>Réinitialiser les compteurs</span>
        </button>
      </div>
    </section>
  );
}

export function LiveLogsCard({ state }: { state: AutomationState }) {
  return (
    <section className="rounded-[20px] border border-[#283248] bg-[#121826] p-4">
      <div className="flex flex-col gap-2">
        <div className="flex items-center justify-between gap-2">
          <h2 className="text-base font-semibold text-[#F8FAFC]">Journal d&apos;exécution</h2>
          <span className="font-mono-tabular text-[11px] text-[#94A3B8]">
            {state.logs.length} entrées
          </span>
        </div>

        {state.logs.length === 0 ? (
          <p className="py-2 text-[13.5px] text-[#94A3B8]">
            Aucun événement enregistré. Activez l&apos;accessibilité puis appuyez sur Démarrer.
          </p>
        ) : (
          <div className="flex flex-col divide-y divide-[#283248]/50">
            {state.logs.slice(0, 15).map((entry) => {
              const color =
                entry.level === LogLevel.SUCCESS
                  ? '#22C55E'
                  : entry.level === LogLevel.WARNING
                    ? '#F59E0B'
                    : entry.level === LogLevel.ERROR
                      ? '#EF4444'
                      : '#38BDF8';

              const IconComp =
                entry.level === LogLevel.SUCCESS
                  ? CheckCircle2
                  : entry.level === LogLevel.INFO
                    ? Info
                    : AlertTriangle;

              return (
                <div key={entry.id} className="flex items-start gap-2 py-2">
                  <IconComp
                    className="mt-0.5 h-3.5 w-3.5 shrink-0"
                    style={{ color }}
                  />
                  <span className="font-mono-tabular shrink-0 text-[11px] text-[#94A3B8]">
                    {formatTimestamp(entry.timestampMs)}
                  </span>
                  <span className="text-[13.5px] leading-snug text-[#F8FAFC] flex-1">
                    {entry.message}
                  </span>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </section>
  );
}
