# Comment fonctionne `fbxupdater` (Player Pop, firmware v10.5.46)

Analyse de `/system/priv-app/FbxUpdater/FbxUpdater.apk` (version 1.0.4), décompilé avec jadx.

## Rôle

- Paquet système privilégié avec les droits `INSTALL_PACKAGES`, `DELETE_PACKAGES`, `RECOVERY` et `REBOOT`.
- Serveur : `http://fbx8lc-firmware.proxad.net/firmwares/<Build.DEVICE>/<Build.PRODUCT>`, qui sert `release.json`, signé (`release.sign`, SHA256withRSA).
- `release.json` contient en même temps :
  - `versionCode` et `systemImgFingerPrint` : l'image système ;
  - `packages[]` : `name`, `versionCode`, `file`, `sha256` et `label` de chaque appli ;
  - `uninstall[]` : les applis à retirer, éventuellement pour une version précise (`*` accepté).
- Le firmware passe par le service de mise à jour système (`com.google.android.tungsten.setupwraith/com.android.systemupdateservice.SystemUpdateService`), avec des statuts `automatic`, `recommended`, `mandatory`, etc.

**Conséquence** : un seul serveur et un seul fichier pour tout. Bloquer les applis par DNS revient aussi à bloquer le firmware.

## La décision d'installer (`UpdateService.outdatedFbxAppsList`)

```java
PackageInfo pi = pm.getPackageInfo(pkg.name, 0);
if (pi.versionCode < pkg.versionCode) -> OUTDATED (installé)
else                                   -> OK
catch NameNotFoundException            -> NOT INSTALLED (installé)
```

Il n'y a aucun contrôle de signature à cette étape. Un paquet présent avec un `versionCode` supérieur ou égal est jugé « OK ». Une appli désactivée (`pm disable-user`) reste « présente », alors qu'une appli retirée avec `pm uninstall --user 0` est vue « NOT INSTALLED » et revient.

Exemple de journal, avec les leurres en place :

```
UpdateService: com.disney.disneyplus :
UpdateService: .... current version : 2147483647 vs 1784833110
UpdateService: .... OK
```

## Quand il tourne

- `UpdaterActivity` déclare l'action `com.android.tv.action.FORCE_LAUNCH_ON_BOOT`. L'**accueil** la lance à chaque démarrage, comme le font les accueils Android TV de Google.
- `boxReady` est un statique : un seul passage par vie du processus.
- La préférence `knownupdate` mémorise la dernière version traitée.
- En fin de passage, il ouvre `net.oqee.androidtv/.MainActivity` (Free TV).

Si on remplace l'accueil Oqee sans relancer cette action, l'outil ne tourne plus, et la box ne reçoit plus de firmware. C'est ce que corrige `forceLaunchOnBoot()` dans le patch Free My TV.

## Paquets livrés par `release.json` (décembre 2026)

| Paquet | Type | Traitement freemypop |
|---|---|---|
| com.apple.atve.androidtv.appletv, com.cbs.ca, com.disney.disneyplus, com.wbd.stream, fr.free.aktu | applis tierces | leurre |
| fr.freebox.disneypluslauncher, fr.freebox.fbxstats | système | désactivé |
| fr.francetv.pluzz, fr.tf1.mytf1.free, fr.m6.m6replay.free, com.nextinteractive.rmcbfmplay.tv.free | replay (france.tv, TF1+, M6+, RMC BFM Play) | gardé : Free TV les ouvre pour le replay de ces chaînes |
| com.canal.android.canal | appli tierce | gardé : version générique installée par-dessus |
| net.oqee.androidtv, net.oqee.launcher, fr.freebox.fbxservices, fr.freebox.fbx8am.externalauth, fr.freebox.fbx8lc.canalsubscriptionservice, fr.freebox.fbx8lc.fbxdiags | système Free | gardé, mis à jour par Free |
