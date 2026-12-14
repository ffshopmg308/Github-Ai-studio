import {
  Accessibility,
  Hand,
  Layers,
  PlayCircle,
  Settings,
  ShieldCheck,
  Smartphone,
} from 'lucide-react';
import type { ComponentType } from 'react';
import { AutomationConfig } from '../automation/config';
import { AutomationState } from '../automation/models';

interface TutorialScreenProps {
  state: AutomationState;
  onOpenAccessibilitySettings: () => void;
  onOpenOverlaySettings: () => void;
  onOpenSystemSettings: () => void;
}

function TutorialSectionCard({
  icon: IconComp,
  accent,
  title,
  steps,
  children,
}: {
  icon: ComponentType<{ className?: string; style?: React.CSSProperties }>;
  accent: string;
  title: string;
  steps: string[];
  children?: React.ReactNode;
}) {
  return (
    <section className="rounded-[20px] border border-[#283248] bg-[#121826] p-4">
      <div className="flex flex-col gap-2.5">
        <div className="flex items-center gap-2.5">
          <div
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full"
            style={{ backgroundColor: `${accent}26`, color: accent }}
          >
            <IconComp className="h-5 w-5" />
          </div>
          <h2 className="text-base font-bold text-[#F8FAFC]">{title}</h2>
        </div>

        <div className="flex flex-col gap-2">
          {steps.map((step, idx) => (
            <p key={idx} className="text-[13.5px] leading-relaxed text-[#94A3B8]">
              {step}
            </p>
          ))}
        </div>

        {children && <div className="pt-1">{children}</div>}
      </div>
    </section>
  );
}

export function TutorialScreen({
  state,
  onOpenAccessibilitySettings,
  onOpenOverlaySettings,
  onOpenSystemSettings,
}: TutorialScreenProps) {
  const showOverlayBtn = AutomationConfig.isOverlayPermissionSupported(state.androidSdkInt);

  return (
    <div className="flex flex-col gap-3.5">
      <TutorialSectionCard
        icon={Smartphone}
        accent="#FF6B2C"
        title="1. Installation & Permissions (Android 7.1 à 16)"
        steps={[
          "1) Installez l'APK PR BOT et autorisez l'installation depuis cette source si demandé.",
          '2) Sur Android 13 à 16 : si Accessibilité est grisé (Paramètre restreint), ouvrez Paramètres du téléphone → Applications → PR BOT → menu ⋮ (en haut à droite) → Autoriser les paramètres restreints.',
          '3) Activez « PR BOT Automatisation » dans Accessibilité pour autoriser les clics, le menu flottant et les retours automatiques.',
          '4) Sur Android 8 à 16, autorisez « Superposer aux autres applis » pour le menu flottant OSD (automatique via Accessibilité sur Android 7.1).',
          '5) Réglez la batterie de PR BOT sur « Sans restriction / Ne pas optimiser » (Xiaomi, Samsung, Oppo, Tecno/Infinix) afin d’éviter la fermeture du service et du menu flottant.',
        ]}
      >
        <div className="flex gap-2">
          <button
            type="button"
            onClick={onOpenAccessibilitySettings}
            className="flex h-12 flex-1 items-center justify-center gap-1.5 rounded-xl bg-[#1A2234] px-3 text-sm font-semibold text-[#F8FAFC] transition hover:bg-[#232e46]"
          >
            <Accessibility className="h-4 w-4" />
            <span>Accessibilité</span>
          </button>
          {showOverlayBtn && (
            <button
              type="button"
              onClick={onOpenOverlaySettings}
              className="flex h-12 flex-1 items-center justify-center gap-1.5 rounded-xl bg-[#1A2234] px-3 text-sm font-semibold text-[#F8FAFC] transition hover:bg-[#232e46]"
            >
              <Layers className="h-4 w-4" />
              <span>Superposition</span>
            </button>
          )}
        </div>
      </TutorialSectionCard>

      <TutorialSectionCard
        icon={Hand}
        accent="#38BDF8"
        title="2. Navigation 3 boutons & Instagram Lite"
        steps={[
          '• Activez la « Navigation à 3 boutons » (◁ Retour • ○ Accueil • ▢ Récents) dans Paramètres → Système → Gestes / Mode de navigation.',
          '• PR BOT laisse toujours le navigateur gérer l’ouverture : si Brave/Chrome redirige vers Instagram Lite, PR BOT y clique « Suivre » puis revient par Récents (▢) vers votre navigateur.',
          '• Pour un mode 100% Web (sans appli IG), désactivez « Ouvrir les liens compatibles » dans les infos d’Instagram et les liens externes dans Brave : PR BOT restera dans le navigateur.',
        ]}
      >
        <button
          type="button"
          onClick={onOpenSystemSettings}
          className="flex h-12 w-full items-center justify-center gap-1.5 rounded-xl bg-[#1A2234] px-3 text-sm font-semibold text-[#F8FAFC] transition hover:bg-[#232e46]"
        >
          <Settings className="h-4 w-4" />
          <span>Ouvrir les paramètres système</span>
        </button>
      </TutorialSectionCard>

      <TutorialSectionCard
        icon={PlayCircle}
        accent="#22C55E"
        title="3. Comment lancer une session"
        steps={[
          '1) Connectez-vous à https://pr.social/tasks dans Brave ou Chrome et connectez votre compte Instagram / Instagram Lite.',
          '2) Dans l’onglet Contrôle, choisissez votre navigateur (Brave ou Chrome) et réglez la limite de boucle (50 tâches vérifiées par cycle).',
          '3) Note : les tâches « Toutes les places sont prises » sont sautées sans augmenter le compteur de boucle (1/50).',
          '4) Appuyez sur « Démarrer l’automatisation » (ou sur ▶ depuis le menu flottant).',
        ]}
      />

      <TutorialSectionCard
        icon={ShieldCheck}
        accent="#F59E0B"
        title="4. Compatibilité Android & Menu flottant OSD"
        steps={[
          `• Android 11 à 16 (détecté : ${
            state.isOcrSupportedOnDevice ? 'oui, votre appareil' : 'non'
          }) : Mode Complet avec OCR ML Kit, détection de couleur orange/bleu et arbre d'accessibilité.`,
          "• Android 7.1 à 10 : Mode Compatibilité avec lecture approfondie de l'arbre d'accessibilité et menu flottant automatique. Utilisez Instagram Lite + 3 boutons pour une stabilité optimale.",
          '• Menu flottant OSD : glissez-le où vous voulez, pliez (−/+), mettez en pause (▶/⏸), arrêtez (■) ou fermez-le avec (✕) sans couper le bot.',
          '• Sécurité compte : le Mode anti-détection humain ajoute de légères variations, et toute alerte « Réessayer plus tard » met le bot en pause immédiatement.',
        ]}
      />
    </div>
  );
}
