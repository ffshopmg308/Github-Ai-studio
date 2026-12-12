## PR BOT v0.1.3 (Version Stable)

Mise à jour majeure corrigeant les retours terrain et ajoutant la compatibilité **Android 8 à 16**, **Instagram Lite**, la **navigation 3 boutons (Récents)** et les **tutoriels intégrés**.

### Correctifs & Nouveautés (v0.1.3)
- **Lien `www.instagram.com` & zéro validation à vide** :
  - Correction critique empêchant PR BOT de confondre *« Abonnement sur Instagram »* avec un statut *« Suivi(e) »* sur `pr.social/tasks` : il ne clique plus jamais *« Vérifier mon abonnement »* sans être réellement passé par le profil Instagram.
  - Amélioration de la détection du lien `www.instagram.com/...` (y compris sur écrans 720p et WebViews Android 8–10) et ciblage précis du côté gauche (loin du bouton copier).
- **Support d'Instagram Lite + Navigation 3 boutons (Récents)** :
  - Détection automatique d'**Instagram Lite** : si installé, PR BOT suit sur Instagram Lite puis utilise la **navigation 3 boutons (Applications récentes `▢`)** pour retrouver et cliquer **Brave** ou **Chrome** (selon votre choix) et poursuivre la vérification. Si non installé, il continue dans le navigateur comme avant.
  - Sélecteur **Récents (`▢`) / Retour (`◁`)** disponible dans les réglages.
- **Compteur de boucle `1/50` exact** :
  - Seules les **tâches vérifiées** incrémentent la boucle `1/50` (les tâches *« Toutes les places sont prises »* sont sautées sans être comptées dans le cycle).
- **Compatibilité Android 8 à 16 & Adaptativité tous écrans** :
  - Détection de la version Android de l'appareil avec carte d'état dédiée : **Mode Complet** (Android 11+ : Arbre + OCR + Couleur) et **Mode Compatibilité** (Android 8–10 : Arbre approfondi + Instagram Lite recommandé).
  - Coordonnées et seuils proportionnels à la taille réelle de l'écran, plus protection anti-faux-clics (exclusion stricte des bios, des listes en arrière-plan, du clavier et de la zone du menu flottant).
- **Onglet Tutoriels intégré** :
  - Guides pas à pas directement dans l'application (installation, déblocage *Paramètres restreints* Android 13–16, activation 3 boutons, Instagram Lite, menu flottant OSD).
