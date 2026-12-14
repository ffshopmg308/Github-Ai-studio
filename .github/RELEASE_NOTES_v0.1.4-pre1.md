## PR BOT v0.1.4-pre1 — Pré-release Autonome

Ceci est une **pré-release toute fraîche** de **PR BOT**, compilée automatiquement avec l'APK **`PR-BOT-v0.1.4-pre1.apk`** prêt à être téléchargé ci-dessous.

### Correctifs majeurs & mode sans surveillance
- **Fin de la boucle « ouvre Instagram sans cliquer et revient au navigateur »** :
  - Correction du détecteur de bouton bleu Instagram (`S'abonner` / `Suivre`) contournant le texte blanc centré, même lorsque le panneau OSD recouvre les statistiques en haut à droite.
  - Suppression de l'exclusion infinie sur pseudo différent : si PR Social pointe vers un compte renommé ou tronqué (`...`), PR BOT réouvre le lien au plus 1 fois puis clique directement sur **Suivre / S'abonner**.
  - Exclusion de la barre d'état (`LTE`, `VoLTE`, heure, opérateur) et de votre propre `COMPTE` PR Social lors de la lecture du `@handle` cible.
  - Prévention du double-clic sur le lien `www.instagram.com` pendant le démarrage à froid d'Instagram, et non-confusion entre la bio d'un profil web et les boutons PR Social.
- **Protection anti-désabonnement & anti-faux-retours** :
  - Délai sécurisé entre deux essais sur « Suivre » + clic automatique sur **Annuler** si la fenêtre « Se désabonner ? » s'affiche.
  - Vérification stricte de l'alignement de ligne pour « Abonné » / « Suivi(e) » (aucun faux positif dû aux mots de la bio).
- **Gestion autonome de tous les imprévus sans surveillance** :
  - Fermeture auto des pop-ups Instagram (cookies, notifications, « Plus tard », « Continuer sur le web ») et sélection auto sur les boîtes système (« Ouvrir dans Instagram » / « Cette fois seulement »).
  - Détection des profils indisponibles/supprimés → signalement auto via « Le lien ne fonctionne pas » sans bloquer la session.
  - Récupération auto après perte de fenêtre ou ouverture d'une appli tierce, priorité à la fenêtre active, déplacement automatique de l'OSD hors des boutons, et minuteur de pause 35 min fiable sous Android Doze.
