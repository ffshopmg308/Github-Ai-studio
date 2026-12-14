# PR BOT

Application web React + TypeScript pour le pilotage et le suivi d'automatisation sur `pr.social/tasks`.

## Fonctionnalités principales

- **Écran d'accueil & avertissement Bêta (`PrBotSplashOverlay`)** : animation d'entrée PR BOT, badge version bêta (`v0.1.3`) et modale de confirmation.
- **Tableau de bord Contrôle** :
  - Statut de compatibilité et bannières d'activation (Accessibilité, Superposition OSD, Restriction batterie).
  - Télémétrie temps réel : tâches vérifiées, gains estimés (`$ USD`), taux de réussite (`%`), phase active et progression de cycle (`1/50` avant pause de 35 minutes).
  - **Séquence calibrée en 8 étapes** synchronisée avec `NodeCalibrator` et `CalibrationCache`.
  - **Moteur Puissance & Performance** (`10%` à `100%`, préréglages Éco / Normal / Turbo / Max `~7 ms`, profil matériel détecté).
  - **Calibration & Cycle** : navigateur cible (`Chrome` / `Brave`), mode de retour (`Récents ▢` / `Retour ◁`), Instagram Lite, OCR + Couleur, mode anti-détection humain, ajustement des boucles et persistance `localStorage`.
  - **Journal d'exécution** en direct.
- **Menu flottant OSD (`FloatingCounterOverlay`)** : panneau déplaçable style MSI Afterburner avec contrôles rapides (`−`/`+`, `■`, `▶`/`⏸`, `✕`), métriques et dernières actions.
- **Onglet Tutoriels** : guide complet d'installation, permissions, navigation à 3 boutons et compatibilité.

## Démarrage

```bash
npm install
npm run dev
```
