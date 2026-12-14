import React, { useState } from 'react';
import { X, ExternalLink, ShieldCheck, Camera, Sparkles, CheckCircle2, AlertCircle, RefreshCw } from 'lucide-react';
import { AutomationState, AutomationPhase } from '../types/automation';

interface TaskSimulatorModalProps {
  state: AutomationState;
  onClose: () => void;
  onTriggerManualTask: () => void;
}

export const TaskSimulatorModal: React.FC<TaskSimulatorModalProps> = ({
  state,
  onClose,
  onTriggerManualTask,
}) => {
  const [mockTaskState, setMockTaskState] = useState<'idle' | 'started' | 'profile_opened' | 'followed' | 'verified'>('idle');

  return (
    <div className="fixed inset-0 z-50 bg-slate-950/80 backdrop-blur-sm flex items-center justify-center p-4">
      <div className="bg-[#121824] border border-slate-700/80 rounded-3xl w-full max-w-3xl overflow-hidden shadow-2xl flex flex-col max-h-[90vh]">
        
        {/* Browser Top Bar */}
        <div className="flex items-center justify-between px-4 py-3 bg-slate-900 border-b border-slate-800">
          <div className="flex items-center space-x-2">
            <div className="flex space-x-1.5">
              <div className="w-3 h-3 rounded-full bg-red-500/80" />
              <div className="w-3 h-3 rounded-full bg-amber-500/80" />
              <div className="w-3 h-3 rounded-full bg-emerald-500/80" />
            </div>
            <div className="ml-4 px-3 py-1 bg-slate-800/80 rounded-full border border-slate-700 text-xs font-mono text-slate-300 flex items-center space-x-1.5">
              <ShieldCheck className="w-3.5 h-3.5 text-emerald-400" />
              <span>https://pr.social/tasks</span>
            </div>
          </div>
          <div className="flex items-center space-x-2">
            <span className="text-xs text-orange-400 font-semibold px-2 py-0.5 bg-orange-500/10 rounded-full border border-orange-500/20">
              Pilote : {state.preferredBrowserPackage.includes('brave') ? 'Brave' : 'Chrome'}
            </span>
            <button
              onClick={onClose}
              className="p-1.5 hover:bg-slate-800 rounded-full text-slate-400 hover:text-white transition-colors"
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        </div>

        {/* Browser Content Area */}
        <div className="p-6 overflow-y-auto space-y-6 flex-1 bg-[#0A0E17]">
          
          {/* Status banner */}
          <div className="bg-slate-900/90 border border-slate-800 rounded-2xl p-4 flex items-center justify-between">
            <div className="space-y-1">
              <div className="text-xs text-slate-400 uppercase tracking-wider font-semibold">PR BOT Live State</div>
              <div className="text-sm font-bold text-white flex items-center space-x-2">
                <span className="w-2.5 h-2.5 rounded-full bg-emerald-400 animate-ping" />
                <span>{state.phase}</span>
              </div>
            </div>
            <div className="flex items-center space-x-3 text-right">
              <div>
                <div className="text-xs text-slate-400">Boucle actuelle</div>
                <div className="text-sm font-mono font-bold text-orange-400">{state.currentCycleLoops} / {state.maxLoopsPerCycle}</div>
              </div>
              <div>
                <div className="text-xs text-slate-400">Gains</div>
                <div className="text-sm font-mono font-bold text-sky-400">{state.formattedEarningsUsd}</div>
              </div>
            </div>
          </div>

          {/* pr.social tasks simulated list */}
          <div className="space-y-4">
            <div className="flex items-center justify-between">
              <h3 className="text-base font-bold text-white flex items-center space-x-2">
                <Camera className="w-5 h-5 text-pink-500" />
                <span>Tâches d'abonnements Instagram (Simulateur)</span>
              </h3>
              <button
                onClick={onTriggerManualTask}
                className="px-3 py-1.5 bg-orange-500 hover:bg-orange-600 text-white rounded-xl text-xs font-bold transition-colors flex items-center space-x-1.5"
              >
                <RefreshCw className="w-3.5 h-3.5" />
                <span>Simuler cycle complet maintenant</span>
              </button>
            </div>

            {/* Task Card Example */}
            <div className="bg-slate-900 border border-slate-800 rounded-2xl p-5 space-y-4 relative overflow-hidden">
              <div className="absolute top-0 right-0 w-32 h-32 bg-orange-500/5 rounded-full blur-2xl pointer-events-none" />
              
              <div className="flex items-start justify-between">
                <div className="flex items-center space-x-3">
                  <div className="w-10 h-10 rounded-2xl bg-gradient-to-br from-purple-600 via-pink-600 to-orange-500 flex items-center justify-center text-white font-bold">
                    IG
                  </div>
                  <div>
                    <div className="text-sm font-bold text-white">Abonnement profil Instagram (#1042)</div>
                    <div className="text-xs text-slate-400">Récompense : +$0.0050 USD • Statut : Prêt</div>
                  </div>
                </div>
                <span className="px-2.5 py-1 bg-emerald-500/15 border border-emerald-500/30 text-emerald-400 rounded-full text-xs font-semibold">
                  Actif
                </span>
              </div>

              <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 space-y-3">
                <div className="flex items-center justify-between text-xs text-slate-300">
                  <span>Cible : <span className="text-white font-mono font-bold">@creator_lifestyle</span></span>
                  <span className="text-orange-400">Pipeline Étape 1 à 7</span>
                </div>
                
                <div className="flex flex-wrap gap-2 pt-2">
                  <button
                    onClick={() => setMockTaskState('started')}
                    className="px-3 py-1.5 bg-orange-500 hover:bg-orange-600 text-white rounded-xl text-xs font-bold transition-colors"
                  >
                    1. Commencer
                  </button>
                  <button
                    onClick={() => setMockTaskState('profile_opened')}
                    className="px-3 py-1.5 bg-slate-800 hover:bg-slate-700 text-slate-200 rounded-xl text-xs font-semibold transition-colors flex items-center space-x-1"
                  >
                    <ExternalLink className="w-3 h-3" />
                    <span>2. Ouvrir Profil</span>
                  </button>
                  <button
                    onClick={() => setMockTaskState('followed')}
                    className="px-3 py-1.5 bg-purple-500/20 hover:bg-purple-500/30 border border-purple-500/40 text-purple-300 rounded-xl text-xs font-semibold transition-colors"
                  >
                    3. Suivre (IG)
                  </button>
                  <button
                    onClick={() => setMockTaskState('verified')}
                    className="px-3 py-1.5 bg-emerald-500/20 hover:bg-emerald-500/30 border border-emerald-500/40 text-emerald-300 rounded-xl text-xs font-semibold transition-colors flex items-center space-x-1"
                  >
                    <CheckCircle2 className="w-3.5 h-3.5" />
                    <span>4. Vérifier abonnement</span>
                  </button>
                </div>
              </div>

              {/* Simulation feedback */}
              <div className="text-xs text-slate-400 flex items-center space-x-2">
                <Sparkles className="w-4 h-4 text-orange-400" />
                <span>PR BOT analyse l'arbre d'accessibilité et les boutons orange/bleu avec une latence de {state.performanceProfile.estimatedClickReactionMs} ms.</span>
              </div>
            </div>

            {/* Quick helper note */}
            <div className="bg-slate-900/60 border border-slate-800/80 rounded-xl p-4 text-xs text-slate-400 space-y-1">
              <div className="font-semibold text-white">Mode d'emploi du simulateur</div>
              <p>Vous pouvez lancer l'automatisation globale depuis le tableau de bord ou tester manuellement chaque étape ici. Le bot gère automatiquement les 50 tâches par cycle et la pause de 35 minutes.</p>
            </div>
          </div>
        </div>

        {/* Footer */}
        <div className="px-6 py-3 bg-slate-900 border-t border-slate-800 flex items-center justify-between">
          <span className="text-xs text-slate-400">PR BOT v0.1.4-pre1 • Développé par Joh Nah</span>
          <button
            onClick={onClose}
            className="px-4 py-2 bg-slate-800 hover:bg-slate-700 text-white rounded-xl text-xs font-bold transition-colors"
          >
            Fermer le simulateur
          </button>
        </div>

      </div>
    </div>
  );
};
