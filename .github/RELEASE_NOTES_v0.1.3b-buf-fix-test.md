## Bot pr bug fix for tester

Ceci est la version **PR BOT v0.1.3b** (`PR-BOT-v0.1.3b-buf-fix-test.apk`) incluant les correctifs complets de fiabilité et la prise en charge des tâches **« J'aime sur Instagram »**.

### Nouveautés & Correctifs inclus
- **Correction des tâches « Abonnement sur Instagram » (IG, IG Lite & Web)** : fusion Arbre + OCR pour la détection du `@handle` et du profil même quand l'OSD recouvre les statistiques, gestion des variantes OCR (`S'abonner` / `Sabonner` / bleu et indigo `#4A5DF9`), promotion automatique de toute étape pré-Instagram dès qu'Instagram s'ouvre (supprime la boucle « ouvre Insta et revient sans rien faire »), réessai intelligent multi-points + clic natif sur « Suivre » / « S'abonner ».
- **Prise en charge complète des tâches « J'aime sur Instagram »** : sélection prioritaire d'« Abonnement sur Instagram » avec repli automatique sur « J'aime sur Instagram », ouverture du lien, clic sur le bouton cœur ou double-tap calibré sur publications/carrousels/Reels (sans jamais cliquer sur « S'abonner » d'un Reel ni retirer un J'aime déjà présent), vérification cœur rouge / état « Je n'aime plus », retour navigateur et clic sur « Vérifier mon J'aime ».
- **Gestion automatique de l'erreur « Impossible de commencer la tâche » → « Réessayer »** : clic automatique sur « Réessayer » jusqu'à 3 fois en cas d'erreur de connexion puis passage propre à une autre tâche si le serveur bloque encore.
- **Anti-arrêt, OSD unique, « Revérifier » & Watchdog** : `KeepAliveForegroundService`, panneau OSD unique en haut à droite avec `FLAG_KEEP_SCREEN_ON`, attente calibrée sur « Un peu trop vite » → « Revérifier », priorité au bandeau « Tâche en cours → Continuer », et compatibilité Android 7.1 à 16.
