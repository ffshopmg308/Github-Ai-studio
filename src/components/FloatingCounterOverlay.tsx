import React, { useState } from 'react';
import { Play, Pause, Square, Minus, Plus, X, Move, ExternalLink } from 'lucide-react';
import { AutomationState, AutomationPhase } from '../types/automation';

interface FloatingCounterOverlayProps {
  state: AutomationState;
  onTogglePause: () => void;
  onStop: () => void;
  onStart: () => void;
  onCloseHud: () => void;
  onOpenSimulator: () => void;
}

export const FloatingCounterOverlay: React.FC<FloatingCounterOverlayProps> = ({
  state,
  onTogglePause,
  onStop,
  onStart,
  onCloseHud,
  onOpenSimulator,
}) => {
  const [isMinimized, setIsMinimized] = useState(false);
  const [position, setPosition] = useState({ x: 16, y: 80 });
  const [isDragging, setIsDragging] = useState(false);
  const [dragOffset, setDragOffset] = useState({ x: 0, y: 0 });

  const handleMouseDown = (e: React.MouseEvent) => {
    setIsDragging(true);
    setDragOffset({
      x: e.clientX - position.x,
      y: e.clientY - position.y,
    });
  };

  const handleMouseMove = (e: React.MouseEvent) => {
    if (!isDragging) return;
    setPosition({
      x: Math.max(8, Math.min(window.innerWidth - 260, e.clientX - dragOffset.x)),
      y: Math.max(8, Math.min(window.innerHeight - 180, e.clientY - dragOffset.y)),
    });
  };

  const handleMouseUp = () => {
    setIsDragging(false);
  };

  if (!state.showOverlayWhenIdle && !state.isRunning) {
    return null;
  }

  return (
    <div
      style={{ left: `${position.x}px`, top: `${position.y}px` }}
      onMouseMove={handleMouseMove}
      onMouseUp={handleMouseUp}
      className="fixed z-50 w-72 bg-[#121824]/95 backdrop-blur-md border border-slate-700/80 rounded-2xl shadow-2xl overflow-hidden select-none"
    >
      {/* Header / Drag Handle */}
      <div
        onMouseDown={handleMouseDown}
        className="flex items-center justify-between px-3 py-2 bg-slate-800/80 border-b border-slate-700/60 cursor-move"
      >
        <div className="flex items-center space-x-2">
          <Move className="w-3.5 h-3.5 text-orange-400" />
          <span className="text-xs font-bold tracking-wide text-white uppercase">PR BOT • OSD HUD</span>
        </div>
        <div className="flex items-center space-x-1">
          <button
            onClick={() => setIsMinimized(!isMinimized)}
            className="p-1 hover:bg-slate-700 rounded text-slate-300 hover:text-white transition-colors"
            title={isMinimized ? "Agrandir" : "Réduire"}
          >
            <Minus className="w-3.5 h-3.5" />
          </button>
          <button
            onClick={onCloseHud}
            className="p-1 hover:bg-red-500/20 rounded text-slate-300 hover:text-red-400 transition-colors"
            title="Fermer le HUD"
          >
            <X className="w-3.5 h-3.5" />
          </button>
        </div>
      </div>

      {!isMinimized && (
        <div className="p-3 space-y-2.5">
          {/* Phase status */}
          <div className="flex items-center justify-between text-xs">
            <span className="text-slate-400">Statut :</span>
            <span className={`font-semibold px-2 py-0.5 rounded-full text-[11px] ${
              state.isRunning && !state.isPaused
                ? 'bg-emerald-500/20 text-emerald-400 border border-emerald-500/30 animate-pulse'
                : state.isPaused
                ? 'bg-amber-500/20 text-amber-400 border border-amber-500/30'
                : 'bg-slate-700/50 text-slate-300'
            }`}>
              {state.phase}
            </span>
          </div>

          {/* Counters Grid */}
          <div className="grid grid-cols-3 gap-2 text-center">
            <div className="bg-slate-900/80 p-1.5 rounded-xl border border-slate-800">
              <div className="text-[10px] text-slate-400">Boucle</div>
              <div className="text-sm font-bold text-orange-400 font-mono">
                {state.currentCycleLoops}/{state.maxLoopsPerCycle}
              </div>
            </div>
            <div className="bg-slate-900/80 p-1.5 rounded-xl border border-slate-800">
              <div className="text-[10px] text-slate-400">Vérifiées</div>
              <div className="text-sm font-bold text-emerald-400 font-mono">
                {state.verifiedCount}
              </div>
            </div>
            <div className="bg-slate-900/80 p-1.5 rounded-xl border border-slate-800">
              <div className="text-[10px] text-slate-400">Gain Est.</div>
              <div className="text-sm font-bold text-sky-400 font-mono">
                {state.formattedEarningsUsd}
              </div>
            </div>
          </div>

          {/* Quick simulator / browser preview button */}
          <button
            onClick={onOpenSimulator}
            className="w-full flex items-center justify-center space-x-1.5 py-1.5 px-2 bg-orange-500/15 hover:bg-orange-500/25 border border-orange-500/30 rounded-xl text-orange-300 text-xs font-semibold transition-colors"
          >
            <ExternalLink className="w-3.5 h-3.5" />
            <span>Ouvrir Simulateur Live pr.social</span>
          </button>

          {/* Action buttons */}
          <div className="flex items-center space-x-2 pt-1">
            {!state.isRunning ? (
              <button
                onClick={onStart}
                disabled={!state.isAccessibilityEnabled}
                className={`flex-1 flex items-center justify-center space-x-1 py-1.5 rounded-xl text-xs font-bold text-white transition-colors ${
                  state.isAccessibilityEnabled ? 'bg-orange-500 hover:bg-orange-600' : 'bg-slate-700 opacity-50 cursor-not-allowed'
                }`}
              >
                <Play className="w-3.5 h-3.5 fill-white" />
                <span>Démarrer</span>
              </button>
            ) : (
              <>
                <button
                  onClick={onTogglePause}
                  className={`flex-1 flex items-center justify-center space-x-1 py-1.5 rounded-xl text-xs font-bold transition-colors ${
                    state.isPaused ? 'bg-emerald-500 hover:bg-emerald-600 text-slate-950' : 'bg-amber-500 hover:bg-amber-600 text-slate-950'
                  }`}
                >
                  {state.isPaused ? <Play className="w-3.5 h-3.5 fill-current" /> : <Pause className="w-3.5 h-3.5 fill-current" />}
                  <span>{state.isPaused ? "Reprendre" : "Pause"}</span>
                </button>
                <button
                  onClick={onStop}
                  className="flex items-center justify-center py-1.5 px-3 bg-red-500/20 hover:bg-red-500/30 border border-red-500/40 text-red-400 rounded-xl text-xs font-bold transition-colors"
                >
                  <Square className="w-3.5 h-3.5 fill-current" />
                </button>
              </>
            )}
          </div>
        </div>
      )}
    </div>
  );
};
