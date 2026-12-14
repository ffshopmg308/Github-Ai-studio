import { useEffect, useRef, useState } from 'react';
import { AutomationConfig } from '../automation/config';
import {
  AutomationPhase,
  AutomationState,
  formatEarningsUsd,
  getSuccessRatePercent,
  LogLevel,
} from '../automation/models';

interface FloatingCounterOverlayProps {
  state: AutomationState;
  onTogglePauseClick: () => void;
  onStopClick: () => void;
  onCloseClick: () => void;
}

function osdPhaseLabel(phase: AutomationPhase): string {
  switch (phase) {
    case AutomationPhase.IDLE:
      return 'PRÊT';
    case AutomationPhase.OPENING_CHROME:
      return '1/8 • Ouverture navigateur';
    case AutomationPhase.SELECTING_TASK:
      return "2/8 • Choix d'une tâche";
    case AutomationPhase.STARTING_TASK:
      return '3/8 • Clic « Commencer »';
    case AutomationPhase.OPENING_PROFILE_LINK:
      return '4/8 • Ouverture profil';
    case AutomationPhase.FOLLOWING_PROFILE:
      return '5/8 • Clic sur « Suivre »';
    case AutomationPhase.VERIFYING_FOLLOWED:
      return '6/8 • Suivi OK ✓';
    case AutomationPhase.RETURNING_TO_CHROME:
      return '6/8 • Retour navigateur';
    case AutomationPhase.VERIFYING_SUBSCRIPTION:
      return '7/8 • Clic « Vérifier »';
    case AutomationPhase.WAITING_POST_VERIFY:
      return '8/8 • Vérification…';
    case AutomationPhase.CLICKING_NEXT_TASK:
      return '8/8 • Tâche suivante';
    case AutomationPhase.SKIPPING_FULL_TASK:
      return 'SAUT • Places prises';
    case AutomationPhase.COOLDOWN_PAUSE:
      return 'PAUSE • Repos 35m';
    case AutomationPhase.PAUSED:
      return 'PAUSE';
    case AutomationPhase.ERROR:
      return 'ERREUR';
  }
}

function formatDuration(ms: number): string {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const min = Math.floor(totalSec / 60);
  const sec = totalSec % 60;
  return `${String(min).padStart(2, '0')}:${String(sec).padStart(2, '0')}`;
}

function formatShortTime(ms: number): string {
  const d = new Date(ms);
  return `${String(d.getMinutes()).padStart(2, '0')}:${String(d.getSeconds()).padStart(2, '0')}`;
}

export function FloatingCounterOverlay({
  state,
  onTogglePauseClick,
  onStopClick,
  onCloseClick,
}: FloatingCounterOverlayProps) {
  const [isExpanded, setIsExpanded] = useState(true);
  const [position, setPosition] = useState<{ right: number; top: number }>({
    right: 12,
    top: 72,
  });
  const dragRef = useRef<{
    dragging: boolean;
    startX: number;
    startY: number;
    origRight: number;
    origTop: number;
  } | null>(null);
  const panelRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const onPointerMove = (e: PointerEvent) => {
      const drag = dragRef.current;
      if (!drag || !drag.dragging) return;
      const dx = drag.startX - e.clientX;
      const dy = e.clientY - drag.startY;
      const panelWidth = panelRef.current?.offsetWidth ?? 240;
      const maxRight = Math.max(8, window.innerWidth - panelWidth - 8);
      const maxTop = Math.max(20, window.innerHeight - 140);
      setPosition({
        right: Math.max(8, Math.min(maxRight, drag.origRight + dx)),
        top: Math.max(12, Math.min(maxTop, drag.origTop + dy)),
      });
    };
    const onPointerUp = () => {
      if (dragRef.current) {
        dragRef.current.dragging = false;
      }
    };
    window.addEventListener('pointermove', onPointerMove);
    window.addEventListener('pointerup', onPointerUp);
    return () => {
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', onPointerUp);
    };
  }, []);

  if (state.isHudClosedByUser || (!state.isRunning && !state.showOverlayWhenIdle)) {
    return null;
  }

  const dotColor =
    !state.isRunning || state.isPaused
      ? '#64748B'
      : state.phase === AutomationPhase.COOLDOWN_PAUSE
        ? '#F59E0B'
        : '#22C55E';

  const stepLabel = !state.isRunning
    ? 'PRÊT (En attente)'
    : state.isPaused && state.phase === AutomationPhase.ERROR
      ? 'ALERTE IG (Pause)'
      : state.isPaused
        ? 'EN PAUSE'
        : state.phase === AutomationPhase.COOLDOWN_PAUSE
          ? `REPOS ${formatDuration(state.cooldownRemainingMs)}`
          : state.phase === AutomationPhase.WAITING_POST_VERIFY
            ? `8/8 • Attente ${Math.floor(state.postVerifyRemainingMs / 1000) + 1}s`
            : osdPhaseLabel(state.phase);

  const browserTag = AutomationConfig.displayNameForPackage(state.preferredBrowserPackage);
  const handleTag = state.activeTargetHandle ?? '—';
  const latencyTag = state.lastReactionLatencyMs > 0 ? ` • ${state.lastReactionLatencyMs}ms` : '';
  const successRate = getSuccessRatePercent(state.verifiedCount, state.skippedFullCount);
  const recentLogs = state.logs.slice(0, 2);

  return (
    <div
      ref={panelRef}
      style={{
        right: `${position.right}px`,
        top: `${position.top}px`,
        width: isExpanded ? '248px' : '216px',
      }}
      onPointerDown={(e) => {
        if ((e.target as HTMLElement).closest('button')) return;
        dragRef.current = {
          dragging: true,
          startX: e.clientX,
          startY: e.clientY,
          origRight: position.right,
          origTop: position.top,
        };
      }}
      className="fixed z-40 cursor-grab select-none rounded-xl border border-[#FF6B2C]/60 bg-[#090D16]/92 px-2.5 py-2 shadow-2xl backdrop-blur-md active:cursor-grabbing"
    >
      {/* Header bar */}
      <div className="flex items-center gap-1">
        <span
          className="mr-1 h-2 w-2 shrink-0 rounded-full"
          style={{ backgroundColor: dotColor }}
        />
        <span className="font-mono-tabular flex-1 text-[10.5px] font-bold text-[#FF6B2C] truncate">
          PR BOT // OSD
        </span>

        <button
          type="button"
          onClick={() => setIsExpanded((v) => !v)}
          title={isExpanded ? 'Réduire' : 'Déplier'}
          className="flex h-[26px] w-[26px] items-center justify-center rounded-[7px] bg-[#1E293B] text-[11px] font-bold text-[#CBD5E1] hover:bg-[#334155]"
        >
          {isExpanded ? '−' : '+'}
        </button>

        {state.isRunning && (
          <button
            type="button"
            onClick={onStopClick}
            title="Arrêter"
            className="flex h-[26px] w-[26px] items-center justify-center rounded-[7px] bg-[#3F1D24] text-[11px] font-bold text-[#FCA5A5] hover:bg-[#5b2530]"
          >
            ■
          </button>
        )}

        <button
          type="button"
          onClick={onTogglePauseClick}
          title={!state.isRunning || state.isPaused ? 'Démarrer / Reprendre' : 'Pause'}
          className="flex h-[26px] w-[26px] items-center justify-center rounded-[7px] bg-[#FF6B2C] text-[11px] font-bold text-white hover:bg-[#ff7d47]"
        >
          {!state.isRunning || state.isPaused ? '▶' : '⏸'}
        </button>

        <button
          type="button"
          onClick={onCloseClick}
          title="Fermer le menu flottant"
          className="flex h-[26px] w-[26px] items-center justify-center rounded-[7px] bg-[#2A161B] text-[11px] font-bold text-[#FCA5A5] hover:bg-[#442129]"
        >
          ✕
        </button>
      </div>

      {/* Telemetry metrics bar */}
      <div className="grid grid-cols-4 gap-1 pb-1 pt-1.5">
        <div>
          <p className="font-mono-tabular text-[7.5px] font-bold text-[#64748B]">GAINS</p>
          <p className="font-mono-tabular text-[11px] font-bold text-[#4ADE80] truncate">
            {formatEarningsUsd(state.totalEarnedUsd)}
          </p>
        </div>
        <div>
          <p className="font-mono-tabular text-[7.5px] font-bold text-[#64748B]">VÉRIF.</p>
          <p className="font-mono-tabular text-[11px] font-bold text-[#22C55E] truncate">
            {state.verifiedCount}
          </p>
        </div>
        <div>
          <p className="font-mono-tabular text-[7.5px] font-bold text-[#64748B]">BOUCLE</p>
          <p className="font-mono-tabular text-[11px] font-bold text-[#38BDF8] truncate">
            {state.currentCycleLoops}/{state.maxLoopsPerCycle}
          </p>
        </div>
        <div>
          <p className="font-mono-tabular text-[7.5px] font-bold text-[#64748B]">TAUX</p>
          <p className="font-mono-tabular text-[11px] font-bold text-[#F59E0B] truncate">
            {successRate}%
          </p>
        </div>
      </div>

      {/* Expanded OSD details */}
      {isExpanded && (
        <div className="mt-1 border-t border-[#334155] pt-1.5">
          <p className="font-mono-tabular text-[10.5px] font-bold text-[#F8FAFC] truncate">
            ÉTAPE : {stepLabel}
          </p>
          <p className="font-mono-tabular mt-0.5 text-[10px] text-[#38BDF8] truncate">
            CIBLE : {handleTag} • {browserTag} • ⚡{state.powerLevelPercent}%{latencyTag}
          </p>
          <p className="font-mono-tabular mt-1 line-clamp-2 text-[9.5px] text-[#FDBA74]">
            INFO  : {state.hudTelemetry}
          </p>

          <p className="font-mono-tabular mt-1.5 text-[8.5px] font-bold text-[#64748B]">
            DERNIÈRES ACTIONS
          </p>
          {recentLogs.length === 0 ? (
            <p className="font-mono-tabular text-[8.5px] text-[#94A3B8]">• —</p>
          ) : (
            <div className="flex flex-col gap-0.5">
              {recentLogs.map((entry) => {
                const color =
                  entry.level === LogLevel.SUCCESS
                    ? '#4ADE80'
                    : entry.level === LogLevel.WARNING
                      ? '#FBBF24'
                      : entry.level === LogLevel.ERROR
                        ? '#F87171'
                        : '#CBD5E1';
                return (
                  <p
                    key={entry.id}
                    className="font-mono-tabular line-clamp-2 text-[8.5px]"
                    style={{ color }}
                  >
                    {formatShortTime(entry.timestampMs)} {entry.message}
                  </p>
                );
              })}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
