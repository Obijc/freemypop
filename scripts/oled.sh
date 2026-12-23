#!/usr/bin/env bash
# Protection d'une TV OLED branchée sur le Player Pop. Usage : ./scripts/oled.sh <IP_DE_LA_BOX>
# Écran de veille (logo DVD) après 3 min sans télécommande, puis veille de la box 10 min plus tard (la TV s'éteint par
# HDMI-CEC si SIMPLINK / Anynet+ / Bravia Sync est actif sur la TV).
# La veille automatique d'Android est coupée : sur le Player Pop, la télécommande ne réveille plus la box quand c'est
# Android qui l'a endormie. C'est Free My TV (dossier freemytv de ce dépôt, screensaver=dvd, idle_home=3 et sleep_after_saver=10) qui la met
# en veille comme le bouton marche.
set -euo pipefail
IP="${1:?usage: $0 <IP_DE_LA_BOX>}"
adb connect "$IP:5555" >/dev/null
adb -s "$IP:5555" shell '
settings put system screen_off_timeout 180000
settings put secure sleep_timeout -1
settings put secure attentive_timeout -1
settings put global hdmi_control_enabled 1
settings put global hdmi_control_auto_device_off_enabled 1
settings put global hdmi_control_auto_wakeup_enabled 1
echo "écran de veille=$(settings get system screen_off_timeout) veille=$(settings get secure sleep_timeout) cec=$(settings get global hdmi_control_enabled)"'
