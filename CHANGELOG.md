# Historique des versions — PR BOT

## v0.1.1 (Stable)
- Ajout de la permission **« Superposer aux autres applis »** + carte d'activation directe sur le tableau de bord et double mode d'affichage (Superposition + Accessibilité) pour fiabiliser le HUD sur Android 11–16.
- Menu flottant style **MSI Afterburner (OSD)** repliable/déplaçable avec étape active (`[1/8]` → `[8/8]`), compteurs, cible `@compte` et journal temps réel (exclu automatiquement de l'OCR).
- Détection hybride (Arbre + OCR ML Kit + couleur) pour **Brave**, **Chrome** et l'app Instagram (boutons « Suivre » demi-largeur et pleine largeur, bios longues, statut « Suivi(e) ⌄ »).
- Attente dédiée sur `instagram.com` sans rebond ni défilement parasite et respect strict du navigateur choisi.

## v0.1.0
- Introduction du HUD OSD style MSI Afterburner, détection demi/pleine largeur et correction du rebond `pr.social/tasks`.

## v0.0.3 (Archive / Secours)
- Pouvait basculer vers Chrome malgré la sélection de Brave.
- Rebondissait parfois vers `pr.social/tasks` pendant le chargement du lien Instagram.
- Ratait parfois les boutons « Suivre » sur bio longue ou pleine largeur, ainsi que « Suivi(e) ⌄ », avec défilement involontaire sur la page.
- Overlay compact sans journal détaillé ni étape en cours.
