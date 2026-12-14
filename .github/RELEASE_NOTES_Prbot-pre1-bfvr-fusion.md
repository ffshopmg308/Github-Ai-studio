## PR BOT — Prbot-pre1-bfvr-fusion

Nouvelle pré-version unifiée **`Prbot-pre1-bfvr-fusion`** de **PR BOT**, compilée automatiquement avec l'APK **`Prbot-pre1-bfvr-fusion.apk`** prêt à être téléchargé ci-dessous.

### Correctifs & améliorations inclus
- **Exécution autonome complète sur Brave & Chrome (`pr.social/tasks`)** :
  - Rafraîchissement forcé de l'arbre d'accessibilité et des conteneurs `WebView` Chromium, plus analyse à deux niveaux pour détecter et cliquer immédiatement les tâches *« Abonnement sur Instagram »* même lorsque le DOM masque la visibilité.
  - Fin des faux « Fenêtre perdue » et rechargements intempestifs lorsque le navigateur est au premier plan, pré-initialisation de l'OCR ML Kit dès le démarrage, et réessai rapide en cas de tap manqué.
- **Prise en charge complète Instagram Web & APK / Instagram Lite** :
  - Clic fiable sur *« Commencer »*, ouverture du profil (`instagram.com` web ou app Instagram / Instagram Lite), détection hybride (arbre + OCR + couleur bleue) de *« Suivre / S'abonner »*, protection anti-désabonnement, retour adapté (navigation navigateur ou Applications récentes `▢`) et vérification post-abonnement avec crédit des gains.
- **Interface OSD & stabilité** :
  - Démarrage immédiat synchronisé avec le service d'accessibilité, suppression du faux libellé `PAUSE` pendant l'exécution active, et alignement élargi du panneau OSD (`GAINS` / `VÉRIF.` / `BOUCLE` / `TAUX`).
