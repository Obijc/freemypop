# freemypop

Nettoyer un Freebox Player Pop en ADB, sans root, en gardant les mises à jour Free.

J'ai fait ça sur ma box et je n'ai rien trouvé de complet sur le sujet, alors je mets tout ici. Testé sur un Player Pop (fbx8am) sous Android TV 10, firmwares v10.5.46 et v10.5.69.

Ce projet n'a aucun lien avec Free. Rien ne touche au firmware et tout se défait (voir plus bas), mais vous modifiez votre box à vos risques.

## Avant / après

**Avant** : l'accueil Oqee, avec sa bannière de pub, les applis Free et dix applis partenaires imposées.

![Accueil Oqee d'origine](docs/images/avant-accueil-oqee.jpg)

**Après** : Free My TV en mode sombre, avec mes applis seulement, sur des tuiles pastel aux couleurs de chaque appli, et des recommandations tirées de mon serveur Jellyfin.

![Accueil Free My TV](docs/images/apres-accueil-freemytv.jpg)

**Écran de veille pour TV OLED** : l'heure sur fond noir, puis extinction au bout de quelques minutes.

![Écran de veille horloge sur fond noir](docs/images/apres-veille-oled.jpg)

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

Dans `config.properties`, j'utilise `language=fr`, `theme=dark` (toujours sombre au lieu de suivre le coucher du soleil), `tiles=light` (tuiles pastel teintées de la couleur de chaque marque, logo en couleur pleine) et `screensaver=clock` et `sleep_after_saver=3` (voir TV OLED).

Sur la télé, ouvrez Free My TV, puis Écran d'accueil, puis Free My TV, et acceptez la demande de débogage. L'appli passe par l'ADB de la box elle-même.

## Free TV au démarrage

À la fin de sa vérification, fbxupdater ouvre Free TV avec un nom de composant écrit en dur (`net.oqee.androidtv/.MainActivity`). La box démarre donc sur Free TV, même avec un autre accueil.

J'ai essayé deux façons de l'en empêcher, sans succès :

- **Désactiver ce composant de Free TV.** Android 10 refuse : `Shell cannot change component state`. Sans root, on peut désactiver une appli entière, mais pas un composant précis d'une autre appli.
- **Recompiler fbxupdater sans cette partie.** C'est une appli système privilégiée, signée par Free. Android refuse une version modifiée, et elle perdrait les droits `INSTALL_PACKAGES` et `RECOVERY`, donc justement la mise à jour du firmware qu'on veut garder.

Ça arrive aussi à chaque réveil : `com.google.android.tvrecommendations` relance fbxupdater dès que la box se rallume, ce qui est plutôt bien, puisque le firmware est ainsi vérifié souvent.

La solution retenue est dans le patch Free My TV. Au démarrage et à chaque réveil, Free My TV surveille l'écran toutes les 250 ms. Dès que fbxupdater a passé la main à Free TV, il remet l'accueil. Sur ma box, Free My TV revient 1,1 s après le lancement de Free TV, avant que celui-ci ait fini de s'afficher. On voit au plus un écran noir d'une seconde. Si on ouvre Free TV soi-même plus tard, on n'y touche pas.

## Applis

- **Netflix et Prime Video** sont déjà sur la box. J'ai fait `pm clear`, puis une mise à jour par le Play Store.
- **YouTube** : [TizenTube Cobalt](https://github.com/reisxd/TizenTubeCobalt) (`cobalt-arm.apk`). C'est l'interface YouTube TV d'origine, sans pub, avec SponsorBlock, et elle gère plusieurs comptes.
- **CANAL+** : voir la section suivante.
- **Jellyfin** vient du Play Store.

## CANAL+ : remplacer la version de Free

La CANAL+ installée d'office sur le Player Pop est celle que Free distribue avec la box. Elle ne fonctionne qu'avec un abonnement CANAL+ pris chez Free : elle passe par le compte Free (le service `fr.freebox.fbx8lc.canalsubscriptionservice` et la configuration partenaire de Free). Si votre abonnement CANAL+ est pris directement chez CANAL+, ou chez un autre opérateur, elle ne vous laisse pas regarder.

Il faut donc la remplacer par la CANAL+ standard, celle des autres box Android TV, qui accepte un compte CANAL+ classique. Le Play Store ne la propose pas sur le Player Pop (« Votre appareil n'est pas compatible avec cette version »). Je l'ai prise sur APKMirror :

1. Prenez la variante **« Android 8.0+ »** marquée « Supports Android TV » (c'est un `.apkm`, un zip de plusieurs APK).
2. Vérifiez la signature : `apksigner verify --print-certs base.apk` doit afficher `CN=CANAL PLUS, OU=CANAL PLUS, O=CANAL PLUS, L=PARIS`.
3. Installez-la par-dessus la version de Free :
   ```bash
   adb install-multiple -r base.apk split_config.armeabi_v7a.apk split_config.xhdpi.apk split_config.fr.apk
   ```

Les deux versions portent le même nom de paquet (`com.canal.android.canal`) et la même signature CANAL+, donc Android accepte la mise à jour. Depuis le firmware v10.5.69, la version de Free est dans `/system/app` et ne peut plus être désinstallée : la version standard s'installe simplement par-dessus, comme une mise à jour. Si vous revenez un jour à la version d'usine (`pm uninstall-system-updates` ou réinitialisation), c'est la CANAL+ de Free qui revient.

Attention : fbxupdater met la version de Free à jour quand elle est plus récente que celle installée (comparaison de `versionCode`). Si une nouvelle version Free dépasse la vôtre, elle remplacera la standard. Il suffit alors de réinstaller une CANAL+ standard plus récente de la même façon.

## Volume : n'avoir que celui de la télé

Par défaut, les touches volume de la télécommande Free règlent le volume de la box, en plus de celui de la télé. Le HDMI-CEC ne transmet pas le volume sur ce firmware : la box envoie bien les autres ordres CEC, mais jamais les touches volume. Android n'autorise pas une appli à les envoyer à sa place, car la permission `HDMI_CEC` est réservée au système.

La bonne solution est l'infrarouge. La télécommande Free sait envoyer le volume directement à la télé en infrarouge, grâce à l'assistant de Free (`fr.freebox.bleirlearner`, lancé avec `adb shell am start -n fr.freebox.bleirlearner/.FbxBleIrLearnerActivity`). La box ne reçoit alors plus les touches volume, et sa barre de volume n'apparaît plus.

Piège avec une LG : la Magic Remote passe par le Bluetooth, et n'envoie en infrarouge que certaines touches. Quand l'assistant n'a rien capté pour Volume −, il réutilise le dernier signal reçu, celui de Volume +, et « − » monte le son. J'ai vu dans les journaux que tous les signaux captés étaient `adresse 0x04, commande 0x02` (Volume +). La parade :

1. Désappairez la Magic Remote : maintenez Accueil + Retour environ 5 secondes, jusqu'à ce que la LED clignote. Elle repasse alors en infrarouge.
2. Faites l'apprentissage manuel : un appui sur Volume +, puis un appui sur Volume −, télécommande LG pointée vers la box.
3. Réappairez la Magic Remote : pointez-la vers la télé et appuyez sur la molette.

Mettez ensuite le volume de la box au maximum pour ne pas atténuer le son : `adb shell media volume --stream 3 --set 15`.

Il existe aussi une variante réseau dans le patch Free My TV, pour les télés LG (`lg_tv=<IP de la télé>`). Free My TV repère chaque cran de volume de la box, envoie le même cran à la télé par son API webOS, puis remet la box en place. Ça fonctionne, mais la barre de volume de la box s'affiche brièvement à chaque appui. Le message d'enregistrement webOS vient de [aiowebostv](https://github.com/home-assistant-libs/aiowebostv) (Home Assistant, Apache 2.0), avec le même repli non signé pour les télés de 2025 et plus, qui refusent l'ancienne signature (« blacklisted certificate »).

## TV OLED

Mettez `screensaver=clock` dans le `config.properties` de Free My TV avant de compiler : l'écran de veille n'affiche alors que l'heure, la date et la météo, en gris sur fond noir, avec un léger déplacement continu pour qu'aucun pixel ne reste allumé au même endroit.

Attention à la mise en veille. Si c'est Android qui endort la box (réglage `sleep_timeout`), la télécommande ne la réveille plus, et il faut la débrancher. La télécommande ne sait réveiller la box que si elle a été mise en veille par le bouton marche. J'ai donc coupé la veille automatique d'Android. Avec `sleep_after_saver=3` dans `config.properties`, Free My TV simule lui-même un appui sur le bouton marche 3 min après le début de l'écran de veille.

`./scripts/oled.sh <IP>` règle ensuite les délais :
- l'horloge sur fond noir après 1 min sans télécommande ;
- la veille automatique d'Android coupée (y compris la veille forcée après 4 h, qui a le même défaut).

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
- aiowebostv (Apache 2.0) pour le message d'enregistrement webOS.

Licence MIT.
