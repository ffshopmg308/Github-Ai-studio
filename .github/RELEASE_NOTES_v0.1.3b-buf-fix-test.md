## PR BOT v0.1.3b — Release #6 (Bug Fix Test)

Ceci est la **Release #6** toute fraîche de PR BOT, compilée automatiquement avec l'APK **`PR-BOT-v0.1.3b-buf-fix-test.apk`** prêt à être téléchargé ci-dessous.

### Correctifs et optimisations inclus dans cette Release #6
- **Priorité absolue au bandeau « Tâche en cours » → « Continuer »** : si le bandeau « Tâche en cours » est affiché en haut de `pr.social/tasks`, PR BOT clique exclusivement sur **Continuer** et ne clique jamais sur une autre tâche en dessous ni sur la barre de navigation du bas.
- **Zéro clic erroné / hors-zone** : verrouillage strict de l'étape en cours, ignore les boutons grisés (`Vérifier` / `Commencer` / compte à rebours), les conteneurs composés avec `Annuler` et les gestes pendant le défilement.
- **Précision multi-écrans & cache adaptatif** : coordonnées proportionnelles et réinitialisation automatique du cache si la résolution ou l'orientation change.
- **Compatibilité Android 7.1 à 16 (API 25+)** : prise en charge dédiée d'Android 7.1 Nougat (mode Arbre avancé, menu flottant via Accessibilité sans permission supplémentaire, gestes API 24+).
- **APK allégé et plus réactif** : activation de la minification R8, suppression des ressources inutilisées (`isShrinkResources`) et optimisation du pipeline OCR.
