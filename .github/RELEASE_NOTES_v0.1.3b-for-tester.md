## BOT-PR v0.1.3b-for-tester — Release Testeur

APK prêt à installer pour les testeurs : **`BOT-PR-v0.1.3b-for-tester.apk`**.

### Correctifs inclus dans cette build testeur
- **Fin du rechargement/recollage en boucle de `pr.social/tasks`** sur Brave et Chrome lorsque le chargement WebView, le masquage de la barre d'adresse au défilement ou l'analyse OCR n'affichent pas encore toute la page.
- **Réutilisation d'un onglet unique** via `EXTRA_APPLICATION_ID` et suppression des faux déclenchements « Fenêtre perdue » liés au délai minimum des captures d'écran sous Android 11–13.
- **Exploration DOM Chromium étendue** pour ne plus tronquer les listes de tâches et boutons profonds sur `pr.social/tasks`.
- **Retour sécurisé depuis Instagram** (application native, Instagram Lite ou onglet navigateur) et protection contre le fil d'actualité ou le désabonnement accidentel.
- **Lisibilité et dégagement automatique de l'OSD** hors du bandeau « Tâche en cours → Continuer ».
