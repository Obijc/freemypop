# freemypop

Nettoyer un Freebox Player Pop en ADB, sans root, en gardant les mises à jour Free.

J'ai fait ça sur ma box et je n'ai rien trouvé de complet sur le sujet, alors je mets tout ici. Testé sur un Player Pop (fbx8am) sous Android TV 10, firmwares v10.5.46 et v10.5.69.

Ce projet n'a aucun lien avec Free. Rien ne touche au firmware et tout se défait (voir plus bas), mais vous modifiez votre box à vos risques.

## Avant / après

**Avant** : l'accueil Oqee, avec sa bannière de pub, les applis Free et dix applis partenaires imposées.

![Accueil Oqee d'origine](docs/images/avant-accueil-oqee.jpg)

**Après** : Free My TV, mis en page comme un Apple TV. Une image plein écran avec le titre et un bouton Lire, tirés des derniers ajouts de mon serveur Jellyfin, et en bas la barre des applis : Free TV, Jellyfin, Netflix, YouTube et Prime Video. Les deux boutons en haut à droite ouvrent les appareils Bluetooth et les réglages.

![Accueil Free My TV](docs/images/apres-accueil-freemytv.jpg)

**Écran de veille pour TV OLED** : l'heure, la date et la météo en gris sur fond noir, avec un léger déplacement pour qu'aucun pixel ne reste allumé au même endroit. Puis un écran noir, et enfin la veille.

![Écran de veille horloge sur fond noir](docs/images/apres-veille-oled.jpg)

## Résultat

- L'accueil Oqee est remplacé par Free My TV, dans la version de ce dépôt (dossier `freemytv`).
- Apple TV, Paramount+, Disney+, HBO Max, france.tv, M6+, TF1+, RMC BFM Play et L'Aktu disparaissent, et Free ne les remet plus.
- La télémétrie Free (`fbxstats`) est coupée.
- Free TV, la TNT, la télécommande, Chromecast et la recherche vocale marchent comme avant.
- Les mises à jour du firmware continuent d'arriver.
- Tout se règle depuis la télé : appareils Bluetooth, comptes Jellyfin, boutons de la télécommande, entrées HDMI de la télé LG.

## Le problème avec fbxupdater

`fr.freebox.fbx8lc.fbxupdater` s'occupe à la fois du firmware et des applis partenaires. Les deux sont listés dans le même fichier signé (`release.json`), servi par le même serveur. Si on le désactive, on n'a plus de patchs. Si on bloque son serveur par DNS, pareil.

En décompilant l'APK, on voit qu'il réinstalle une appli dans deux cas seulement : elle est absente, ou son `versionCode` est plus petit que celui de la liste. Il ne vérifie jamais la signature.

J'installe donc des leurres : des APK vides, avec le même nom de paquet et le `versionCode` maximal (2147483647). fbxupdater les croit à jour et passe son chemin. Plus de téléchargement, plus d'écran « Mise à jour des applications ».

Depuis le firmware v10.5.69 (décembre 2026), Free met la plupart de ces applis directement dans l'image système (`/system/app`). Pour celles-là, un leurre ne s'installe plus. `nettoyer.sh` le détecte et les désactive à la place. Le résultat est le même : désactivées, elles restent « présentes » pour fbxupdater, qui ne les réinstalle pas et peut tout au plus les mettre à jour en silence.

Trois des applis sont des applis système (TF1+, la tuile Disney+, `fbxstats`). Pour elles, un leurre est impossible, puisqu'Android refuse une signature différente. Je les désactive : elles restent installées et à jour, donc fbxupdater ne s'en occupe pas.

Autre chose : fbxupdater ne démarre pas tout seul. C'est l'accueil qui le lance à chaque démarrage, avec `com.android.tv.action.FORCE_LAUNCH_ON_BOOT`. Si on change d'accueil sans s'en occuper, la box ne reçoit plus le firmware. Free My TV fait ce lancement. Il ramène aussi l'accueil à la fin, parce que fbxupdater termine en ouvrant Free TV.

Les détails, avec les extraits de code et de journaux, sont dans [docs/fbxupdater.md](docs/fbxupdater.md).

## Installation

Il faut `adb` sur un ordinateur du même réseau. Pour compiler, il faut aussi un JDK 17 et les build-tools Android.

Sur la box, allez dans Paramètres, puis Préférences de l'appareil, puis À propos. Appuyez 7 fois sur « Build ». Ensuite, dans Options pour les développeurs, activez « Débogage USB ».

```bash
adb connect <IP>:5555          # accepter sur la télé, cocher « Toujours autoriser »
./scripts/leurres.sh           # compile les leurres dans out/leurres
./scripts/nettoyer.sh <IP>     # sauvegarde l'état puis nettoie
```

Ensuite, Free My TV :

```bash
cd freemytv
cp config.example.properties config.properties   # à adapter, voir les commentaires dedans
./build.sh
adb install -r FreeMyTV.apk
```

Sur la télé, ouvrez Free My TV, puis Écran d'accueil, puis Free My TV, et acceptez la demande de débogage. L'appli passe par l'ADB de la box elle-même, c'est ce qui lui permet de couper des applis, de lancer fbxupdater et de mettre la box en veille.

Ce que j'utilise dans `config.properties` : `language=fr`, `theme=dark`, `layout=topshelf`, `tiles=graphite`, `screensaver=dvd`, `sleep_after_saver=10` et `idle_home=3` (voir Veille et TV OLED).

### Les logos

Les logos officiels des applis sont des marques déposées : je ne les mets pas dans ce dépôt. Pour des tuiles graphite avec le vrai logo en couleur, déposez des PNG détourés (fond transparent) dans `freemytv/app/assets/logos/`, nommés `freetv.png`, `jellyfin.png`, `netflix.png`, `prime.png`, `youtube.png` et `youtube-dark.png`, avant de compiler. Sans eux, la tuile reprend la bannière que l'appli fournit à Android TV, ou à défaut son icône.

## L'interface

Free My TV vient d'un projet libre du même nom (voir les crédits). Voici ce que j'y ai changé pour la Freebox.

**Mise en page façon Apple TV.** Avec `layout=topshelf`, le haut de l'écran est une image plein écran avec son titre et un bouton Lire. Elle change toutes les dix secondes, et la barre des applis reste en bas, sur des tuiles graphite. Avec `layout=cards`, on garde les onglets et les cartes d'origine.

**Bannière « Pour vous » avec Jellyfin.** Elle montre ce que chaque compte est en train de regarder et les prochains épisodes, puis les derniers ajouts. On ajoute les comptes depuis la télé, dans les réglages de l'accueil : Free My TV affiche un code, on le valide dans Jellyfin avec Quick Connect, et chaque compte garde son propre jeton. Aucune clé d'administration n'est nécessaire, et rien de secret n'est compilé dans l'appli. Sans compte, la bannière affiche les tendances TMDB.

**Appareils Bluetooth.** Le bouton en haut à droite ouvre un panneau qui liste les casques et manettes déjà associés. OK sur l'un d'eux le connecte ou le déconnecte, sans passer par les réglages d'Android. Android 10 ne laisse pas une appli le faire proprement : Free My TV appelle les méthodes cachées du profil Bluetooth, et ouvre les réglages seulement si ça échoue. Le bouton « Associer un nouvel appareil » ouvre l'appairage d'Android. La télécommande Free est affichée mais ne se déconnecte jamais.

**Boutons de la télécommande.** Les cinq boutons de la télécommande Free (Netflix, Prime Video, CANAL+, Disney+ et Free TV) peuvent ouvrir une autre appli. Le choix se fait dans les réglages, en appuyant sur le bouton voulu.

**Entrées de la télé LG.** Avec `lg_tv=<IP>`, les entrées HDMI de la télé LG apparaissent à côté des applis. On passe de la box à une console sans reprendre la télécommande de la télé.

**Plein écran 4K.** L'accueil est dessiné en 1920 × 1080, y compris les images du haut.

## Free TV au démarrage

À la fin de sa vérification, fbxupdater ouvre Free TV avec un nom de composant écrit en dur (`net.oqee.androidtv/.MainActivity`). La box démarre donc sur Free TV, même avec un autre accueil.

J'ai essayé deux façons de l'en empêcher, sans succès :

- **Désactiver ce composant de Free TV.** Android 10 refuse : `Shell cannot change component state`. Sans root, on peut désactiver une appli entière, mais pas un composant précis d'une autre appli.
- **Recompiler fbxupdater sans cette partie.** C'est une appli système privilégiée, signée par Free. Android refuse une version modifiée, et elle perdrait les droits `INSTALL_PACKAGES` et `RECOVERY`, donc justement la mise à jour du firmware qu'on veut garder.

Ça arrive aussi à chaque réveil : `com.google.android.tvrecommendations` relance fbxupdater dès que la box se rallume, ce qui est plutôt bien, puisque le firmware est ainsi vérifié souvent.

La solution retenue est dans Free My TV. Au démarrage et à chaque réveil, Free My TV surveille l'écran toutes les 250 ms. Dès que fbxupdater a passé la main à Free TV, il remet l'accueil. Sur ma box, Free My TV revient 1,1 s après le lancement de Free TV, avant que celui-ci ait fini de s'afficher. On voit au plus un écran noir d'une seconde. Si on ouvre Free TV soi-même plus tard, on n'y touche pas.

Un défaut est apparu à l'usage : après un réveil, fbxupdater n'est au premier plan que pendant moins de 100 ms avant de passer la main à Free TV, et la surveillance, qui regarde l'écran toutes les 250 ms, le rate de temps en temps. Free TV restait alors affiché, et la télé s'allumait sur Free TV. Désormais, pendant les 40 secondes qui suivent un réveil, tout Free TV au premier plan est renvoyé vers l'accueil, sans attendre d'avoir vu fbxupdater. Passé ce délai, l'ancienne règle s'applique, pour ne pas gêner quelqu'un qui ouvre Free TV exprès.

## Applis

- **Netflix et Prime Video** sont déjà sur la box. J'ai fait `pm clear`, puis une mise à jour par le Play Store.
- **YouTube** : [TizenTube Cobalt](https://github.com/reisxd/TizenTubeCobalt) (`cobalt-arm.apk`). C'est l'interface YouTube TV d'origine, sans pub, avec SponsorBlock, et elle gère plusieurs comptes.
- **CANAL+** : voir la section suivante.
- **Jellyfin** vient du Play Store.
- **Replay de Free TV** : pour le replay de France 2, TF1, M6 ou RMC, Free TV ouvre les applis france.tv (`fr.francetv.pluzz`), TF1+ (`fr.tf1.mytf1.free`), M6+ (`fr.m6.m6replay.free`) et RMC BFM Play (`com.nextinteractive.rmcbfmplay.tv.free`). Si elles sont désactivées, le replay de ces chaînes ne s'ouvre pas, alors que celui de CANAL+, qui ouvre son appli, marche. Elles restent donc actives. Sur une box déjà nettoyée par une version précédente, relancez `./scripts/nettoyer.sh <IP>` : il retire leurs leurres et les réactive. Ces quatre applis et CANAL+ couvrent tous les replays externes de Free TV (liste des chaînes : `https://api.oqee.net/api/v6/service_plan`, champ `replay.deeplink`), les autres se lisent dans Free TV. Free My TV les protège : il ne les désactive jamais, et les réactive à chaque démarrage de la box et à chaque mise à jour si quelque chose les a coupées. TF1+ demande un compte.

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

Ce réglage ne tient pas tout seul. Quand la télé ne répond plus en CEC, par exemple quand elle est éteinte, la télécommande envoie aussi Volume − à la box en Bluetooth. Le journal d'Android le montre : `adjustSuggestedStreamVolume(... dir:ADJUST_LOWER ...) from android/WindowManager`. Volume + bute à 15 alors que Volume − descend, donc le volume de la box ne fait que baisser au fil des jours. Le symptôme est trompeur : Jellyfin devient muet, alors que Free TV et CANAL+ gardent le son. Leur son Dolby part tel quel vers la télé sans passer par le volume de la box, alors que la box décode elle-même celui de Jellyfin (AAC). La garde Home Assistant (plus bas) remet la box à 15 chaque minute.

Il existe aussi une variante réseau dans Free My TV, pour les télés LG (`lg_tv=<IP de la télé>`). Free My TV repère chaque cran de volume de la box, envoie le même cran à la télé par son API webOS, puis remet la box en place. Ça fonctionne, mais la barre de volume de la box s'affiche brièvement à chaque appui. Le message d'enregistrement webOS vient de [aiowebostv](https://github.com/home-assistant-libs/aiowebostv) (Home Assistant, Apache 2.0), avec le même repli non signé pour les télés de 2025 et plus, qui refusent l'ancienne signature (« blacklisted certificate »).

## Veille et TV OLED

Ce que fait la box, une fois réglée :

1. Au bout de 3 minutes sans touche et sans lecture, sur l'accueil comme dans n'importe quelle appli, l'écran de veille affiche le logo DVD des lecteurs de salon (`screensaver=dvd`). Il rebondit sur les quatre bords et change de couleur à chaque rebond. Tout le reste est noir : sur un OLED, un pixel noir est éteint, donc la dalle ne s'use pas. Le logo qui bouge montre aussi d'un coup d'œil que la télé est allumée, alors qu'un écran noir ne permet pas de distinguer une télé en veille d'une télé éteinte.
2. 10 minutes plus tard (`sleep_after_saver=10`), Free My TV éteint la télé et met la box en veille par le bouton marche.
3. Un appui sur la télécommande rallume la télé et la box, et une touche pendant le logo ramène l'écran où on en était.

Variante : `screensaver=clock` affiche l'heure sur fond noir, puis un écran noir après `clock_minutes`.

**Pourquoi le bouton marche et pas la veille d'Android.** Si c'est Android qui endort la box (réglage `sleep_timeout`), la télécommande ne la réveille plus, et il faut la débrancher. La télécommande ne sait réveiller la box que si elle a été mise en veille par le bouton marche. J'ai donc coupé la veille automatique d'Android, y compris la veille forcée après 4 h qui a le même défaut.

`./scripts/oled.sh <IP>` règle ces délais : l'écran de veille d'Android à 10 min (en secours, le logo de Free My TV passe avant), la veille automatique d'Android coupée.

**Applis qui gardent l'écran allumé.** Jellyfin, par exemple, demande à Android de ne pas éteindre l'écran, même quand la lecture est en pause ou qu'on n'a rien lancé. Dans ce cas l'écran de veille ne démarre jamais, et un menu fixe reste affiché des heures sur la dalle. Avec `idle_home=3`, Free My TV vérifie toutes les 30 secondes : si personne n'a touché la télécommande depuis 3 minutes et qu'aucune appli n'a lu de son ni de vidéo depuis 3 minutes, il pose le logo DVD par-dessus l'appli. Une touche ramène exactement le même écran, vidéo en pause comprise, et cette touche n'atteint pas l'appli.

Ce logo n'est pas un écran de veille d'Android, mais une fenêtre du service d'accessibilité de Free My TV (`DvdOverlay`). Un écran de veille d'Android arrête l'appli du dessous, et Jellyfin oublie le compte dès qu'il est arrêté : à la première touche, il revenait à « Qui regarde ? » et la vidéo en pause était perdue. Sous une simple fenêtre, l'appli ne remarque rien. L'écran de veille d'Android reste en secours, à 10 min.

Une lecture en cours n'est pas interrompue : le test regarde ce qui joue réellement, pas seulement l'inactivité. Et l'écran « épisode suivant » qui suit une lecture a lui aussi droit à ses 3 minutes. Dans une première version, la garde ne comptait que le temps depuis le dernier appui sur la télécommande. Comme personne n'y touche pendant un épisode, elle renvoyait à l'accueil dès la fin de l'épisode, et on aurait dit que Jellyfin avait planté.

Pour comprendre ensuite pourquoi la veille ne s'est pas déclenchée, la garde note chaque vérification (inactivité, appli au premier plan, son en cours, état de la session média) dans `/sdcard/freemytv-veille.log`. Le fichier garde les 300 dernières lignes.

**Télé LG qui reste allumée.** Il arrive que la box s'endorme sans que la télé s'éteigne : l'ordre HDMI-CEC se perd. Avec `lg_tv=<IP>`, Free My TV demande donc d'abord à la télé de s'éteindre par son API réseau, puis appuie sur le bouton marche de la box. Le CEC reste là en secours.

**La veille profonde de Free.** Dès que la télé est éteinte, la box coupe son Wi-Fi, et le firmware programme une mise en sommeil 10 minutes plus tard (les journaux parlent de « Posting sleeping in 10 minutes »). Plus d'ADB, plus de Wake-on-LAN : seule la télécommande la réveille, en environ une seconde. Je n'ai pas trouvé de moyen de l'empêcher sans root (la propriété `persist.sys.hdmi.keep_awake` existe mais le shell ne peut pas la modifier). Comme l'économie d'énergie est minime et que le réveil reste rapide, je n'ai pas insisté.

**Si la télé s'allume mais n'affiche rien.** Ça m'est arrivé plusieurs fois : la télé s'allume bien avec la télécommande de la box, mais elle indique qu'il n'y a pas de signal, et seul un débranchement de la box règle le problème. Les journaux d'Android disparaissent au redémarrage, donc je n'ai pas pu remonter jusqu'à la cause. Ce que j'ai observé au réveil : fbxupdater prend l'écran en premier (c'est lui qui est au premier plan 2 secondes après), pendant que la sortie HDMI se rallume. Je soupçonne une collision entre les deux, sans pouvoir le prouver. Pour pouvoir comparer un bon réveil et un mauvais, Free My TV écrit désormais, 2, 10, 30 et 90 secondes après chaque réveil, l'état de la sortie HDMI dans `/sdcard/freemytv-reveil.log` (détection de la télé, mode d'affichage, HDCP, image coupée ou non, appli au premier plan, motif du dernier réveil). Si ça se reproduit, la box est joignable par ADB tant qu'elle est allumée :

```bash
adb -s <IP>:5555 shell cat /sdcard/freemytv-reveil.log
```

Pour que la télé s'éteigne avec la box, il faut activer le HDMI-CEC sur la télé. Sur une LG récente : Paramètres, puis Tous les paramètres, puis Général, puis Appareils, puis Paramètres HDMI. Activez « SIMPLINK (HDMI-CEC) » et « Synchronisation de la mise sous tension automatique ». Chez Samsung, ça s'appelle Anynet+.

Une des raisons pour lesquelles l'ordre CEC se perd : la box n'éteint la télé que si elle est la « source active ». Si c'est la télé qui s'allume en premier, elle réveille la box (`WAKE_REASON_HDMI`), mais la box ne devient pas source active, et en s'endormant elle laisse la télé allumée. Le journal affiche alors `onStandby no send <Standby> with mAutoTvOff=true wasActiveSource=false`.

## Garde avec Home Assistant

[`home-assistant/pop_garde.yaml`](home-assistant/pop_garde.yaml) est un package Home Assistant, en complément de Free My TV. Il passe par l'intégration « Android TV » (ADB) de la box et l'intégration de la télé (webOS pour une LG) :
- chaque minute, il remet le volume de la box à 15 s'il a baissé ;
- en secours, si la box est toujours en écran de veille au bout de 20 min (Free My TV la met normalement en veille avant, voir plus haut), il appuie sur la touche marche, jamais pendant une lecture, puis éteint la télé si elle est sur l'entrée de la box ;
- si la télé reste 2 min sur l'entrée de la box alors que la box dort, il éteint la télé ;
- après 20 min de pause, il met la box en veille.

Un piège avec `androidtv.adb_command` : l'attribut `adb_response` garde l'ancienne réponse quand une commande n'affiche rien. La commande se termine donc toujours par `verif <heure>`, et la règle ignore toute réponse de plus de 60 s. Sans ça, une vieille réponse « veille » peut éteindre la télé en plein film.

## À savoir

- Ne retirez pas `com.google.android.tvrecommendations`. Il fournit `com.android.tv.notifications`, et l'accueil Oqee plante en boucle sans lui (écran noir).
- Gardez `fbxservices` (abonnements Netflix et Disney passés par Free), `externalauth`, `canalsubscriptionservice`, les `com.nes.*` (télécommande), ainsi que `droidlogic`, Amlogic et `dtvkit` (image, son, TNT).
- Jellyfin plante parfois (bug de focus de l'appli, `IllegalArgumentException` dans `FocusFinder`) : la box retombe alors sur l'accueil, ce qui ressemble à un réveil tout seul. Gardez Jellyfin à jour.
- Le Play Store plante s'il est ouvert directement sur une fiche. Faites `pm clear com.android.vending`, ouvrez-le une fois, puis ouvrez la fiche.
- En veille, la box coupe son Wi-Fi. Plus d'ADB, et le Wake-on-LAN ne marche pas : il faut la télécommande.
- **Xbox.** L'appli Android de la Xbox refuse de démarrer sur une télé (« Unsupported device type: Tv ») et le Play Store ne la propose pas. J'ai aussi essayé Xbox Cloud Gaming dans une WebView : le flux reste bloqué vers 1200 × 700 et le décodeur finit en erreur. Je l'ai retiré. Moonlight (le client de streaming de jeux de Sunshine / GeForce Experience) s'installe sans problème.
- `pm uninstall -k` garde les données. Faites un `pm clear` derrière si vous voulez repartir de zéro.

## Revenir en arrière

Dans Free My TV, ouvrez Écran d'accueil, puis choisissez « D'origine ». Ensuite, lancez `./scripts/restaurer.sh <IP>`. Le script retire les leurres et remet tout le reste. Au démarrage suivant, fbxupdater réinstalle ses applis.

## Crédits

- [Free My TV](https://github.com/simbasjungles/free-my-tv) (MIT) pour l'accueil. Le dossier `freemytv` en est une version modifiée : traduction française, mise en page Apple TV, tuiles graphite, panneau Bluetooth, comptes Jellyfin par Quick Connect, boutons de la télécommande Free, entrées de la télé LG, gestion de la veille. La licence d'origine est conservée dans `freemytv/LICENSE`.
- [TizenTube Cobalt](https://github.com/reisxd/TizenTubeCobalt) pour YouTube.
- [aiowebostv](https://github.com/home-assistant-libs/aiowebostv) (Apache 2.0) pour le message d'enregistrement webOS.

Licence MIT.
