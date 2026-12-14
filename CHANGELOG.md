# Historique des versions — PR BOT

## v0.1.4bfr (Release FR Autonome)
- **Fin du rechargement / recollage en boucle de `pr.social/tasks`** :
  - Correction de la détection navigateur (chargement WebView, barre d'adresse masquée au défilement, mode OCR seul) pour ne plus relancer l'URL à tort, et réutilisation d'un onglet unique via `EXTRA_APPLICATION_ID`.
  - Gestion du délai OS des captures d'écran sous Android 11–13 (fin des faux « Fenêtre perdue »), exploration DOM Chromium élargie, retour Instagram via onglet web pris en charge, et dégagement auto de l'OSD hors du bandeau « Continuer ».
- **Suppression définitive de la boucle infinie sur Instagram** :
  - Correction de la détection des boutons bleus `#4A5DF9` / `#3897F0` (« S'abonner » / « Suivre ») qui se coupait sur le texte blanc centré, et tolérance aux comptes renommés entre PR Social et Instagram (1 réouverture max si ancien profil, puis clic immédiat sur « Suivre »).
  - Exclusion stricte des indicateurs de barre d'état (`LTE`, `VoLTE`, opérateurs) et du compte personnel `COMPTE` (`@handle`) lors de l'extraction de la cible, plus correspondance des pseudos tronqués (`...`) sous l'en-tête.
  - Prévention des faux positifs « Abonné » / « Demandé » dans la bio Instagram, des faux clics sur « Commencer » dans une bio sur navigateur, et du double-clic lors du lancement lent d'Instagram.
- **Autonomie complète sans surveillance** :
  - Protection anti-désabonnement (délai renforcé ≥ 3,2 s entre deux clics « Suivre » + annulation automatique de la modale « Se désabonner ? »).
  - Fermeture automatique des pop-ups Instagram (cookies, notifications, « Continuer sur le web », « Plus tard ») et prise en charge complète des sélecteurs système OEM (« Ouvrir dans Instagram » / « Cette fois seulement »).
  - Gestion des profils supprimés/indisponibles et des tâches bloquées via « Le lien ne fonctionne pas », récupération automatique si une autre appli ou le lanceur passe au premier plan, priorité stricte à la fenêtre active, et déplacement automatique du panneau OSD s'il recouvre un bouton.
  - Maintien fiable du minuteur de pause 35 min sous Android Doze (horloge système + WakeLock maintenu).

## v0.1.3 (Stable)
- Correctif critique sur le lien `www.instagram.com` et suppression de la vérification directe sans passage sur Instagram (plus de faux positifs « Suivi(e) » sur `pr.social/tasks`).
- Ajout du support **Instagram Lite** avec retour par **navigation 3 boutons / Applications récentes (`▢`)** vers Brave ou Chrome selon le choix utilisateur (repli automatique vers le navigateur si Instagram Lite est absent).
- Le compteur de boucle (`1/50`) compte désormais uniquement les tâches vérifiées (les « Places prises » ne comptent plus dans le cycle).
- Adaptation automatique selon la version Android (**Mode Complet 11+** vs **Mode Compatibilité 7.1–10** avec arbre d'accessibilité approfondi) et dimensions d'écran réelles proportionnelles sur tout téléphone.
- Protection renforcée contre les faux clics (bios, modales déjà ouvertes, clavier, zone du HUD).
- Ajout d'un onglet **Tutoriels** complet directement dans l'application.

## v0.1.2
- Ajout du bouton de fermeture **`✕`** sur le menu flottant OSD (réactivable depuis l'app), plus affichage en direct des **GAINS ($ USD)**, du **TAUX de réussite (%)** et des hits d'auto-calibration (`⚡`).
- Gestion sécurisée des pop-ups *« Ouvrir dans Instagram »* / *« Quitter Brave »* (sans jamais toucher *« Utiliser Instagram Lite »*) et mise en pause automatique sur alerte Instagram (*« Réessayer plus tard »*, *« Action bloquée »*, reconnexion).
- Mode **anti-détection humain** (micro-variations de délais et de clics) et **cache d'auto-calibration** par session.
- Suivi persistant des **gains estimés ($)** et du **taux de réussite (%)** sur le tableau de bord et le HUD.

## v0.1.1
- Ajout de la permission **« Superposer aux autres applis »** + carte d'activation directe sur le tableau de bord et double mode d'affichage (Superposition + Accessibilité) pour fiabiliser le HUD sur Android 11–16.
- Menu flottant style **MSI Afterburner (OSD)** repliable/déplaçable avec étape active (`[1/8]` → `[8/8]`), compteurs, cible `@compte` et journal temps réel (exclu automatiquement de l'OCR).

## v0.1.0
- Détection hybride (Arbre + OCR ML Kit + couleur) pour **Brave**, **Chrome** et l'app Instagram (boutons « Suivre » demi-largeur et pleine largeur, bios longues, statut « Suivi(e) ⌄ »), attente dédiée sur `instagram.com` et respect strict du navigateur choisi.

## v0.0.3 (Archive / Secours)
- Pouvait basculer vers Chrome malgré la sélection de Brave.
- Rebondissait parfois vers `pr.social/tasks` pendant le chargement du lien Instagram.
- Ratait parfois les boutons « Suivre » sur bio longue ou pleine largeur, ainsi que « Suivi(e) ⌄ », avec défilement involontaire sur la page.
- Overlay compact sans journal détaillé ni étape en cours.
