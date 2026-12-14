## PR BOT v0.1.4bfr — Release FR Autonome

Ceci est la release **`v0.1.4bfr`** de **PR BOT**, compilée automatiquement avec l'APK **`v0.1.4bfr.apk`** prêt à être téléchargé ci-dessous.

### Correctifs majeurs & mode sans surveillance
- **Fin du rechargement / recollage en boucle de `pr.social/tasks`** :
  - Ne relance plus la navigation tant que la page `pr.social/tasks` charge, lorsque la barre d'adresse est masquée au défilement ou en mode OCR seul.
  - Réutilisation d'un onglet unique via `EXTRA_APPLICATION_ID` sans ouvrir plusieurs onglets Chrome/Brave ni spammer « Fenêtre perdue » à cause de la limitation Android 11–13 sur les captures d'écran rapides.
  - Exploration DOM WebView étendue (profondeur 48 / 5 500 nœuds) et prise en compte du retour depuis Instagram même lorsqu'il s'ouvre dans un onglet navigateur.
- **Fin de la boucle sur Instagram & protection anti-désabonnement** :
  - Détecteur bleu Instagram fiable, protection contre le fil d'actualité Instagram, délai sécurisé entre deux essais sur « Suivre » et annulation automatique de la modale « Se désabonner ? ».
  - Fermeture auto des pop-ups Instagram/navigateur, sélection auto sur les boîtes système (« Ouvrir dans Instagram » / « Une seule fois ») et signalement auto des liens cassés.
- **OSD flottant amélioré** :
  - Alignement affiné de la barre GAINS / VÉRIF. / BOUCLE / TAUX et dégagement automatique hors du bandeau « Tâche en cours → Continuer ».
