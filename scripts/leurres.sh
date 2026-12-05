#!/usr/bin/env bash
# Compile les leurres : des APK vides (aucun code, aucune icône) portant le nom des applis partenaires de Free,
# avec le versionCode maximal. fbxupdater les juge « à jour » et ne réinstalle plus les vraies applis.
# Besoin : JDK 17+ et build-tools Android (aapt2, zipalign, apksigner) + platforms/android-34.
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
for d in "$SDK" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" /opt/homebrew/share/android-commandlinetools /usr/lib/android-sdk; do
  [ -n "$d" ] && [ -d "$d/build-tools" ] && { SDK="$d"; break; }
done
[ -d "${SDK:-}/build-tools" ] || { echo "SDK Android introuvable (ANDROID_HOME)"; exit 1; }
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
AJ="$(ls -d "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"

mkdir -p out/leurres
KS=out/leurres.keystore
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass leurres -keypass leurres -alias leurres \
  -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=freemypop leurres" >/dev/null 2>&1

while read -r pkg; do
  [ -z "$pkg" ] || [ "${pkg#\#}" != "$pkg" ] && continue
  cat > out/AndroidManifest.xml <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg"
    android:versionCode="2147483647" android:versionName="leurre">
  <uses-sdk android:minSdkVersion="21" android:targetSdkVersion="29"/>
  <application android:hasCode="false" android:label="leurre"/>
</manifest>
EOF
  "$BT/aapt2" link -o out/u.apk --manifest out/AndroidManifest.xml -I "$AJ"
  "$BT/zipalign" -f 4 out/u.apk out/a.apk
  "$BT/apksigner" sign --ks "$KS" --ks-pass pass:leurres --key-pass pass:leurres --out "out/leurres/$pkg.apk" out/a.apk
  rm -f out/u.apk out/a.apk "out/leurres/$pkg.apk.idsig"
  echo "leurre : $pkg"
done < scripts/leurres.txt
rm -f out/AndroidManifest.xml
