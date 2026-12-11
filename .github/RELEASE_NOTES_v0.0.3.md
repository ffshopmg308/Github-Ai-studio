## PR BOT v0.0.3 (Version précédente conservée)

Cette ancienne version reste disponible à titre de secours.

### Bugs connus dans la v0.0.3
- **Choix du navigateur** : pouvait rouvrir Chrome à la place de Brave après détection d'une fenêtre précédente.
- **Rebond prématuré après clic sur le lien** : lorsque Brave commençait à charger `instagram.com/...`, le bot croyait avoir quitté `pr.social/tasks` et renvoyait immédiatement vers `pr.social/tasks` avant même l'affichage du profil Instagram.
- **Bouton « Suivre » parfois manqué** :
  - non détecté sur les profils avec une bio longue (bouton situé plus bas à l'écran) ;
  - non détecté lorsque « Suivre » occupe toute la largeur (profils sans bouton « Contacter ») ;
  - reconnaissance du statut « Suivi(e) ⌄ » instable selon la largeur de capture OCR.
- **Défilement involontaire sur Instagram** : en attente prolongée sur un profil, le bot faisait défiler la page vers le bas au lieu de rester sur le bouton et revenir.
- **Overlay minimaliste** : bulle flottante simple sans affichage détaillé de l'étape ni journal temps réel.

➡️ Pour une utilisation optimale, télécharge la version **v0.1.0 (Stable)**.
