# Split pour LightOS : spec v1

Tool Light Phone III pour partager les dépenses d'un couple : un seul groupe de deux personnes, un seul flux de dépenses, une seule balance (« Sam owes Alex $23.50 »). Interface en anglais (US), seule langue de LightOS. Id `com.gauthierhien.split`, libellé « Split » (« split » partout en interne : dossier, dépôt, code, dossier de données, relais).

Principe : esprit LightOS, l'essentiel bien fait, rien de superflu. Un Tricount réduit à deux personnes.

Linear : projet « Split App LightOS » (P-GAU-34), stories GAU-655 (S0) à GAU-660 (S5).

Origine : le draft iOS `gauthierhien/split-app` (SwiftUI, Core Data, CloudKit, jamais publié), qui avait déjà ce modèle à deux : « me » et « partner », balance = (payé par moi - payé par l'autre) / 2. Le partage reprend celui de Shopping List 1.1.1 (`~/Projects/shoppinglist-app-lightos`, spec section 6) : même relais, même chiffrement, même appairage par QR. Seule la fusion change.

Spec rédigée le 20 décembre 2026 à partir du plan validé par Gauthier le même jour.

## 1. Contexte

- **Problème** : un couple qui avance des dépenses l'un pour l'autre veut savoir à tout moment qui doit combien à qui, sans app de smartphone ni compte en ligne.
- **Utilisateurs** : deux personnes, chacune avec un Light Phone III, ou une seule personne qui tient les comptes sur son téléphone.
- **Objectifs** : ajouter une dépense en moins de 15 secondes ; la même balance sur les deux téléphones après synchro ; aucune donnée lisible par un tiers, relais compris ; coût d'hébergement nul pour le développeur.

## 2. Périmètre

Décisions de Gauthier (20 décembre 2026) :

- Répartition : deux cas seulement, « 50/50 » (partagée à moitié) ou « For the other » (avancée entièrement pour l'autre). Pas de ratio libre.
- Partage optionnel : le tool fonctionne seul sur un téléphone ; le partage s'active ensuite par QR code.
- Une seule devise, choisie dans les réglages (EUR par défaut), sans conversion.
- Relais : un second Worker Cloudflare (`split-relay`), code copié de celui de Shopping List et déployé à part.

Dans la v1 :

- Deux personnes nommées.
- Ajouter, modifier, supprimer une dépense (libellé, montant, payé par, répartition, date).
- Balance unique en tête du flux.
- Remboursement (`SETTLE`) : une entrée qui remet la balance à zéro, pré-remplie avec le montant dû.
- Stockage local, sauvegardé et restauré par le Tool Manager.
- Partage à deux par relais chiffré de bout en bout (section 7).

Exclus de la v1 : groupes multiples, plus de deux personnes, ratio libre, multi-devises et conversion, catégories, recherche, statistiques, export, pièces jointes, rappels, notifications.

Plus tard (backlog) : export texte du flux, archivage des entrées antérieures à un remboursement.

## 3. Parcours

### 3.1 Premier lancement, seul

1. Le flux est vide et invite à régler les noms (« Set your names in Settings. »).
2. Réglages : `Me` et `Other` (défauts « Me » et « Other »), devise.
3. Retour au flux : `+` pour la première dépense.

### 3.2 Ajouter une dépense

1. `+` sur le flux ouvre l'écran d'ajout, champ montant actif.
2. Saisie du montant, puis du libellé (facultatif).
3. `Paid by` (moi par défaut), `Split` (« 50/50 » par défaut), `Date` (aujourd'hui par défaut).
4. `SAVE` revient au flux ; la balance est à jour.

### 3.3 Rembourser

1. `SETTLE` sur le flux (seulement si la balance n'est pas nulle).
2. Écran pré-rempli : « Sam pays Alex $23.50 », montant modifiable (remboursement partiel).
3. `SAVE` crée l'entrée ; le flux affiche « You're even. » si la balance est soldée.

### 3.4 Appairer deux téléphones

1. Téléphone A : Settings > Sharing > `SHOW CODE`.
2. Téléphone B : Settings > Sharing > `SCAN`, scan du QR.
3. B devient l'autre personne de A : ses entrées locales sont fusionnées, les noms de A s'appliquent. Un nom que personne n'a réglé se lit du côté de chaque téléphone : « Me » pour soi, « Other » pour l'autre (décision S4, 20 décembre : sinon B lisait « You owe Me »).

## 4. Modèle de données

Fichier `files/shared/split/data.json`, écrit via `LightFileShare.writeBytes` (écriture atomique), visible et sauvegardé par le Tool Manager. Champ `version: 1`. Un fichier illisible est renommé `data.json.bad` et le tool repart vide, comme To-do et Shopping List. Après une restauration, `onToolManagerDataUpdate` recharge les données.

Personnes : deux, d'identifiants fixes `a` et `b`. Chacune a `name` et `nameAt`.

Une entrée (`Entry`) :

| Champ | Type | Règle |
|---|---|---|
| `id` | UUID (texte) | Généré à la création. |
| `kind` | `expense` ou `transfer` | `transfer` = remboursement. |
| `label` | texte | Facultatif, une ligne, espaces de bord retirés, 60 caractères au plus. Vide : « Expense » (ou « Repayment » pour un remboursement) à l'affichage (décision de Gauthier, 20 décembre 2026). |
| `amountCents` | entier | Strictement positif, au plus 99 999 999 (999 999,99). |
| `payer` | `a` ou `b` | Qui a payé (pour un `transfer` : qui rembourse). |
| `split` | `half` ou `full` | `full` = entièrement pour l'autre. Toujours `full` pour un `transfer`. |
| `date` | date locale `YYYY-MM-DD` | Aujourd'hui par défaut. |
| `updatedAt` | horloge | Dernière modification (section 7.1). |

Autres champs : `currency` (code ISO 4217, `EUR` par défaut) et `currencyAt` ; `deleted`, liste de `{id, deletedAt}` purgée après 30 jours ; `clock`.

Propre à chaque téléphone, dans le DataStore du tool (jamais dans `files/shared`, pour ne pas sortir dans une sauvegarde) : `me` (`a` ou `b`, `a` par défaut) et l'état du partage (`ShareState`, repris de Shopping List).

## 5. Règles métier

1. La balance est calculée du point de vue de `a`, en demi-centimes : positive, `b` doit à `a` ; négative, `a` doit à `b`.
2. Dépense `half` payée par X : l'autre doit à X la moitié du montant.
3. Dépense `full` payée par X : l'autre doit à X tout le montant.
4. Remboursement de X à Y : compté comme une dépense `full` payée par X (la dette de X envers Y baisse d'autant).
5. Affichage : la valeur absolue est tronquée au centime (un demi-centime ne s'affiche pas), si bien qu'une balance de moins d'un centime s'affiche « You're even. » et qu'un remboursement du montant affiché la solde toujours. Corrigé le 20 décembre 2026 : l'arrondi au plus proche laissait un demi-centime qui s'inversait après remboursement.
6. Phrase de balance à la première personne : « Alex owes you $12.00 », « You owe Alex $12.00 », avec les noms réglés.
7. `SETTLE` n'apparaît que si la balance est d'au moins un centime ; il pré-remplit le remboursement avec le débiteur comme payeur et le montant arrondi.
8. Un remboursement supérieur à la dette est accepté : la balance s'inverse.
9. Un montant nul, négatif, illisible ou trop grand est refusé et `SAVE` reste inactif.
10. Le flux est trié par `date` décroissante, puis par `updatedAt` décroissant.
11. Supprimer une entrée demande confirmation.
12. Changer la devise ne convertit rien : seul le symbole change.
13. Noms : obligatoires, 20 caractères au plus ; un nom vide est refusé et l'ancien gardé.
14. Formatage : symbole et séparateurs de la locale US (« $1,234.56 », « €1,234.56 »), seule langue de LightOS.

## 6. Écrans et composants

Composants natifs du SDK en priorité (`LightTopBar`, `LightBottomBar`, `LightText`, `LightIcon`, `LightScrollView`), libellés de barre en CAPITALES, pas d'appui long ni de balayage, pas d'animation, molette laissée au système. Confirmations sur un écran à part (`ConfirmScreen` de Shopping List). BACK en haut à gauche.

### 6.1 Flux (écran initial)

- `LightTopBar` : « Split ». Les noms valent « Me » et « Other » tant qu'on ne les a pas réglés, vus du téléphone qui les affiche (`SplitData.nameFor`).
- En tête, la balance en grand (règle 6), ou « You're even. ».
- Une ligne par entrée : libellé et montant ; en dessous en gris, la date courte et « You paid, 50/50 », « Alex paid, for you », « You repaid Alex ». Toucher ouvre l'édition.
- `LightBottomBar` : engrenage (`SETTINGS`) à gauche, `SETTLE` au centre (règle 7), `+` à droite.
- Vide : « No expenses yet. », puis « Set your names in Settings. » tant que les noms sont ceux par défaut.
- Ligne d'état de partage grise en haut en cas de problème seulement (section 7.4).

### 6.2 Ajout et édition

- Titre « New Expense » ou « Expense ». Champs : `Amount`, `Label`, `Paid by: You / Alex` (toucher bascule), `Split: 50/50 / For the other` (toucher bascule), `Date` (sélecteur de date de Countdowns).
- Montant : pavé numérique propre au tool, repris de Subscriptions (décision de Gauthier, 20 décembre 2026). Libellé : éditeur de texte LightOS (`editText`), comme les champs texte de Subscriptions : il n'y a pas d'auto-complétion, donc pas besoin du clavier embarqué. Chaque champ ouvre son écran (pavé, éditeur, grille du mois) ; Paid by et Split basculent au toucher. Le pavé s'ouvre de lui-même à l'ajout d'une dépense.
- Barre : `CANCEL` / `SAVE` à l'ajout ; `TRASH` / `SAVE` à l'édition (confirmation « Delete this expense? »).

### 6.3 Remboursement

- Titre « Settle Up ». `From: Sam`, `To: You` (toucher l'un ou l'autre les inverse), `Amount` pré-rempli, `Date`. Barre `CANCEL` / `SAVE`. Éditer un remboursement rouvre cet écran.

### 6.4 Réglages

- `Me: Alex`, `Other: Sam` (ouvrent `editText`), `Currency: EUR` (liste courte : EUR, USD, GBP, CHF, CAD, AUD, puis les autres codes ISO à deux décimales ; les montants sont en centièmes, d'où l'exclusion des devises sans décimales comme le yen), `Sharing: Off / On`.

## 7. Partage à deux

Repris de Shopping List 1.1.1, spec section 6 : relais Cloudflare gratuit, chiffrement AES-256-GCM de bout en bout, appairage par QR sans compte, désactivé par défaut, aucune requête réseau sans appairage.

### 7.1 Fusion (nouvelle, `Sync.merge`, fonction pure, même résultat quel que soit le côté)

- Horloge hybride reprise de Shopping List : chaque modification prend `max(maintenant, plus grande horloge vue + 1)` ; `clock` garde la plus grande valeur vue. Le dépôt date la différence avant et après chaque modification locale (`Sync.stamp`).
- Entrées : union par `id` ; à `id` égal, le plus grand `updatedAt` gagne (l'entrée entière), puis l'ordre des contenus en départage.
- Suppression : gagne si `deletedAt` est postérieur au `updatedAt` de l'entrée, perd sinon (l'entrée revient, modifiée).
- Noms et devise : le dernier écrit gagne, champ par champ (`nameAt`, `currencyAt`).
- Une restauration par le Tool Manager pendant un partage est fusionnée comme une modification ancienne.

### 7.2 Relais

Dossier `relay/`, copié de Shopping List : Worker `split-relay` en TypeScript, un Durable Object SQLite par groupe, plan Workers Free. Même API (`GET`, `PUT` avec `If-Match` et 409, `DELETE` avec trace de 180 jours et 410), même jeton HMAC, mêmes limites (blob de 64 Kio, 60 requêtes par minute et 2 000 par jour et par groupe, suppression après 180 jours sans écriture). Seul le texte de `/` change ; les chemins restent `/v1/lists/…` (le code du tool est une copie). Déployé le 20 décembre sur le compte Cloudflare de Gauthier (le même que Shopping List) : `https://split-relay.shoppinglist-relay.workers.dev`.

### 7.3 Appairage et identité

- Code `split://v1?id=…&k=…&p=a` (identifiant de 16 octets, clé AES-256 de 32 octets, base64url ; `p` dit qui affiche le code, `a` si absent), affiché en QR (zxing core), lu avec `LightQrCodeScanner`.
- Le téléphone qui affiche le code garde son `me`. Celui qui scanne devient l'autre personne (`p` inversé) : s'il était la même personne, ses entrées locales changent de côté (`a` et `b` échangés) avant la fusion, pour que « j'ai payé » reste vrai. Ses noms reviennent aux valeurs par défaut et sa devise est datée à 0 : ceux du groupe gagnent. Aucune dépense n'est perdue. (Décision S3, 20 décembre : garder les noms échangés à la date 0 les mettait à égalité avec les noms par défaut du groupe, et les deux pouvaient finir en « Other ».)
- Code illisible, mauvaise clé ou groupe inconnu : rien ne change sur le téléphone qui scanne, ni son identité ni ses entrées.
- Écran Sharing, états, `SHOW CODE` / `SCAN` / `STOP` et leurs textes : comme Shopping List, « list » remplacé par « expenses ». STOP arrête le partage sur les deux téléphones ; chacun garde sa copie.
- Permissions : `INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA`.

### 7.4 Synchronisation

Identique à Shopping List (spec 6.4) : à l'ouverture et au retour au premier plan (30 s minimum entre deux lectures), environ 2 s après la dernière modification, au retour du réseau ; jamais de polling ; une tâche `LightWork` `share-sync` pour les modifications en attente. Mêmes lignes d'état, « list » remplacé par « expenses ».

## 8. Critères d'acceptation

**Balance**
- Étant donné une dépense 50/50 de 40,00 payée par moi, quand j'ouvre le flux, alors « Sam owes you €20.00 ».
- Étant donné une dépense « For the other » de 15,00 payée par Sam, alors « You owe Sam €15.00 ».
- Étant donné une dépense 50/50 de 0,03 payée par moi, alors la balance de 0,015 s'affiche « Sam owes you €0.01 » ; après un remboursement de 0,01 par Sam, « You're even. ».

**Ajout et édition**
- Étant donné l'écran d'ajout, quand le montant est vide ou à zéro, alors `SAVE` est inactif.
- Étant donné une entrée, quand je change son payeur, alors la balance est recalculée au retour au flux.
- Étant donné une entrée, quand je la supprime et confirme, alors elle disparaît et la balance est recalculée.

**Remboursement**
- Étant donné une balance non nulle, quand je touche `SETTLE` puis `SAVE` sans rien changer, alors « You're even. ».
- Étant donné une balance nulle, alors `SETTLE` n'apparaît pas.

**Stockage**
- Les données survivent à la fermeture du tool et à une sauvegarde puis restauration par le Tool Manager.
- Un `data.json` illisible est renommé `.bad` et le tool démarre vide.
- Sans partage, le tool fonctionne en mode avion et ne fait aucune requête.

**Partage**
- Étant donné A avec trois entrées et B avec deux, quand B scanne le code de A, alors les deux téléphones affichent les cinq entrées et des balances opposées (« you owe » d'un côté, « owes you » de l'autre, même montant).
- Étant donné une entrée modifiée sur A et supprimée plus tard sur B, après synchro, alors elle est supprimée des deux côtés.
- Étant donné A hors ligne, quand A ajoute une dépense puis retrouve le réseau, alors B la reçoit.
- Étant donné un partage actif, quand A touche STOP et confirme, alors B repasse à « Sharing: Off » à sa prochaine synchro et garde sa copie.

## 9. Cas limites

- Hors ligne : tout marche en local ; les modifications partent au retour du réseau.
- Caméra refusée : SCAN affiche « Camera access is needed to scan a code. ».
- Code illisible ou d'une autre app : refusé avec un message, données locales intactes.
- Libellé ou nom très long : tronqué à l'affichage sur une ligne.
- Flux long (plusieurs centaines d'entrées) : défilement fluide. Le blob tient dans 64 Kio : 2 000 entrées font environ 52 Ko (mesuré en S3, `BlobSizeTest`), grâce à des identifiants de 96 bits (16 caractères) et aux champs par défaut omis sur le relais.
- Deux téléphones qui se croient tous deux `a` (appairage par copie de DataStore en test) : à éviter, la balance serait inversée sur l'un.
- Accessibilité : contraste et tailles de cible des composants LightOS, pas de couleur porteuse de sens.

## 10. Non fonctionnel

- Confidentialité : aucune donnée personnelle hors du téléphone, sauf le blob chiffré du groupe sur le relais ; le relais ne voit ni la clé, ni les montants, ni les noms. Pas d'analytics, pas de log.
- Coût : plan Workers Free, sans carte bancaire.
- Performance : ouverture du flux sous 300 ms avec 500 entrées sur le LP3.
- Aucun tiret cadratin dans l'interface, la doc ou le code.

## 11. Questions ouvertes

Tranchées le 20 décembre 2026 : pavé numérique de Subscriptions pour le montant, « Expense » pour une dépense sans libellé.

- Faut-il masquer les entrées antérieures au dernier remboursement soldant la balance (backlog) ?

## 12. Stories

- **S0 Socle** (1) : clone du SDK Light 0.4.7, workflows de release retirés, AGENTS.md, spec.md, dépôt privé, projet Linear.
- **S1 Modèle, stockage et balance** (3) : `data.json`, dépôt, `Balance`, tests unitaires des règles 1 à 8 et 10. Critères : section 8, Balance et Stockage.
- **S2 Écrans** (5) : id `com.gauthierhien.split`, flux, ajout et édition, remboursement, réglages, sans partage. Critères : section 8, Ajout et édition, Remboursement. Test sur émulateur.
- **S3 Partage côté tool** (5) : copie de `share/` et des écrans Sharing, nouvelle fusion, identité `a` / `b` au scan, tests (SharingTest adapté, fusion). Critères : section 8, Partage, sur deux émulateurs avec le relais local.
- **S4 Relais** (2) : copie de `relay/`, tests, déploiement `split-relay` sur le compte de Gauthier, vrai `RELAY_URL`.
- **S5 Test LP3 et soumission** (3) : test à deux (émulateur et LP3), captures sans code réel, README, SUBMISSION.md. Dépôt public, tag et soumission seulement avec l'accord explicite de Gauthier.
