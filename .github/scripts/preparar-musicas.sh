#!/bin/bash
# Cria músicas de teste com capas coloridas e coloca no emulador.
set -e
mkdir -p /tmp/musicas && cd /tmp/musicas
i=0
for par in "Um:red:330" "Dois:blue:440" "Tres:green:550" "Quatro:orange:660"; do
  IFS=: read -r nome cor freq <<< "$par"
  i=$((i+1))
  ffmpeg -loglevel error -y -f lavfi -i "color=c=$cor:s=600x600" -frames:v 1 capa.png
  ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=$freq:duration=600" -i capa.png \
    -map 0:a -map 1:v -c:a libmp3lame -c:v mjpeg -id3v2_version 3 -disposition:v attached_pic \
    -metadata title="Robo $nome" -metadata artist="Canal Teste $(( (i+1)/2 ))" -metadata album="Album $i" \
    "robo$i.mp3"
done
rm capa.png
adb shell mkdir -p /sdcard/Music/Teste
for f in *.mp3; do
  adb push "$f" "/sdcard/Music/Teste/$f"
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Music/Teste/$f" >/dev/null
done
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null || true
sleep 10
