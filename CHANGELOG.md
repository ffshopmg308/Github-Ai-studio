# Historique des versions — PR BOT

## v0.1.0 (Stable)
- Menu flottant style **MSI Afterburner (OSD)** repliable/déplaçable avec étape active, compteurs, cible et journal temps réel (exclu automatiquement de l'OCR).
- Détection hybride (Arbre + OCR ML Kit + couleur) pour **Brave** et **Chrome** ainsi que l'app Instagram :
  - Support complet des boutons « Suivre » demi-largeur et pleine largeur.
  - Support des profils à bio longue et détection fiable de « Suivi(e) ⌄ ».
- Attente dédiée lors de l'ouverture du lien Instagram (plus de rebond prématuré vers `pr.social/tasks`).
- Suppression des défilements parasites sur les pages Instagram et retour automatique fiabilisé vers `pr.social/tasks`.
- Respect strict du navigateur choisi (Brave / Chrome) et animation d'entrée PR BOT.

## v0.0.3 (Archive / Secours)
- Pouvait basculer vers Chrome malgré la sélection de Brave.
- Rebondissait parfois vers `pr.social/tasks` pendant le chargement du lien Instagram.
- Ratait parfois les boutons « Suivre » sur bio longue ou pleine largeur, ainsi que « Suivi(e) ⌄ », avec défilement involontaire sur la page.
- Overlay compact sans journal détaillé ni étape en cours.
