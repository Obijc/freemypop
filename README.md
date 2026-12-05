# freemypop

Nettoyer un Freebox Player Pop en ADB, sans root, en gardant les mises à jour Free.

J'ai fait ça sur ma box et je n'ai rien trouvé de complet sur le sujet, alors je mets tout ici. Testé sur un Player Pop (fbx8am) sous Android TV 10, firmwares v10.5.46 et v10.5.69.

Ce projet n'a aucun lien avec Free. Rien ne touche au firmware et tout se défait (voir plus bas), mais vous modifiez votre box à vos risques.

## Résultat

- L'accueil Oqee est remplacé par [Free My TV](https://github.com/simbasjungles/free-my-tv), avec le patch Freebox de ce dépôt.
- Apple TV, Paramount+, Disney+, HBO Max, france.tv, M6+, TF1+, RMC BFM Play et L'Aktu disparaissent, et Free ne les remet plus.
- La télémétrie Free (`fbxstats`) est coupée.
- Free TV, la TNT, la télécommande, Chromecast et la recherche vocale marchent comme avant.
- Les mises à jour du firmware continuent d'arriver.

## Le problème avec fbxupdater

`fr.freebox.fbx8lc.fbxupdater` s'occupe à la fois du firmware et des applis partenaires. Les deux sont listés dans le même fichier signé (`release.json`), servi par le même serveur. Si on le désactive, on n'a plus de patchs. Si on bloque son serveur par DNS, pareil.

En décompilant l'APK, on voit qu'il réinstalle une appli dans deux cas seulement : elle est absente, ou son `versionCode` est plus petit que celui de la liste. Il ne vérifie jamais la signature.

J'installe donc des leurres : des APK vides, avec le même nom de paquet et le `versionCode` maximal (2147483647). fbxupdater les croit à jour et passe son chemin. Plus de téléchargement, plus d'écran « Mise à jour des applications ».

Depuis le firmware v10.5.69 (décembre 2026), Free met la plupart de ces applis directement dans l'image système (`/system/app`). Pour celles-là, un leurre ne s'installe plus. `nettoyer.sh` le détecte et les désactive à la place. Le résultat est le même : désactivées, elles restent « présentes » pour fbxupdater, qui ne les réinstalle pas et peut tout au plus les mettre à jour en silence.

Trois des applis sont des applis système (TF1+, la tuile Disney+, `fbxstats`). Pour elles, un leurre est impossible, puisqu'Android refuse une signature différente. Je les désactive : elles restent installées et à jour, donc fbxupdater ne s'en occupe pas.

Autre chose : fbxupdater ne démarre pas tout seul. C'est l'accueil qui le lance à chaque démarrage, avec `com.android.tv.action.FORCE_LAUNCH_ON_BOOT`. Si on change d'accueil sans s'en occuper, la box ne reçoit plus le firmware. Le patch Free My TV fait ce lancement. Il ramène aussi l'accueil à la fin, parce que fbxupdater termine en ouvrant Free TV.

Les détails, avec les extraits de code et de journaux, sont dans [docs/fbxupdater.md](docs/fbxupdater.md).

## Installation

Il faut `adb` sur un ordinateur du même réseau. Pour compiler, il faut aussi un JDK 17 et les build-tools Android.

Sur la box, allez dans Paramètres, puis Préférences de l'appareil, puis À propos. Appuyez 7 fois sur « Build ». Ensuite, dans Options pour les développeurs, activez « Débogage USB ».

```bash
adb connect <IP>:5555          # accepter sur la télé, cocher « Toujours autoriser »
./scripts/leurres.sh           # compile les leurres dans out/leurres
./scripts/nettoyer.sh <IP>     # sauvegarde l'état puis nettoie
```

Free My TV avec le patch :

```bash
git clone https://github.com/simbasjungles/free-my-tv && cd free-my-tv
git checkout $(cat ../freemypop/patches/BASE_COMMIT)
git apply ../freemypop/patches/freemytv-freebox.patch
./build.sh                     # le premier lancement crée config.properties
adb install -r FreeMyTV.apk
```

Sur la télé, ouvrez Free My TV, puis Écran d'accueil, puis Free My TV, et acceptez la demande de débogage. L'appli passe par l'ADB de la box elle-même.

## Applis

- **Netflix et Prime Video** sont déjà sur la box. J'ai fait `pm clear`, puis une mise à jour par le Play Store.
- **YouTube** : [TizenTube Cobalt](https://github.com/reisxd/TizenTubeCobalt) (`cobalt-arm.apk`). C'est l'interface YouTube TV d'origine, sans pub, avec SponsorBlock, et elle gère plusieurs comptes.
- **CANAL+** : le Play Store refuse (« appareil non compatible »). J'ai pris la variante « Android 8.0+ » sur APKMirror. Vérifiez qu'elle est signée `CN=CANAL PLUS`, puis installez-la avec `adb install-multiple base.apk split_config.armeabi_v7a.apk split_config.xhdpi.apk split_config.fr.apk`.
- **Jellyfin** vient du Play Store.

## TV OLED

Mettez `screensaver=clock` dans le `config.properties` de Free My TV avant de compiler : l'écran de veille n'affiche alors que l'heure, la date et la météo, en gris sur fond noir, avec un léger déplacement continu pour qu'aucun pixel ne reste allumé au même endroit.

`./scripts/oled.sh <IP>` règle ensuite les délais :
- l'horloge sur fond noir après 1 min sans télécommande ;
- la veille de la box 3 min plus tard ;
- une veille forcée au bout de 4 h, même si une vidéo tourne.

Pour que la télé s'éteigne avec la box, il faut activer le HDMI-CEC sur la télé. Sur une LG récente : Paramètres, puis Tous les paramètres, puis Général, puis Appareils, puis Paramètres HDMI. Activez « SIMPLINK (HDMI-CEC) » et « Synchronisation de la mise sous tension automatique ». Chez Samsung, ça s'appelle Anynet+.

## À savoir

- Ne retirez pas `com.google.android.tvrecommendations`. Il fournit `com.android.tv.notifications`, et l'accueil Oqee plante en boucle sans lui (écran noir).
- Gardez `fbxservices` (abonnements Netflix et Disney passés par Free), `externalauth`, `canalsubscriptionservice`, les `com.nes.*` (télécommande), ainsi que `droidlogic`, Amlogic et `dtvkit` (image, son, TNT).
- Le Play Store plante s'il est ouvert directement sur une fiche. Faites `pm clear com.android.vending`, ouvrez-le une fois, puis ouvrez la fiche.
- En veille, la box coupe son Wi-Fi. Plus d'ADB, et le Wake-on-LAN ne marche pas : il faut la télécommande.
- `pm uninstall -k` garde les données. Faites un `pm clear` derrière si vous voulez repartir de zéro.

## Revenir en arrière

Dans Free My TV, ouvrez Écran d'accueil, puis choisissez « D'origine ». Ensuite, lancez `./scripts/restaurer.sh <IP>`. Le script retire les leurres et remet tout le reste. Au démarrage suivant, fbxupdater réinstalle ses applis.

## Crédits

- Free My TV (MIT) pour l'accueil : ce dépôt n'en contient qu'un patch.
- TizenTube Cobalt pour YouTube.

Licence MIT.
