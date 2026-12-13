## PR BOT v0.1.3-beta (Pré-version de test)

Pré-version destinée aux tests terrain, publiée séparément de la version stable **v0.1.3** sans l'écraser.

### Correctifs inclus dans cette bêta
- **Navigation par gestes & bouton « Commencer »** : élargissement des zones de détection en bas d'écran pour débloquer le bouton **Commencer** sans devoir passer obligatoirement à la navigation 3 boutons.
- **Règles strictes Suivre / S'abonner / Follow** :
  - Priorité absolue à **Suivre** si **Suivre** et **S'abonner** apparaissent ensemble à l'écran.
  - Validation post-clic stricte : `Suivre` → `Suivie(e)`/`Suivi(e)`, `S'abonner` → `Abonné`/`Abonnée`/`Abonné(e)`, `Follow` → `Followed`/`Following`.
  - Détection renforcée des boutons pleine largeur (profils privés/sans message) et esquive horizontale automatique de la fenêtre flottante pour éviter tout retour à vide vers *Vérifier*.
- **Mode Full Web respecté** : PR BOT ne force plus l'ouverture manuelle d'Instagram Lite ; le navigateur gère lui-même la redirection (ou reste sur le web si configuré).
- **Solde gagné exact** : lecture de la récompense ciblée sur la fiche tâche et crédit comptabilisé uniquement après confirmation réelle de la vérification.
- **Vitesse, puissance & clarté des logs** : réglage **Puissance & Performance (10% → 100%)** détectant le CPU/RAM du téléphone pour accélérer la détection, la priorité des threads et obtenir une réaction de clic quasi instantanée (~7 ms après détection à 100%), avec affichage simplifié sur l'icône flottante.
