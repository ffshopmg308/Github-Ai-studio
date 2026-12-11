## PR BOT v0.1.1 (Version Stable)

Version recommandée pour l'automatisation complète sur `pr.social/tasks` avec **Brave** ou **Chrome** et le menu flottant temps réel.

### Nouveautés & Améliorations
- **Correctif Menu flottant (HUD style MSI Afterburner / OSD)** :
  - Ajout de la permission dédiée **« Superposer aux autres applis »** (`SYSTEM_ALERT_WINDOW`) avec bouton d'activation directe depuis le tableau de bord.
  - Correction du contexte système (`Service` + `WindowContext`) pour afficher le HUD de façon fiable sur Android 11–16 en double mode (Superposition + Accessibilité).
  - Panneau déplaçable et repliable (`−` / `+`) avec boutons `▶`/`⏸` et `■` (Stop), compteurs **Vérifiées**, **Boucle (X/50)**, **Places prises**, **Étape active (`[1/8]` → `[8/8]`)**, **Cible** et **4 derniers événements**.
  - Zone du HUD automatiquement exclue des captures OCR.
- **Détection hybride (Accessibilité + OCR ML Kit + Couleur)** :
  - Gère les profils Instagram dans l'app Instagram et directement dans les onglets **Brave / Chrome**.
  - Support complet des boutons « Suivre » **demi-largeur** (avec « Contacter » / « Message »), **pleine largeur** (sans « Contacter ») et des **bios longues**.
  - Détecte le passage à **« Suivi(e) ⌄ »** tout en ignorant les cartes « Suggestions pour vous ».
- **Navigation & retours corrigés** :
  - Respect strict du navigateur sélectionné (Brave ou Chrome).
  - Attente intelligente après le clic sur `www.instagram.com...` sans rebond prématuré ni défilement parasite sur Instagram.
