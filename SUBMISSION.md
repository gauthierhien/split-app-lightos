# Publication sur la Tool Library (Light Phone III)

Préparée le 2026-12-21, sur le modèle de Shopping List 1.1.1 (même partage, même relais copié). Spec : `spec.md`. Linear : projet P-GAU-34, GAU-655 à GAU-660.

## Conditions d'acceptation (TOOL_GUIDELINES.md)

- **Intentionnalité** : un seul usage, les comptes à deux. Pas de notification, pas de rappel, pas de groupes.
- **Vie privée** : aucune analytics, aucun suivi. Sans partage (réglage par défaut), aucune requête réseau. Avec partage, dépenses chiffrées de bout en bout (AES-256-GCM, `javax.crypto`) ; le relais ne stocke qu'un blob chiffré, un numéro de révision et le hash d'un jeton. Expliqué dans le README (section Privacy).
- **Pas de publicité.**
- **Open source** : dépôt GitHub public obligatoire, relais compris (`relay/`).
- **SDK** : Light SDK 0.4.7, dernière version (`upstream` vérifié le 2026-12-21).
- **Design** : composants de l'UI kit LightOS. Pavé numérique propre au tool (repris de Subscriptions) pour les montants ; libellés et noms saisis avec `editText` (clavier LightOS).
- **Légal** : pas de marque ni de logo tiers.

## Ce que la revue Light verra

- **Permissions** (`lighttool.toml`) : `INTERNET`, `ACCESS_NETWORK_STATE` (relais, envoi des changements faits hors ligne), `CAMERA` (scan du code avec `LightQrCodeScanner`).
- **Dépendances** : `com.google.zxing:core` (liste autorisée du SDK) pour dessiner le QR ; ktor/OkHttp et DataStore viennent du SDK.
- **Tâche de fond** : une seule tâche `LightWork` (`share-sync`), lancée seulement quand un envoi a échoué, jamais périodique.
- **Relais** : `https://split-relay.shoppinglist-relay.workers.dev`, Cloudflare Workers Free, déployé le 2026-12-20 sur le compte de Gauthier (le même que Shopping List). Logs Workers désactivés, groupe effacé après 180 jours sans écriture ou au STOP.

## Contraintes techniques du build Light

- Fichiers lus par le build server : `gradle.properties` (`sdkVersion=0.4.7`), `tool/lighttool.toml`, `tool/build.gradle.kts`, `tool/src/main/`.
- `id` : `com.gauthierhien.split` (définitif). `label` : « Split ».
- `versionName = "1.0.0"`, `versionCode = 1`, `serverPackage = "com.lightos"`.
- `./gradlew :tool:assembleRelease` passe en local (2026-12-21).

## Fiche du tool sur le dashboard

**Nom** : Split

**Genre** : Productivity

**Description** (texte brut, moins de 1000 caractères) :

```
Shared expenses for two. One list of who paid what, and one line at the top saying who owes whom: "Sam owes you €23.50", or "You're even."

Add an expense on a numeric keypad, then say who paid and how to split it: 50/50, or all of it for the other person. A label and a date if you want them. SETTLE fills in the repayment that brings the balance back to zero. One currency, chosen in Settings.

Share it with the other person, if you want: show a code on one Light Phone, scan it with the other, and both phones show the same expenses and the same balance. The expenses are encrypted on the phone before they leave; the relay they go through can't read them. No account.

Sharing is off by default. Without it, everything stays on your phone and the tool makes no network request. No tracking.
```

**Images** (1080 × 1240, dans `captures/submit/`, sans code de partage) :

1. `1-feed.png` : le flux, la balance en tête.
2. `2-new-expense.png` : une dépense en cours de saisie.
3. `3-settle-up.png` : le remboursement pré-rempli.

**Changelog de la build** : « First release. »

## Démarche sur le dashboard

1. Fusionner les PR #1 à #5 dans l'ordre (accord de Gauthier requis), en reciblant chacune sur `main` après la précédente.
2. Rendre le dépôt `gauthierhien/split-app-lightos` public (accord de Gauthier requis). `device/` est exclu de git ; les branches de travail deviennent visibles aussi.
3. Poser le tag `v1.0.0` sur le commit de main à soumettre et le pousser (accord de Gauthier requis).
4. [dashboard.thelightphone.com](https://dashboard.thelightphone.com/) : Manage Custom Tools → Submit New Tool : URL du dépôt ; le nom de package est lu sur la branche par défaut et ne peut plus changer.
5. Description, genre, images ci-dessus. Gauthier dépose les images lui-même.
6. Page du tool → Submit build : ref `v1.0.0`, changelog « First release. ».
7. Attendre la build ; en cas d'erreur, « view details » puis « retry build ».
8. Revue par l'équipe Light, retours par e-mail (tools@thelightphone.com).

## Après publication

- Le build de dev installé sur le LP3 et le build signé par Light partagent l'id mais pas la signature : désinstaller la version de dev avant d'installer depuis la Tool Library. Les dépenses sont dans le dossier du tool : les sauvegarder d'abord via le Tool Manager. Un partage en cours se perd à la désinstallation (la clé est dans le stockage privé) : refaire SHOW CODE / SCAN.

## Checklist de soumission

- [x] SDK à jour avec `upstream` (0.4.7), build release propre en local
- [x] `lighttool.toml` : `versionName = "1.0.0"`, `versionCode = 1`, `serverPackage = "com.lightos"`
- [x] Relais déployé le 2026-12-20 (`RELAY_URL` dans `share/Relay.kt`)
- [x] Test sur deux émulateurs avec le relais local (2026-12-20) : appairage, balances opposées, ajout reçu de l'autre côté, STOP
- [x] Test LP3 + émulateur via le relais déployé, fait par Gauthier le 2026-12-21 : dépense du LP3 saisie avant le scan restée « payée par » le LP3 après l'appairage, balance identique des deux côtés, STOP sur le LP3 vu par l'émulateur
- [x] README public : description, confidentialité, relais, permissions, licence
- [x] Captures 1080 × 1240 dans `captures/submit/`
- [x] Description et genre prêts (ci-dessus)
- [ ] PR #1 à #5 fusionnées (accord Gauthier)
- [ ] Dépôt public (accord Gauthier)
- [ ] Tag `v1.0.0` poussé (accord Gauthier)
- [ ] Tool créé sur le dashboard, images ajoutées, build soumise (Gauthier)
- [ ] Version approuvée et visible sur tools.thelightphone.com
