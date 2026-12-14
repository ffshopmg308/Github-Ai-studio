## PR BOT v0.1.3b — Release #6 (Bug Fix Test)

Ceci est la **Release #6** toute fraîche de PR BOT, compilée automatiquement avec l'APK **`PR-BOT-v0.1.3b-buf-fix-test.apk`** prêt à être téléchargé ci-dessous.

### Correctifs et optimisations inclus dans cette Release #6
- **Anti-arrêt en arrière-plan (Keep-Alive)** : ajout d'un service de premier plan dédié (`KeepAliveForegroundService`) et d'une invitation à désactiver l'optimisation de batterie (« Sans restriction ») pour empêcher Xiaomi, Samsung, Oppo, Tecno/Infinix et Android 11–16 de fermer PR BOT en basculant vers Brave/Chrome/Instagram.
- **Menu flottant OSD stabilisé sur tous les appareils** : auto-réattachement instantané si le système détache la fenêtre flottante, repli à 3 niveaux (`WindowContext` → `Service TYPE_APPLICATION_OVERLAY` → `TYPE_ACCESSIBILITY_OVERLAY`) et correction du blocage permanent après une erreur transitoire.
- **Correction mémoire & crashs silencieux** : déplacement du logo de démarrage en `drawable-nodpi` (évite l'upscaling ~67 Mo sur écrans haute densité), gestionnaire global d'exceptions sur le moteur d'accessibilité, protection OCR/nœuds détachés et règles R8 renforcées.
- **Priorité absolue au bandeau « Tâche en cours » → « Continuer »** : si le bandeau « Tâche en cours » est affiché en haut de `pr.social/tasks`, PR BOT clique exclusivement sur **Continuer** et ne clique jamais sur une autre tâche en dessous ni sur la barre de navigation du bas.
- **Zéro clic erroné / hors-zone** : verrouillage strict de l'étape en cours, ignore les boutons grisés (`Vérifier` / `Commencer` / compte à rebours), les conteneurs composés avec `Annuler` et les gestes pendant le défilement.
- **Compatibilité Android 7.1 à 16 (API 25+)** : prise en charge dédiée d'Android 7.1 Nougat (mode Arbre avancé, menu flottant via Accessibilité, gestes API 24+) et APK allégé (`isMinifyEnabled` + `isShrinkResources`).

