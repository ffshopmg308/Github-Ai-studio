## PR BOT v0.1.2 (Version Stable)

Version recommandée intégrant le suivi des gains, le mode anti-détection humain, l'auto-calibration par session, la fermeture rapide du HUD et la protection contre les blocages Instagram.

### Nouveautés & Améliorations (v0.1.2)
- **Bouton de fermeture `✕` sur le menu flottant (OSD)** :
  - Permet de fermer complètement le panneau flottant sans arrêter l'automatisation (réactivable à tout moment depuis le tableau de bord ou au prochain démarrage).
  - Affichage en direct dans le HUD des **GAINS ($ USD)**, **VÉRIF.**, **BOUCLE (X/50)**, **TAUX (%)** et du compteur d'auto-calibration (`⚡`).
- **Pop-ups ciblés Instagram & Sécurité compte** :
  - Confirme automatiquement uniquement les pop-ups explicites d'ouverture Instagram (*« Ouvrir dans Instagram »*, *« Quitter Brave »*, *« Une seule fois »* / *« Ouvrir »*) — sans jamais toucher les bannières *« Utiliser Instagram Lite »*.
  - Détecte les alertes Instagram (*« Réessayer plus tard »*, *« Action bloquée »*, reconnexion requise) et met automatiquement en pause pour protéger le compte.
- **Mode anti-détection humain** :
  - Micro-variations aléatoires des délais entre actions et des coordonnées de clic, activable/désactivable depuis le tableau de bord.
- **Cache d'auto-calibration par session** :
  - Mémorise les positions confirmées des boutons pour accélérer les boucles suivantes tout en vérifiant le contexte de l'écran.
- **Suivi des gains & taux de réussite** :
  - Lecture automatique de la récompense en `$` sur chaque tâche validée, cumul persistant et taux de réussite affichés sur le tableau de bord et le HUD.

### Inclus depuis v0.1.1 & v0.1.0
- Permission dédiée **« Superposer aux autres applis »** (`SYSTEM_ALERT_WINDOW`) + double mode Superposition/Accessibilité sur Android 11–16.
- Détection hybride (Accessibilité + OCR ML Kit + couleur) pour **Brave**, **Chrome** et l'app **Instagram** (boutons *« Suivre »* demi-largeur, pleine largeur, bios longues, *« Suivi(e) ⌄ »*).
- Respect strict du navigateur sélectionné et attente sans rebond sur `instagram.com`.
