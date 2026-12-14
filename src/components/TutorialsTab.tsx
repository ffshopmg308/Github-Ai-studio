import React from 'react';
import { Smartphone, MousePointerClick, PlayCircle, Shield, Accessibility, Layers, Settings } from 'lucide-react';
import { AutomationState } from '../types/automation';

interface TutorialsTabProps {
  state: AutomationState;
  onOpenAccessibilitySettings: () => void;
  onOpenOverlaySettings: () => void;
  onOpenSystemSettings: () => void;
}

export const TutorialsTab: React.FC<TutorialsTabProps> = ({
  state,
  onOpenAccessibilitySettings,
  onOpenOverlaySettings,
  onOpenSystemSettings,
}) => {
  return (
    <div className="max-w-[680px] w-full mx-auto p-4 space-y-4">
      
      {/* Tutorial Card 1 */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-4 shadow-xl">
        <div className="flex items-center space-x-3">
          <div className="w-10 h-10 rounded-2xl bg-orange-500/15 flex items-center justify-center text-orange-400">
            <Smartphone className="w-5 h-5" />
          </div>
          <h3 className="text-base font-bold text-white">1. Installation & Permissions (Android 7.1 à 16 / Web)</h3>
        </div>
        <div className="space-y-2 text-xs text-slate-300 leading-relaxed">
          <p>1) Installez l'APK PR BOT et autorisez l'installation depuis cette source si demandé.</p>
          <p>2) Sur Android 13 à 16 : si Accessibilité est grisé (Paramètre restreint), ouvrez Paramètres du téléphone → Applications → PR BOT → menu ⋮ → Autoriser les paramètres restreints.</p>
          <p>3) Activez « PR BOT Automatisation » dans Accessibilité pour autoriser les clics, le menu flottant et les retours automatiques.</p>
          <p>4) Sur Android 8 à 16, autorisez « Superposer aux autres applis » pour le menu flottant OSD.</p>
          <p>5) Réglez la batterie de PR BOT sur « Sans restriction / Ne pas optimiser » afin d'éviter la fermeture du service.</p>
        </div>
        <div className="flex gap-3 pt-2">
          <button
            onClick={onOpenAccessibilitySettings}
            className="flex-1 flex items-center justify-center space-x-2 py-2.5 px-4 bg-[#1A2234] hover:bg-slate-800 border border-slate-700/80 rounded-2xl text-xs font-semibold text-white transition-colors"
          >
            <Accessibility className="w-4 h-4 text-orange-400" />
            <span>Accessibilité</span>
          </button>
          <button
            onClick={onOpenOverlaySettings}
            className="flex-1 flex items-center justify-center space-x-2 py-2.5 px-4 bg-[#1A2234] hover:bg-slate-800 border border-slate-700/80 rounded-2xl text-xs font-semibold text-white transition-colors"
          >
            <Layers className="w-4 h-4 text-sky-400" />
            <span>Superposition</span>
          </button>
        </div>
      </div>

      {/* Tutorial Card 2 */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-4 shadow-xl">
        <div className="flex items-center space-x-3">
          <div className="w-10 h-10 rounded-2xl bg-cyan-500/15 flex items-center justify-center text-cyan-400">
            <MousePointerClick className="w-5 h-5" />
          </div>
          <h3 className="text-base font-bold text-white">2. Navigation 3 boutons & Instagram Lite</h3>
        </div>
        <div className="space-y-2 text-xs text-slate-300 leading-relaxed">
          <p>• Activez la « Navigation à 3 boutons » (◁ Retour • ○ Accueil • ▢ Récents) dans Paramètres → Système → Gestes.</p>
          <p>• PR BOT laisse toujours le navigateur gérer l'ouverture : si Brave/Chrome redirige vers Instagram Lite, PR BOT y clique « Suivre » puis revient par Récents (▢) vers votre navigateur.</p>
          <p>• Pour un mode 100% Web, désactivez « Ouvrir les liens compatibles » dans les infos d'Instagram.</p>
        </div>
        <button
          onClick={onOpenSystemSettings}
          className="w-full flex items-center justify-center space-x-2 py-2.5 px-4 bg-[#1A2234] hover:bg-slate-800 border border-slate-700/80 rounded-2xl text-xs font-semibold text-white transition-colors pt-2"
        >
          <Settings className="w-4 h-4 text-cyan-400" />
          <span>Ouvrir les paramètres système</span>
        </button>
      </div>

      {/* Tutorial Card 3 */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-4 shadow-xl">
        <div className="flex items-center space-x-3">
          <div className="w-10 h-10 rounded-2xl bg-emerald-500/15 flex items-center justify-center text-emerald-400">
            <PlayCircle className="w-5 h-5" />
          </div>
          <h3 className="text-base font-bold text-white">3. Comment lancer une session</h3>
        </div>
        <div className="space-y-2 text-xs text-slate-300 leading-relaxed">
          <p>1) Connectez-vous à https://pr.social/tasks dans Brave ou Chrome et connectez votre compte Instagram / Instagram Lite.</p>
          <p>2) Dans l'onglet Contrôle, choisissez votre navigateur et réglez la limite de boucle (50 tâches vérifiées par cycle).</p>
          <p>3) Note : les tâches « Toutes les places sont prises » sont sautées sans augmenter le compteur de boucle (1/50).</p>
          <p>4) Appuyez sur « Démarrer l'automatisation » (ou sur ▶ depuis le menu flottant).</p>
        </div>
      </div>

      {/* Tutorial Card 4 */}
      <div className="bg-[#121824] border border-slate-800 rounded-3xl p-6 space-y-4 shadow-xl">
        <div className="flex items-center space-x-3">
          <div className="w-10 h-10 rounded-2xl bg-amber-500/15 flex items-center justify-center text-amber-400">
            <Shield className="w-5 h-5" />
          </div>
          <h3 className="text-base font-bold text-white">4. Compatibilité Android & Menu flottant OSD</h3>
        </div>
        <div className="space-y-2 text-xs text-slate-300 leading-relaxed">
          <p>• Android 11 à 16 (détecté : {state.isOcrSupportedOnDevice ? "oui, votre appareil" : "non"}) : Mode Complet avec OCR ML Kit, détection de couleur orange/bleu et arbre d'accessibilité.</p>
          <p>• Android 7.1 à 10 : Mode Compatibilité avec lecture approfondie de l'arbre d'accessibilité et menu flottant automatique.</p>
          <p>• Menu flottant OSD : glissez-le où vous voulez, pliez (−/+), mettez en pause (▶/⏸) ou arrêtez sans couper le bot.</p>
          <p>• Sécurité compte : le Mode anti-détection humain ajoute de légères variations, et toute alerte met le bot en pause immédiatement.</p>
        </div>
      </div>

    </div>
  );
};
