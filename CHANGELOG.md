# Historique des versions — PR BOT

## Prbot-pre1-bfvr-fusion (Release Unifiée Brave / Web & IG Lite)
- **Correction de l'inactivité sur Brave / `pr.social/tasks`** :
  - Rafraîchissement systématique de l'arbre d'accessibilité et des conteneurs `WebView` Chromium, plus analyse à deux niveaux des éléments WebView visibles à l'écran pour détecter et cliquer immédiatement les tâches *« Abonnement sur Instagram »* (avec promotion sur le conteneur cliquable et réessai rapide en < 2,5 s si la modale ne s'ouvre pas).
  - Suppression des faux « Fenêtre perdue » et rechargements intempestifs lorsque Brave est au premier plan, et pré-initialisation de l'OCR ML Kit dès le démarrage du service.
  - Exécution immédiate garantie même si « Démarrer » est appuyé avant la fin de liaison du service, fin du faux libellé `PAUSE` sur l'OSD actif, et élargissement du panneau OSD pour éviter le chevauchement `GAINS` / `VÉRIF.`.
- **Autonomie complète sans surveillance** :
  - Fin de la boucle infinie sur Instagram, protection anti-désabonnement, fermeture automatique des pop-ups/sélecteurs système, signalement auto des liens cassés, et maintien du minuteur de pause 35 min sous Doze.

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
