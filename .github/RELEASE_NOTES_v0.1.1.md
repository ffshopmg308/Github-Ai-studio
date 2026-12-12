## PR BOT v0.1.1

Version intermédiaire introduisant le correctif complet du menu flottant OSD et de la permission de superposition sur Android 11–16.

### Nouveautés & Améliorations
- **Correctif Menu flottant (HUD style MSI Afterburner / OSD)** :
  - Ajout de la permission dédiée **« Superposer aux autres applis »** (`SYSTEM_ALERT_WINDOW`) avec bouton d'activation directe depuis le tableau de bord.
  - Correction du contexte système (`Service` + `WindowContext`) pour afficher le HUD de façon fiable sur Android 11–16 en double mode (Superposition + Accessibilité).
  - Panneau déplaçable et repliable (`−` / `+`) avec boutons `▶`/`⏸` et `■` (Stop), compteurs et journal temps réel.
  - Zone du HUD automatiquement exclue des captures OCR.
- **Détection hybride (Accessibilité + OCR ML Kit + Couleur)** :
  - Gère les profils Instagram dans l'app Instagram et directement dans les onglets **Brave / Chrome** (demi-largeur, pleine largeur, bios longues, statut *« Suivi(e) ⌄ »*).
