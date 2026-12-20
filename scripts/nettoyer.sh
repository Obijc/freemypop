#!/usr/bin/env bash
# Nettoie un Freebox Player Pop en ADB, sans root. Usage : ./scripts/nettoyer.sh <IP_DE_LA_BOX>
# Lancer ./scripts/leurres.sh avant. Tout est réversible : ./scripts/restaurer.sh
set -uo pipefail
cd "$(dirname "$0")/.."
IP="${1:?usage: $0 <IP_DE_LA_BOX>}"
adb connect "$IP:5555" >/dev/null
A() { adb -s "$IP:5555" "$@"; }
[ "$(A shell getprop ro.product.device | tr -d '\r')" = "fbx8am" ] || { echo "Ce n'est pas un Player Pop (fbx8am)."; exit 1; }
ls out/leurres/*.apk >/dev/null 2>&1 || { echo "Lancez d'abord ./scripts/leurres.sh"; exit 1; }

# 1. Sauvegarde de l'état
S="sauvegarde-$(date +%Y%m%d-%H%M%S)"; mkdir -p "$S"
A shell 'pm list packages -f -i -U' | sort > "$S/paquets.txt"
A shell 'pm list packages -d' > "$S/desactives.txt"
for n in global secure system; do A shell "settings list $n" > "$S/settings-$n.txt"; done
echo "Sauvegarde : $S/"

# 2. Applis partenaires de Free. Depuis le firmware v10.5.69, elles sont dans /system/app : on les désactive.
#    Sur un firmware plus ancien (applis dans /data), on les remplace par un leurre.
while read -r p; do
  [ -z "$p" ] || [ "${p#\#}" != "$p" ] && continue
  if A shell "ls -d /system/app/$p* 2>/dev/null" | grep -q .; then
    A shell "cmd package install-existing $p >/dev/null 2>&1; pm disable-user --user 0 $p" | tail -1
  else
    A uninstall "$p" >/dev/null 2>&1
    echo "$p : leurre $(A install "out/leurres/$p.apk" 2>&1 | tail -1)"
  fi
done < scripts/leurres.txt

# 2 bis. Applis de replay : Free TV les ouvre pour le replay de France 2, TF1, M6, RMC... Gardées actives.
#        Un ancien passage a pu les remplacer par un leurre (versionCode 2147483647) : on le retire, et fbxupdater
#        réinstalle la vraie appli à son prochain passage (ou la version de /system/app revient tout de suite).
for p in fr.francetv.pluzz fr.tf1.mytf1.free fr.m6.m6replay.free com.nextinteractive.rmcbfmplay.tv.free; do
  if A shell "dumpsys package $p | grep -m1 versionCode=" | grep -q 'versionCode=2147483647'; then
    A shell "pm uninstall $p" >/dev/null 2>&1
  fi
  A shell "cmd package install-existing $p >/dev/null 2>&1; pm enable $p >/dev/null 2>&1"
  echo "$p : $(A shell "dumpsys package $p | grep -m1 -o 'versionName=[^ ]*'" | tr -d '\r') (replay, gardé)"
done
# 3. Applis système de Free livrées par fbxupdater : désactivées (un retrait les ferait revenir).
#    TF1+ (fr.tf1.mytf1.free) reste active : Free TV l'ouvre pour le replay de TF1.
for p in fr.freebox.disneypluslauncher fr.freebox.fbxstats; do
  A shell "cmd package install-existing $p >/dev/null 2>&1; pm disable-user --user 0 $p"
done

# 4. Superflu Google et constructeur (retiré pour l'utilisateur 0, retour : cmd package install-existing)
#    NE PAS retirer com.google.android.tvrecommendations (l'accueil Oqee plante sans lui).
for p in com.google.android.youtube.tv com.google.android.youtube.tvkids com.google.android.youtube.tvmusic \
         com.google.android.videos com.google.android.play.games fr.francetv.zouzous \
         com.google.android.feedback com.google.android.tv.bugreportsender com.google.android.marvin.talkback \
         com.android.printspooler com.android.camera2 com.android.gallery3d \
         com.google.android.syncadapters.calendar com.google.android.syncadapters.contacts \
         com.ctc com.utsmta.app com.nes.dvb.playtest; do
  echo "$p : $(A shell pm uninstall --user 0 "$p" 2>&1 | tail -1)"
done

echo "Terminé. Compilez et installez maintenant Free My TV (dossier freemytv, voir le README)."
