#!/usr/bin/env bash
# Annule freemypop. Usage : ./scripts/restaurer.sh <IP_DE_LA_BOX>
# Avant : dans Free My TV, Écran d'accueil -> D'origine.
set -uo pipefail
cd "$(dirname "$0")/.."
IP="${1:?usage: $0 <IP_DE_LA_BOX>}"
adb connect "$IP:5555" >/dev/null
A() { adb -s "$IP:5555" "$@"; }

# Leurres retirés : fbxupdater réinstallera les vraies applis au prochain passage
while read -r p; do
  [ -z "$p" ] || [ "${p#\#}" != "$p" ] && continue
  [ "$(A shell dumpsys package "$p" | grep -m1 versionName | tr -d ' \r')" = "versionName=leurre" ] && A uninstall "$p"
done < scripts/leurres.txt

for p in fr.tf1.mytf1.free fr.freebox.disneypluslauncher fr.freebox.fbxstats net.oqee.launcher; do
  A shell "pm enable $p" >/dev/null
done
for p in com.google.android.youtube.tv com.google.android.youtube.tvkids com.google.android.youtube.tvmusic \
         com.google.android.videos com.google.android.play.games fr.francetv.zouzous \
         com.google.android.feedback com.google.android.tv.bugreportsender com.google.android.marvin.talkback \
         com.android.printspooler com.android.camera2 com.android.gallery3d \
         com.google.android.syncadapters.calendar com.google.android.syncadapters.contacts \
         com.ctc com.utsmta.app com.nes.dvb.playtest; do
  A shell "cmd package install-existing $p" >/dev/null 2>&1
done
A shell 'settings put system screen_off_timeout 900000; settings put secure sleep_timeout 10800000; settings delete secure attentive_timeout'
A shell 'pm clear fr.freebox.fbx8lc.fbxupdater' >/dev/null
echo "Restauré. Redémarrez la box : l'outil Free remettra ses applis."
