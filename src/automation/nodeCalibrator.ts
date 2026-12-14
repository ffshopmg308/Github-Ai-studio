import { AutomationConfig } from './config';
import { TaskEventStage } from './models';

export interface NodeBounds {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export function boundsWidth(b: NodeBounds): number {
  return Math.max(0, b.right - b.left);
}

export function boundsHeight(b: NodeBounds): number {
  return Math.max(0, b.bottom - b.top);
}

export function boundsCenterX(b: NodeBounds): number {
  return b.left + Math.trunc(boundsWidth(b) / 2);
}

export function boundsCenterY(b: NodeBounds): number {
  return b.top + Math.trunc(boundsHeight(b) / 2);
}

export function isBoundsValid(b: NodeBounds): boolean {
  return boundsWidth(b) > 0 && boundsHeight(b) > 0;
}

export interface UiNodeSnapshot {
  id: number;
  parentId: number | null;
  viewIdResourceName: string | null;
  className: string | null;
  text: string | null;
  contentDescription: string | null;
  bounds: NodeBounds;
  isClickable: boolean;
  isVisibleToUser: boolean;
  isEnabled: boolean;
  depth: number;
}

export type ScreenDecision =
  | { type: 'NavigateToTasksUrl'; urlBarNode: UiNodeSnapshot | null }
  | { type: 'TapSubscriptionTask'; node: UiNodeSnapshot; tapX: number; tapY: number }
  | { type: 'TapResumeActiveTask'; node: UiNodeSnapshot; tapX: number; tapY: number }
  | {
      type: 'TapStartTask';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      targetHandle: string | null;
      rewardUsd: number | null;
    }
  | {
      type: 'TapProfileLink';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      targetHandle: string | null;
      rewardUsd: number | null;
    }
  | {
      type: 'TapOpenInInstagramPrompt';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      promptLabel: string;
    }
  | {
      type: 'TapFollowButton';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      confidence: number;
    }
  | { type: 'FollowVerified'; matchedLabel: string }
  | {
      type: 'TapRecentsBrowserCard';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      browserName: string;
    }
  | {
      type: 'TapVerifySubscription';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      isTooFastRetry: boolean;
    }
  | {
      type: 'WaitAndTapNextTask';
      node: UiNodeSnapshot;
      tapX: number;
      tapY: number;
      isConfirmedVerification: boolean;
    }
  | { type: 'TapNextTaskImmediate'; node: UiNodeSnapshot; tapX: number; tapY: number }
  | { type: 'TapKeepTask'; node: UiNodeSnapshot; tapX: number; tapY: number }
  | {
      type: 'DismissWrongTaskModal';
      node: UiNodeSnapshot | null;
      tapX: number;
      tapY: number;
      detectedLabel: string;
    }
  | { type: 'AlertInstagramBlockedOrLogin'; reason: string }
  | { type: 'WaitingForScreen'; reason: string };

const NON_INSTAGRAM_PLATFORM_KEYWORDS = [
  'tiktok',
  'tik tok',
  'youtube',
  'telegram',
  'facebook',
  'twitter',
  'x.com',
  'threads',
  'snapchat',
  'twitch',
  'discord',
  'linkedin',
  'reddit',
  'pinterest',
  'spotify',
  'kick',
];

const NON_FOLLOW_TASK_KEYWORDS = [
  "j'aime sur",
  'j’aime sur',
  'aimer sur',
  'liker ',
  'commentaire sur',
  'commenter ',
  'partage sur',
  'partager ',
  'repost sur',
  'vues sur',
  'regarder ',
];

const TRAILING_CHEVRON_REGEX = /[\s]*[v⌄▾▼^>✓✔·•~]+$/;

const FOLLOWED_BUTTON_TOKENS = new Set([
  'abonné',
  'abonne',
  'abonnée',
  'abonnee',
  'abonné(e)',
  'abonne(e)',
  'abonné (e)',
  'abonne (e)',
  'suivi(e)',
  'suivi (e)',
  'suivie(e)',
  'suivie',
  'suivi',
  'followed',
  'following',
  'demandé',
  'demande',
  'demandé(e)',
  'demande(e)',
  'requested',
]);

const NON_HANDLE_UI_TOKENS = new Set([
  'instagram',
  'accueil',
  'home',
  'explorer',
  'explore',
  'reels',
  'messages',
  'message',
  'notifications',
  'notification',
  'rechercher',
  'search',
  'profil',
  'profile',
  'suivre',
  'follow',
  "s'abonner",
  'suivi',
  'suivie',
  'suivis',
  'abonne',
  'abonné',
  'abonnes',
  'abonnés',
  'abonnement',
  'abonnements',
  'publications',
  'publication',
  'posts',
  'post',
  'followers',
  'following',
  'contacter',
  'partager',
  'options',
  'menu',
  'retour',
  'back',
  'fermer',
  'close',
  'modifier',
  'annuler',
  'suivant',
  'precedent',
  'précédent',
  'envoyer',
  'appeler',
  'email',
  'itineraire',
  'itinéraire',
  'reserver',
  'réserver',
  'boutique',
  'shop',
  'story',
  'stories',
  'note',
  'notes',
  'live',
  'direct',
  'activite',
  'activité',
  'verifie',
  'vérifié',
  'verified',
  'officiel',
  'official',
  'suggestions',
  'voir',
  'tout',
  'plus',
  'charger',
  'chargement',
]);

const START_COUNTDOWN_REGEX =
  /\b(?:dans|in)\s*\d+\s*s?\b|\bcommencer\s+dans\b|\(\s*\d+\s*s?\s*\)|\b\d+\s*s\b/;
const INLINE_AT_HANDLE_REGEX = /(?:^|\s)(@[a-zA-Z0-9._]{2,35})(?:\s|$)/;
const REWARD_REGEX = /(?:\$\s*([0-9]+(?:[.,][0-9]{1,5})?)|([0-9]+(?:[.,][0-9]{1,5})?)\s*\$)/;
const DECIMAL_REWARD_NO_DOLLAR_REGEX = /(?:^|\s|[sS])([0-9]+[.,][0-9]{3,5})(?:\s|$)/;

function normalize(raw: string | null | undefined): string {
  if (!raw || raw.trim().length === 0) return '';
  return raw
    .replace(/\u00A0/g, ' ')
    .replace(/\u202F/g, ' ')
    .replace(/\u200B/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .toLowerCase();
}

function normalizedText(node: UiNodeSnapshot): string {
  return normalize(node.text);
}

function normalizedDesc(node: UiNodeSnapshot): string {
  return normalize(node.contentDescription);
}

function normalizedLabel(node: UiNodeSnapshot): string {
  const t = normalizedText(node);
  const d = normalizedDesc(node);
  if (t.length > 0 && d.length > 0 && t !== d) return `${t} ${d}`;
  return t.length > 0 ? t : d;
}

function isLetter(ch: string): boolean {
  return /[a-zA-ZÀ-ÿ]/.test(ch);
}

export const NodeCalibrator = {
  normalize,

  containsNonInstagramTaskKeyword(normalized: string): boolean {
    if (!normalized) return false;
    if (NON_INSTAGRAM_PLATFORM_KEYWORDS.some((kw) => normalized.includes(kw))) return true;
    if (NON_FOLLOW_TASK_KEYWORDS.some((kw) => normalized.includes(kw))) return true;
    const subPrefix = 'abonnement sur ';
    const idx = normalized.indexOf(subPrefix);
    if (idx >= 0) {
      const after = normalized.slice(idx + subPrefix.length).trim();
      if (after.length > 0 && !after.startsWith('instagram')) {
        return true;
      }
    }
    return false;
  },

  isFollowedButtonLabel(normalized: string): boolean {
    if (!normalized || normalized.length > 20) return false;
    const cleaned = normalized.replace(TRAILING_CHEVRON_REGEX, '').trim();
    return FOLLOWED_BUTTON_TOKENS.has(cleaned);
  },

  isVerifyActionLabel(normalized: string): boolean {
    if (!normalized) return false;
    return (
      normalized.includes('vérifier mon abonnement') ||
      normalized.includes('verifier mon abonnement') ||
      normalized === 'revérifier' ||
      normalized === 'reverifier' ||
      normalized.startsWith('revérifier ') ||
      normalized.startsWith('reverifier ') ||
      normalized.includes('verify again') ||
      normalized.includes('vérifier de nouveau') ||
      normalized.includes('verifier de nouveau')
    );
  },

  isStartCountdownLabel(label: string): boolean {
    if (!label) return false;
    return label.includes('commencer') && START_COUNTDOWN_REGEX.test(label);
  },

  isStartActionLabel(label: string): boolean {
    if (
      !label ||
      this.isStartCountdownLabel(label) ||
      label.includes('commencée') ||
      label.includes('commencee') ||
      label.includes('avant de commencer')
    ) {
      return false;
    }
    return (
      label === 'commencer' ||
      (label.startsWith('commencer') && label.length > 9 && !isLetter(label[9]))
    );
  },

  looksLikeInstagramUrlText(rawNormalized: string): boolean {
    if (!rawNormalized) return false;
    if (
      rawNormalized.includes('abonnement sur instagram') ||
      rawNormalized.includes('ouvrir dans instagram') ||
      rawNormalized.includes('utiliser instagram lite') ||
      rawNormalized.includes('pr.social')
    ) {
      return false;
    }
    return (
      rawNormalized.includes('instagram.com') ||
      rawNormalized.includes('www.instagram') ||
      rawNormalized.includes('instagram.c') ||
      rawNormalized.includes('l.instagram') ||
      rawNormalized.includes('instagr.am') ||
      rawNormalized.includes('ig.me/')
    );
  },

  calibratedProfileLinkTapX(linkNode: UiNodeSnapshot, screenWidth: number): number {
    const leftThird = linkNode.bounds.left + Math.trunc(boundsWidth(linkNode.bounds) * 0.35);
    const maxSafeX = Math.trunc(screenWidth * 0.68);
    const minSafeX = Math.trunc(screenWidth * 0.1);
    return Math.max(minSafeX, Math.min(boundsCenterX(linkNode.bounds), leftThird, maxSafeX));
  },

  hasTooFastWarningMarkers(nodes: UiNodeSnapshot[]): boolean {
    return nodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('un peu trop vite') ||
        l.includes('trop vite') ||
        l.includes('veuillez patienter quelques secondes') ||
        l.includes('puis vérifiez de nouveau') ||
        l.includes('puis verifiez de nouveau') ||
        l.includes('a little too fast') ||
        l.includes('please wait a few seconds') ||
        l === 'revérifier' ||
        l === 'reverifier'
      );
    });
  },

  hasPrSocialModalMarkers(nodes: UiNodeSnapshot[]): boolean {
    return nodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('confirmez votre abonnement') ||
        l.includes('vérifier mon abonnement') ||
        l.includes('verifier mon abonnement') ||
        l === 'revérifier' ||
        l === 'reverifier' ||
        l.includes('un peu trop vite') ||
        l.includes('annuler la tâche') ||
        l.includes('annuler la tache') ||
        l.includes('garder la tâche') ||
        l.includes('garder la tache') ||
        l.includes('le lien ne fonctionne pas') ||
        l.includes('tâche suivante') ||
        l.includes('tache suivante') ||
        l.includes('toutes les places sont prises') ||
        l.includes('le lien apparaît une fois') ||
        l.includes('le lien apparait une fois') ||
        l.includes('places restantes') ||
        l.includes('en vérification') ||
        l.includes('en verification') ||
        this.isStartCountdownLabel(l) ||
        this.isStartActionLabel(l)
      );
    });
  },

  hasCancelConfirmationMarkers(nodes: UiNodeSnapshot[]): boolean {
    return nodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('garder la tâche') ||
        l.includes('garder la tache') ||
        l.includes('voulez-vous vraiment annuler') ||
        l.includes('annuler cette tâche') ||
        l.includes('annuler cette tache') ||
        l.includes('keep task')
      );
    });
  },

  hasActiveStep4Markers(nodes: UiNodeSnapshot[]): boolean {
    return nodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('annuler la tâche') ||
        l.includes('annuler la tache') ||
        l.includes('le lien ne fonctionne pas') ||
        l === 'en cours'
      );
    });
  },

  hasTaskFailedOrUnavailableMarkers(nodes: UiNodeSnapshot[]): boolean {
    return nodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('toutes les places sont prises') ||
        l.includes("quelqu'un vient de prendre la dernière place") ||
        l.includes('quelqu’un vient de prendre la dernière place') ||
        l.includes('plus de places') ||
        l.includes('no spots left') ||
        l.includes('vérification échouée') ||
        l.includes('verification echouee') ||
        l.includes('vérification a échoué') ||
        l.includes('verification a echoue') ||
        l.includes('échec de la vérification') ||
        l.includes('echec de la verification') ||
        l.includes('verification failed') ||
        l.includes('abonnement non trouvé') ||
        l.includes('abonnement non trouve') ||
        l.includes('abonnement introuvable') ||
        l.includes('abonnement non détecté') ||
        l.includes('abonnement non detecte') ||
        l.includes("vous n'êtes pas abonné") ||
        l.includes('vous n’êtes pas abonné') ||
        l.includes("vous n'etes pas abonne") ||
        l.includes('impossible de vérifier') ||
        l.includes('impossible de verifier') ||
        l.includes('tâche expirée') ||
        l.includes('tache expiree') ||
        l.includes('tâche annulée') ||
        l.includes('tache annulee') ||
        l.includes('task expired')
      );
    });
  },

  hasVerificationSubmittedMarkers(nodes: UiNodeSnapshot[]): boolean {
    if (this.hasTaskFailedOrUnavailableMarkers(nodes)) return false;
    return nodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('en vérification') ||
        l.includes('en verification') ||
        l.includes('la vérification prend généralement') ||
        l.includes('la verification prend generalement') ||
        l.includes('vérification en cours') ||
        l.includes('verification en cours') ||
        l.includes('vérification démarrée') ||
        l.includes('verification demarree') ||
        l.includes('vérification soumise') ||
        l.includes('verification soumise') ||
        l.includes('vérification réussie') ||
        l.includes('verification reussie') ||
        l.includes('vérification terminée') ||
        l.includes('verification terminee') ||
        l.includes('abonnement vérifié') ||
        l.includes('abonnement verifie') ||
        l.includes('abonnement confirmé') ||
        l.includes('abonnement confirme') ||
        l.includes('tâche vérifiée') ||
        l.includes('tache verifiee') ||
        l.includes('tâche terminée') ||
        l.includes('tache terminee') ||
        l.includes('tâche complétée') ||
        l.includes('tache completee') ||
        l.includes('récompense créditée') ||
        l.includes('recompense creditee') ||
        l.includes('récompense ajoutée') ||
        l.includes('recompense ajoutee') ||
        l.includes('ouvrir « mes tâches') ||
        l.includes('ouvrir mes tâches') ||
        l.includes('ouvrir mes taches') ||
        l.includes('verification usually takes')
      );
    });
  },

  hasNonInstagramTaskModal(
    nodes: UiNodeSnapshot[],
    screenHeight = 2400,
    screenWidth = 1080,
  ): string | null {
    if (!this.hasPrSocialModalMarkers(nodes)) return null;
    const headerMinTop = Math.trunc(screenHeight * 0.24);
    const headerMaxTop = Math.trunc(screenHeight * 0.52);
    const modalInstagramHeaderPresent = nodes.some((node) => {
      const l = normalizedLabel(node);
      return (
        node.bounds.top >= headerMinTop &&
        node.bounds.top <= headerMaxTop &&
        node.bounds.left < Math.trunc(screenWidth * 0.72) &&
        (l === 'abonnement sur instagram' || l.startsWith('abonnement sur instagram '))
      );
    });
    if (modalInstagramHeaderPresent) return null;

    const modalHeaderMatch = nodes.find((node) => {
      const l = normalizedLabel(node);
      return (
        node.bounds.top >= headerMinTop &&
        node.bounds.top <= headerMaxTop &&
        !l.startsWith('@') &&
        !l.includes('pr.social') &&
        !l.includes('autres réseaux') &&
        !l.includes('autres reseaux') &&
        this.containsNonInstagramTaskKeyword(l) &&
        (l.includes('abonnement sur') ||
          l.includes('sur instagram') ||
          NON_INSTAGRAM_PLATFORM_KEYWORDS.some((kw) => l.includes(kw)) ||
          NON_FOLLOW_TASK_KEYWORDS.some((kw) => l.includes(kw)))
      );
    });
    if (modalHeaderMatch) {
      return modalHeaderMatch.text?.trim().slice(0, 40) || 'Tâche non-Instagram';
    }
    const modalLinkWrong = nodes.some((node) => {
      const l = normalizedLabel(node);
      return (
        node.bounds.top >= Math.trunc(screenHeight * 0.34) &&
        node.bounds.top <= Math.trunc(screenHeight * 0.76) &&
        (l.includes('tiktok.com') || l.includes('youtube.com') || l.includes('youtu.be'))
      );
    });
    if (modalLinkWrong) return 'Lien non-Instagram';
    return null;
  },

  extractTargetHandle(nodes: UiNodeSnapshot[], screenHeight: number): string | null {
    const compteLabelNodes = nodes.filter((node) => {
      const l = normalizedLabel(node);
      return (
        (l === 'compte' || l === 'account' || l.startsWith('compte ')) &&
        node.bounds.top >= Math.trunc(screenHeight * 0.2) &&
        node.bounds.top <= Math.trunc(screenHeight * 0.6)
      );
    });

    const isUnderCompteColumn = (node: UiNodeSnapshot): boolean => {
      if (compteLabelNodes.length === 0) return false;
      return compteLabelNodes.some(
        (compte) =>
          node.bounds.top >= compte.bounds.top &&
          node.bounds.top <= compte.bounds.bottom + Math.trunc(screenHeight * 0.09) &&
          Math.abs(boundsCenterX(node.bounds) - boundsCenterX(compte.bounds)) <= 220,
      );
    };

    const minY = Math.trunc(screenHeight * 0.22);
    const maxY = Math.trunc(screenHeight * 0.58);

    for (const node of nodes) {
      if (node.bounds.top < minY || node.bounds.top > maxY || isUnderCompteColumn(node)) continue;
      const raw = node.text?.trim();
      if (!raw) continue;
      if (raw.startsWith('@') && raw.length >= 3 && raw.length <= 40 && !raw.includes(' ')) {
        return raw;
      }
      if (raw.includes('@')) {
        const m = INLINE_AT_HANDLE_REGEX.exec(raw);
        if (m && m[1]) return m[1];
      }
    }

    for (const node of nodes) {
      if (node.bounds.top < minY || node.bounds.top > maxY) continue;
      const raw = normalize(node.text ?? node.contentDescription);
      if (!raw.includes('instagram.com/')) continue;
      const slug = raw
        .split('instagram.com/')[1]
        .split('?')[0]
        .split('/')[0]
        .replace(/^@/, '')
        .trim();
      if (
        slug.length >= 2 &&
        !slug.includes('...') &&
        !slug.includes('…') &&
        !NON_HANDLE_UI_TOKENS.has(slug)
      ) {
        return `@${slug}`;
      }
    }
    return null;
  },

  extractRewardUsd(nodes: UiNodeSnapshot[], screenHeight: number): number | null {
    const rewardAnchorNodes = nodes.filter((node) => {
      const l = normalizedLabel(node);
      return (
        (l.includes('récompense') || l.includes('recompense') || l.includes('reward')) &&
        node.bounds.top >= Math.trunc(screenHeight * 0.25)
      );
    });

    let modalTopAnchor: number | null = null;
    for (const node of nodes) {
      const l = normalizedLabel(node);
      const matches =
        (l.includes('confirmez votre abonnement') ||
          l.includes('le lien apparaît une fois') ||
          l.includes('le lien apparait une fois') ||
          l.includes('places restantes') ||
          l.includes('récompense') ||
          l.includes('recompense') ||
          (l.startsWith('@') && !l.includes(' '))) &&
        node.bounds.top >= Math.trunc(screenHeight * 0.22) &&
        node.bounds.bottom <= Math.trunc(screenHeight * 0.78);
      if (matches && (modalTopAnchor === null || node.bounds.top < modalTopAnchor)) {
        modalTopAnchor = node.bounds.top;
      }
    }

    let modalBottomAnchor: number | null = null;
    for (const node of nodes) {
      const l = normalizedLabel(node);
      if (
        this.isStartActionLabel(l) ||
        this.isVerifyActionLabel(l) ||
        l.includes('annuler la tâche') ||
        l.includes('annuler la tache')
      ) {
        if (modalBottomAnchor === null || node.bounds.bottom > modalBottomAnchor) {
          modalBottomAnchor = node.bounds.bottom;
        }
      }
    }

    const minTop = Math.max(
      Math.trunc(screenHeight * 0.28),
      (modalTopAnchor ?? Math.trunc(screenHeight * 0.34)) - Math.trunc(screenHeight * 0.04),
    );
    const maxBottom =
      (modalBottomAnchor ?? Math.trunc(screenHeight * 0.94)) + Math.trunc(screenHeight * 0.02);

    let bestScore = -Infinity;
    let bestValue: number | null = null;

    for (const node of nodes) {
      if (node.bounds.top < minTop || node.bounds.top > maxBottom) continue;
      const raw = node.text ?? node.contentDescription;
      if (!raw) continue;
      const l = normalize(raw);
      if (
        l.includes('solde') ||
        l.includes('balance') ||
        l.includes('retrait') ||
        l.includes('withdraw') ||
        l.includes('minimum') ||
        l.includes('portefeuille') ||
        l.includes('wallet') ||
        l.includes('gagné') ||
        l.includes('gagne') ||
        l.includes('earned') ||
        l.includes('total') ||
        l.includes('historique')
      ) {
        continue;
      }

      const isOnStartBtn = this.isStartActionLabel(l) || l.includes('commencer');
      const sameNodeHasReward =
        l.includes('récompense') || l.includes('recompense') || l.includes('reward');
      const nearRewardAnchor = rewardAnchorNodes.some(
        (anchor) =>
          Math.abs(boundsCenterY(node.bounds) - boundsCenterY(anchor.bounds)) <=
            Math.trunc(screenHeight * 0.07) ||
          (node.bounds.top >= anchor.bounds.top &&
            node.bounds.top <= anchor.bounds.bottom + Math.trunc(screenHeight * 0.07)),
      );
      const isExplicitlyTagged = isOnStartBtn || sameNodeHasReward || nearRewardAnchor;

      const match =
        REWARD_REGEX.exec(raw) ??
        (isExplicitlyTagged ? DECIMAL_REWARD_NO_DOLLAR_REGEX.exec(raw) : null);
      if (!match) continue;
      const rawNum = match[1] || match[2] || '';
      if (!rawNum) continue;
      const numStr = rawNum.replace(',', '.');
      const value = Number.parseFloat(numStr);
      if (!Number.isFinite(value)) continue;
      const maxAllowed = isExplicitlyTagged ? 1.0 : 0.25;
      if (value < 0.0001 || value > maxAllowed) continue;

      let score = 0;
      if (isOnStartBtn) score += 1000;
      if (sameNodeHasReward) score += 700;
      if (nearRewardAnchor) score += 500;
      if (modalTopAnchor !== null && node.bounds.top >= modalTopAnchor) score += 200;
      if (node.bounds.top >= Math.trunc(screenHeight * 0.42)) score += 100;
      const fracDigits = numStr.includes('.') ? numStr.split('.')[1].length : 0;
      if (fracDigits >= 3) score += 80;
      if (l.includes('abonnement sur instagram')) score -= 300;

      if (score > bestScore) {
        bestScore = score;
        bestValue = value;
      }
    }

    return bestValue;
  },

  findPrimaryActionButton(
    nodes: UiNodeSnapshot[],
    screenWidth: number,
    screenHeight: number,
    requireEnabled: boolean,
    matcher: (label: string) => boolean,
  ): UiNodeSnapshot | null {
    const nodeMap = new Map<number, UiNodeSnapshot>(nodes.map((n) => [n.id, n]));
    const minLineHeight = Math.max(12, Math.trunc(screenHeight * 0.008));
    const minButtonHeight = Math.max(24, Math.trunc(screenHeight * 0.017));
    const maxButtonContainerHeight = Math.trunc(screenHeight * 0.095);

    const candidates: UiNodeSnapshot[] = [];
    for (const node of nodes) {
      const label = normalizedLabel(node);
      const isCompoundCancelWrapper =
        label.includes('ne fonctionne pas') ||
        (label.includes('annuler') &&
          (label.includes('vérifier') ||
            label.includes('verifier') ||
            label.includes('revérifier') ||
            label.includes('reverifier') ||
            label.includes('commencer') ||
            label.includes('garder')));
      if (
        (!requireEnabled || node.isEnabled) &&
        !isCompoundCancelWrapper &&
        matcher(label) &&
        node.bounds.top >= Math.trunc(screenHeight * 0.34) &&
        node.bounds.bottom <= Math.trunc(screenHeight * 0.992) &&
        boundsCenterY(node.bounds) <= Math.trunc(screenHeight * 0.985) &&
        boundsHeight(node.bounds) >= minLineHeight &&
        boundsHeight(node.bounds) <= maxButtonContainerHeight
      ) {
        let target = node;
        let parentId = node.parentId;
        let hops = 0;
        while (parentId !== null && hops < 3) {
          const parent = nodeMap.get(parentId);
          if (!parent) break;
          const pLabel = normalizedLabel(parent);
          const forbiddenParent =
            pLabel.includes('ne fonctionne pas') ||
            (pLabel.includes('annuler') &&
              (pLabel.includes('vérifier') ||
                pLabel.includes('verifier') ||
                pLabel.includes('revérifier') ||
                pLabel.includes('reverifier') ||
                pLabel.includes('commencer') ||
                pLabel.includes('garder')));
          if (
            !forbiddenParent &&
            parent.isClickable &&
            boundsWidth(parent.bounds) >= Math.trunc(screenWidth * 0.45) &&
            boundsHeight(parent.bounds) >= minButtonHeight &&
            boundsHeight(parent.bounds) <= maxButtonContainerHeight
          ) {
            target = parent;
            break;
          }
          parentId = parent.parentId;
          hops += 1;
        }
        if (!requireEnabled || target.isEnabled) {
          candidates.push(target);
        }
      }
    }

    if (candidates.length === 0) return null;
    return candidates.reduce((best, curr) => {
      const score = (c: UiNodeSnapshot) =>
        (c.isClickable ? 100 : 0) +
        (boundsWidth(c.bounds) >= Math.trunc(screenWidth * 0.45) ? 80 : 0) +
        Math.trunc((c.bounds.top * 100) / Math.max(1, screenHeight));
      return score(curr) > score(best) ? curr : best;
    });
  },

  findProfileLinkNode(
    nodes: UiNodeSnapshot[],
    screenWidth: number,
    screenHeight: number,
    urlBar: UiNodeSnapshot | null,
    verifyButton: UiNodeSnapshot | null,
    allowStructuralFallback = true,
  ): UiNodeSnapshot | null {
    const openProfileAnchor = nodes.find((n) => {
      const l = normalizedLabel(n);
      return l.includes('ouvrez le profil et suivez-le') || l.includes('open profile');
    });
    const openProfileAnchorBottom = openProfileAnchor?.bounds.bottom;
    const minHeight = Math.max(12, Math.trunc(screenHeight * 0.008));
    const minTop = Math.max(
      Math.trunc(screenHeight * 0.22),
      openProfileAnchorBottom !== undefined
        ? openProfileAnchorBottom - Math.trunc(screenHeight * 0.01)
        : 0,
    );
    const maxBottom = verifyButton ? verifyButton.bounds.top : Math.trunc(screenHeight * 0.84);

    const urlMatched = nodes
      .filter((node) => {
        if (urlBar && node.id === urlBar.id) return false;
        const vid = node.viewIdResourceName ?? '';
        if (
          vid.endsWith('url_bar') ||
          vid.endsWith('omnibox_text_input') ||
          vid.endsWith('location_bar')
        ) {
          return false;
        }
        const combined = normalizedLabel(node);
        return (
          this.looksLikeInstagramUrlText(combined) &&
          node.bounds.top >= minTop &&
          node.bounds.bottom <= maxBottom &&
          node.bounds.left < Math.trunc(screenWidth * 0.8) &&
          boundsHeight(node.bounds) >= minHeight
        );
      })
      .sort((a, b) => boundsWidth(a.bounds) - boundsWidth(b.bounds))[0];

    if (urlMatched) return urlMatched;
    if (!allowStructuralFallback || !verifyButton || openProfileAnchorBottom === undefined) {
      return null;
    }

    const hasActiveTaskContext = nodes.some((n) => {
      const l = normalizedLabel(n);
      return l.includes('le lien ne fonctionne pas') || l.includes('confirmez votre abonnement');
    });
    if (!hasActiveTaskContext) return null;

    const confirmTopBound =
      nodes.find((n) => normalizedLabel(n).includes('confirmez votre abonnement'))?.bounds.top ??
      verifyButton.bounds.top;

    return (
      nodes
        .filter(
          (node) =>
            node.isClickable &&
            node.bounds.top >= openProfileAnchorBottom &&
            node.bounds.bottom <=
              Math.min(confirmTopBound, verifyButton.bounds.top) - Math.trunc(screenHeight * 0.01) &&
            node.bounds.left < Math.trunc(screenWidth * 0.3) &&
            boundsWidth(node.bounds) >= Math.trunc(screenWidth * 0.45) &&
            boundsHeight(node.bounds) >= Math.trunc(screenHeight * 0.028) &&
            boundsHeight(node.bounds) <= Math.trunc(screenHeight * 0.11) &&
            !normalizedLabel(node).includes('annuler') &&
            !normalizedLabel(node).includes('vérifier'),
        )
        .sort((a, b) => a.bounds.top - b.bounds.top)[0] ?? null
    );
  },

  inspectActiveTaskBanner(
    nodes: UiNodeSnapshot[],
    screenHeight: number,
  ): { hasBanner: boolean; isNonInstagram: boolean; bannerBottom: number | null } {
    const bannerMinTop = Math.trunc(screenHeight * 0.06);
    const bannerMaxBottom = Math.trunc(screenHeight * 0.38);
    const bannerNode = nodes
      .filter((node) => {
        const l = normalizedLabel(node);
        return (
          (l.includes('tâche en cours') || l.includes('tache en cours')) &&
          node.bounds.top >= bannerMinTop &&
          node.bounds.top <= bannerMaxBottom
        );
      })
      .sort((a, b) => a.bounds.top - b.bounds.top)[0];

    if (!bannerNode) {
      return { hasBanner: false, isNonInstagram: false, bannerBottom: null };
    }

    const rowBandTop = Math.max(bannerMinTop, bannerNode.bounds.top - Math.trunc(screenHeight * 0.03));
    const rowBandBottom = Math.min(
      bannerMaxBottom,
      bannerNode.bounds.bottom + Math.trunc(screenHeight * 0.09),
    );
    const isNonInstagram = nodes.some((node) => {
      const l = normalizedLabel(node);
      return (
        node.bounds.top >= rowBandTop &&
        node.bounds.top <= rowBandBottom &&
        this.containsNonInstagramTaskKeyword(l)
      );
    });
    return { hasBanner: true, isNonInstagram, bannerBottom: rowBandBottom };
  },

  findResumeActiveTaskButton(
    nodes: UiNodeSnapshot[],
    screenWidth: number,
    screenHeight: number,
  ): UiNodeSnapshot | null {
    const banner = this.inspectActiveTaskBanner(nodes, screenHeight);
    if (!banner.hasBanner || banner.isNonInstagram) return null;
    const bannerMinTop = Math.trunc(screenHeight * 0.06);
    const bannerMaxBottom = banner.bannerBottom ?? Math.trunc(screenHeight * 0.38);

    const matches = nodes.filter((node) => {
      const l = normalizedLabel(node);
      const isContinue =
        l === 'continuer' ||
        l === 'continue' ||
        l.startsWith('continuer ') ||
        l.startsWith('continue ') ||
        (l.startsWith('continu') && l.length <= 11);
      return (
        isContinue &&
        node.bounds.top >= bannerMinTop &&
        node.bounds.top <= bannerMaxBottom &&
        node.bounds.left >= Math.trunc(screenWidth * 0.45) &&
        boundsHeight(node.bounds) >= Math.max(12, Math.trunc(screenHeight * 0.01))
      );
    });
    return matches.sort((a, b) => (b.isClickable ? 100 : 10) - (a.isClickable ? 100 : 10))[0] ?? null;
  },

  findTopSubscriptionTaskNode(
    nodes: UiNodeSnapshot[],
    screenHeight: number,
    activeBannerBottom: number | null = null,
  ): UiNodeSnapshot | null {
    const minHeight = Math.max(12, Math.trunc(screenHeight * 0.008));
    const maxHeight = Math.trunc(screenHeight * 0.2);
    const minRowTop = Math.max(Math.trunc(screenHeight * 0.14), activeBannerBottom ?? 0);
    const bottomNavTop = nodes
      .filter((node) => {
        const l = normalizedLabel(node);
        return (
          node.bounds.top >= Math.trunc(screenHeight * 0.72) &&
          (l === 'accueil' || l === 'mes tâches' || l === 'mes taches' || l === 'portefeuille')
        );
      })
      .map((n) => n.bounds.top)
      .sort((a, b) => a - b)[0];
    const maxRowBottom = Math.min(
      Math.trunc(screenHeight * 0.85),
      bottomNavTop !== undefined
        ? bottomNavTop - Math.trunc(screenHeight * 0.012)
        : Math.trunc(screenHeight * 0.85),
    );

    return (
      nodes
        .filter((node) => {
          const label = normalizedLabel(node);
          const isExactIgFollow =
            (label === 'abonnement sur instagram' ||
              label.startsWith('abonnement sur instagram ')) &&
            !this.containsNonInstagramTaskKeyword(label) &&
            !label.includes('tâche en cours') &&
            !label.includes('tache en cours') &&
            !label.includes('· @') &&
            !label.includes('tâches') &&
            !label.includes('taches') &&
            !label.includes('type') &&
            !label.includes('tri');
          return (
            isExactIgFollow &&
            node.bounds.top >= minRowTop &&
            node.bounds.bottom <= maxRowBottom &&
            boundsHeight(node.bounds) >= minHeight &&
            boundsHeight(node.bounds) <= maxHeight
          );
        })
        .sort((a, b) => a.bounds.top - b.bounds.top)[0] ?? null
    );
  },

  findModalCloseButton(
    nodes: UiNodeSnapshot[],
    screenWidth: number,
    screenHeight: number,
  ): UiNodeSnapshot | null {
    const maxBtnSize = Math.trunc(screenWidth * 0.16);
    const matches = nodes.filter((node) => {
      const l = normalizedLabel(node);
      const isCloseLabel =
        l === '×' || l === '✕' || l === 'x' || l === 'fermer' || l === 'close';
      const isTopRightSquareButton =
        node.isClickable &&
        node.bounds.left >= Math.trunc(screenWidth * 0.76) &&
        node.bounds.top >= Math.trunc(screenHeight * 0.22) &&
        node.bounds.top <= Math.trunc(screenHeight * 0.56) &&
        boundsWidth(node.bounds) <= maxBtnSize &&
        boundsHeight(node.bounds) <= maxBtnSize;
      return (
        (isCloseLabel &&
          node.bounds.top >= Math.trunc(screenHeight * 0.22) &&
          node.bounds.top <= Math.trunc(screenHeight * 0.58) &&
          node.bounds.left >= Math.trunc(screenWidth * 0.7)) ||
        isTopRightSquareButton
      );
    });
    return matches[0] ?? null;
  },

  analyzeInstagramProfile(
    nodes: UiNodeSnapshot[],
    screenWidth: number,
    screenHeight: number,
  ): ScreenDecision {
    const followCandidates = nodes.filter((node) => {
      const t = normalizedText(node).replace(TRAILING_CHEVRON_REGEX, '').trim();
      const d = normalizedDesc(node).replace(TRAILING_CHEVRON_REGEX, '').trim();
      const isFollowText =
        t === 'suivre' ||
        t === 'follow' ||
        t === "s'abonner" ||
        t === 's’abonner' ||
        d === 'suivre' ||
        d === 'follow' ||
        d === "s'abonner" ||
        d === 's’abonner';
      return (
        isFollowText &&
        node.bounds.top >= Math.trunc(screenHeight * 0.17) &&
        node.bounds.bottom <= Math.trunc(screenHeight * 0.74) &&
        node.bounds.left < Math.trunc(screenWidth * 0.64)
      );
    });

    const followedCandidates = nodes.filter((node) => {
      const t = normalizedText(node);
      const d = normalizedDesc(node);
      return (
        (this.isFollowedButtonLabel(t) || this.isFollowedButtonLabel(d)) &&
        node.bounds.top >= Math.trunc(screenHeight * 0.17) &&
        node.bounds.bottom <= Math.trunc(screenHeight * 0.74) &&
        node.bounds.left < Math.trunc(screenWidth * 0.64)
      );
    });

    if (followedCandidates.length > 0 && followCandidates.length === 0) {
      const bestFollowed = followedCandidates[0];
      return {
        type: 'FollowVerified',
        matchedLabel: bestFollowed.text ?? bestFollowed.contentDescription ?? 'Abonné',
      };
    }

    if (followCandidates.length > 0) {
      const bestFollow = followCandidates[0];
      return {
        type: 'TapFollowButton',
        node: bestFollow,
        tapX: boundsCenterX(bestFollow.bounds),
        tapY: boundsCenterY(bestFollow.bounds),
        confidence: 350,
      };
    }

    const allText = nodes.map((n) => normalizedLabel(n)).join(' ');
    if (allText.includes('action bloquée') || allText.includes('réessayer plus tard')) {
      return {
        type: 'AlertInstagramBlockedOrLogin',
        reason: 'Limite Instagram détectée (« Réessayer plus tard ») — pause de sécurité.',
      };
    }

    return {
      type: 'WaitingForScreen',
      reason: 'Bouton « Suivre » du profil non encore visible…',
    };
  },

  analyzeScreen(params: {
    packageName: string;
    nodes: UiNodeSnapshot[];
    screenWidth: number;
    screenHeight: number;
    hasFollowedCurrentTask: boolean;
    preferInstagramLite?: boolean;
    expectedStage?: TaskEventStage | null;
  }): ScreenDecision {
    const {
      packageName,
      nodes,
      screenWidth,
      screenHeight,
      hasFollowedCurrentTask,
      expectedStage = null,
    } = params;

    const visibleNodes = nodes.filter(
      (n) =>
        n.isVisibleToUser &&
        isBoundsValid(n.bounds) &&
        n.bounds.right > 0 &&
        n.bounds.bottom > 0 &&
        n.bounds.left < screenWidth &&
        n.bounds.top < screenHeight,
    );

    if (visibleNodes.length === 0) {
      return { type: 'WaitingForScreen', reason: 'Fenêtre vide, attente du rendu…' };
    }

    const isInstagramApp = AutomationConfig.INSTAGRAM_PACKAGES.has(packageName);
    const hasPrModal = this.hasPrSocialModalMarkers(visibleNodes);

    if (
      (expectedStage === null ||
        expectedStage === TaskEventStage.OPEN_PROFILE_LINK ||
        expectedStage === TaskEventStage.FOLLOW_PROFILE) &&
      isInstagramApp &&
      !hasPrModal
    ) {
      return this.analyzeInstagramProfile(visibleNodes, screenWidth, screenHeight);
    }

    const urlBar =
      visibleNodes.find((n) => {
        const id = n.viewIdResourceName ?? '';
        return (
          (id.endsWith('url_bar') ||
            id.endsWith('omnibox_text_input') ||
            id.endsWith('location_bar')) &&
          (n.bounds.top < Math.trunc(screenHeight * 0.22) ||
            n.bounds.bottom > Math.trunc(screenHeight * 0.85))
        );
      }) ?? null;

    const urlText = urlBar ? normalizedText(urlBar) : '';
    const hasPrSocialContent =
      hasPrModal ||
      visibleNodes.some((n) => {
        const l = normalizedLabel(n);
        return (
          l.includes('abonnement sur instagram') ||
          l.includes('ouvrez le profil et suivez-le') ||
          l.includes('pr.social') ||
          l.includes('.social/tasks')
        );
      });

    if (urlText.length > 0 && !urlText.includes('pr.social') && !hasPrSocialContent) {
      return { type: 'NavigateToTasksUrl', urlBarNode: urlBar };
    }

    const targetHandle = this.extractTargetHandle(visibleNodes, screenHeight);
    const rewardUsd = this.extractRewardUsd(visibleNodes, screenHeight);

    if (this.hasCancelConfirmationMarkers(visibleNodes)) {
      const keepButton = this.findPrimaryActionButton(
        visibleNodes,
        screenWidth,
        screenHeight,
        false,
        (label) =>
          label.includes('garder la tâche') ||
          label.includes('garder la tache') ||
          label.includes('keep task'),
      );
      if (keepButton) {
        return {
          type: 'TapKeepTask',
          node: keepButton,
          tapX: boundsCenterX(keepButton.bounds),
          tapY: boundsCenterY(keepButton.bounds),
        };
      }
    }

    const wrongTaskLabel = this.hasNonInstagramTaskModal(visibleNodes, screenHeight, screenWidth);
    if (wrongTaskLabel) {
      const closeBtn = this.findModalCloseButton(visibleNodes, screenWidth, screenHeight);
      return {
        type: 'DismissWrongTaskModal',
        node: closeBtn,
        tapX: closeBtn ? boundsCenterX(closeBtn.bounds) : Math.trunc(screenWidth * 0.9),
        tapY: closeBtn ? boundsCenterY(closeBtn.bounds) : Math.trunc(screenHeight * 0.36),
        detectedLabel: wrongTaskLabel,
      };
    }

    const hasNoSpotsOrFailed = this.hasTaskFailedOrUnavailableMarkers(visibleNodes);
    const nextTaskButton = this.findPrimaryActionButton(
      visibleNodes,
      screenWidth,
      screenHeight,
      false,
      (label) => label.includes('tâche suivante') || label.includes('tache suivante'),
    );

    if (hasNoSpotsOrFailed && nextTaskButton) {
      return {
        type: 'TapNextTaskImmediate',
        node: nextTaskButton,
        tapX: boundsCenterX(nextTaskButton.bounds),
        tapY: boundsCenterY(nextTaskButton.bounds),
      };
    }

    const tooFastDetected = this.hasTooFastWarningMarkers(visibleNodes);
    const verifyButton = this.findPrimaryActionButton(
      visibleNodes,
      screenWidth,
      screenHeight,
      true,
      (label) => this.isVerifyActionLabel(label),
    );
    const disabledVerifyButton = this.findPrimaryActionButton(
      visibleNodes,
      screenWidth,
      screenHeight,
      false,
      (label) => this.isVerifyActionLabel(label),
    );
    const isVerificationSubmitted =
      !tooFastDetected && this.hasVerificationSubmittedMarkers(visibleNodes);

    const hasExplicitStep3Markers = visibleNodes.some((n) => {
      const l = normalizedLabel(n);
      return (
        l.includes('le lien apparaît une fois') ||
        l.includes('le lien apparait une fois') ||
        l.includes('places restantes')
      );
    });

    const step4LinkCandidate = this.findProfileLinkNode(
      visibleNodes,
      screenWidth,
      screenHeight,
      urlBar,
      verifyButton ?? disabledVerifyButton,
      !hasExplicitStep3Markers,
    );

    const countdownStartButton = this.findPrimaryActionButton(
      visibleNodes,
      screenWidth,
      screenHeight,
      false,
      (label) => this.isStartCountdownLabel(label),
    );
    const startButton = this.findPrimaryActionButton(
      visibleNodes,
      screenWidth,
      screenHeight,
      true,
      (label) => this.isStartActionLabel(label),
    );

    if ((isVerificationSubmitted || (!verifyButton && !disabledVerifyButton)) && nextTaskButton) {
      return {
        type: 'WaitAndTapNextTask',
        node: nextTaskButton,
        tapX: boundsCenterX(nextTaskButton.bounds),
        tapY: boundsCenterY(nextTaskButton.bounds),
        isConfirmedVerification: isVerificationSubmitted,
      };
    }

    const isStep4Active =
      verifyButton !== null ||
      disabledVerifyButton !== null ||
      this.hasActiveStep4Markers(visibleNodes) ||
      (step4LinkCandidate !== null && !hasExplicitStep3Markers);

    if (isStep4Active) {
      if (!hasFollowedCurrentTask) {
        if (step4LinkCandidate) {
          return {
            type: 'TapProfileLink',
            node: step4LinkCandidate,
            tapX: this.calibratedProfileLinkTapX(step4LinkCandidate, screenWidth),
            tapY: boundsCenterY(step4LinkCandidate.bounds),
            targetHandle,
            rewardUsd,
          };
        }
        return { type: 'WaitingForScreen', reason: 'Attente du lien profil Instagram…' };
      }
      if (verifyButton) {
        return {
          type: 'TapVerifySubscription',
          node: verifyButton,
          tapX: boundsCenterX(verifyButton.bounds),
          tapY: boundsCenterY(verifyButton.bounds),
          isTooFastRetry:
            tooFastDetected ||
            normalizedLabel(verifyButton).includes('revérifier') ||
            normalizedLabel(verifyButton).includes('reverifier'),
        };
      }
      if (disabledVerifyButton) {
        return {
          type: 'WaitingForScreen',
          reason: '« Vérifier » gris — vérification en cours…',
        };
      }
    }

    if (countdownStartButton) {
      return {
        type: 'WaitingForScreen',
        reason: 'Attente du compte à rebours (« Commencer dans… »)',
      };
    }

    if (startButton) {
      return {
        type: 'TapStartTask',
        node: startButton,
        tapX: boundsCenterX(startButton.bounds),
        tapY: boundsCenterY(startButton.bounds),
        targetHandle,
        rewardUsd,
      };
    }

    if (!hasPrModal) {
      const activeBanner = this.inspectActiveTaskBanner(visibleNodes, screenHeight);
      if (activeBanner.hasBanner && !activeBanner.isNonInstagram) {
        const resumeBtn = this.findResumeActiveTaskButton(visibleNodes, screenWidth, screenHeight);
        if (resumeBtn) {
          return {
            type: 'TapResumeActiveTask',
            node: resumeBtn,
            tapX: boundsCenterX(resumeBtn.bounds),
            tapY: boundsCenterY(resumeBtn.bounds),
          };
        }
      }
      const taskRow = this.findTopSubscriptionTaskNode(
        visibleNodes,
        screenHeight,
        activeBanner.bannerBottom,
      );
      if (taskRow) {
        return {
          type: 'TapSubscriptionTask',
          node: taskRow,
          tapX: boundsCenterX(taskRow.bounds),
          tapY: boundsCenterY(taskRow.bounds),
        };
      }
    }

    if (!hasPrSocialContent) {
      return { type: 'NavigateToTasksUrl', urlBarNode: urlBar };
    }

    return { type: 'WaitingForScreen', reason: 'Chargement de pr.social/tasks…' };
  },
};
