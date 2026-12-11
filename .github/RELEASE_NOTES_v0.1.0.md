## PR BOT v0.1.0 (Version Stable)

Version recommandée pour l'automatisation complète sur `pr.social/tasks` avec **Brave** ou **Chrome**.

### Nouveautés & Améliorations
- **Menu flottant style MSI Afterburner (OSD)** :
  - Demande et gestion directe de la permission **« Superposer aux autres applis »** + compatibilité native accessibilité.
  - Panneau déplaçable et repliable (`−` / `+`) avec boutons `▶`/`⏸` et `■` (Stop).
  - Affiche en direct : tâches **Vérifiées**, progression **Boucle (X/50)**, **Places prises**, **Étape actuelle (`[1/8]` → `[8/8]`)**, **Cible (`@compte` + navigateur)**, flux d'activité et les **4 derniers événements**.
  - Zone du HUD automatiquement exclue des captures OCR pour éviter toute interférence.
- **Détection hybride (Accessibilité + OCR ML Kit + Couleur) renforcée** :
  - Prend en charge les profils Instagram dans **l'application Instagram** et directement dans les **onglets Brave / Chrome**.
  - Gère les profils à **bio longue** (fenêtre verticale étendue), les boutons « Suivre » **demi-largeur** (avec « Contacter » / « Message ») et **pleine largeur** (sans « Contacter »).
  - Détecte de façon fiable le passage au bouton gris **« Suivi(e) ⌄ »** tout en ignorant les boutons « Suivre » des cartes « Suggestions pour vous ».
- **Navigation & retours corrigés** :
  - Respect strict du navigateur sélectionné (Brave ou Chrome).
  - Attente intelligente après le clic sur `www.instagram.com...` pour éviter tout retour prématuré vers `pr.social/tasks`.
  - Blocage complet du défilement accidentel sur les pages Instagram et retour sécurisé vers `pr.social/tasks`.
- **Écran d'ouverture PR BOT** : animation prolongée avec message personnalisé et bouton d'accès au tableau de bord.
