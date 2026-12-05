#!/usr/bin/env bash
# Protection d'une TV OLED branchée sur le Player Pop. Usage : ./scripts/oled.sh <IP_DE_LA_BOX>
# Horloge sur fond noir après 1 min sans télécommande, puis veille de la box 3 min plus tard (la TV s'éteint par
# HDMI-CEC si SIMPLINK / Anynet+ / Bravia Sync est actif sur la TV). Veille forcée après 4 h, même si une vidéo tourne.
# L'horloge sur fond noir vient de Free My TV compilé avec screensaver=clock (patch de ce dépôt).
set -euo pipefail
IP="${1:?usage: $0 <IP_DE_LA_BOX>}"
adb connect "$IP:5555" >/dev/null
adb -s "$IP:5555" shell '
settings put system screen_off_timeout 60000
settings put secure sleep_timeout 240000
settings put secure attentive_timeout 14400000
settings put global hdmi_control_enabled 1
settings put global hdmi_control_auto_device_off_enabled 1
settings put global hdmi_control_auto_wakeup_enabled 1
echo "écran de veille=$(settings get system screen_off_timeout) veille=$(settings get secure sleep_timeout) cec=$(settings get global hdmi_control_enabled)"'
