#!/bin/bash
# Cria músicas de teste com capas coloridas e coloca no emulador.
set -e
mkdir -p /tmp/musicas && cd /tmp/musicas
i=0
for par in "Um:red:330" "Dois:blue:440" "Tres:green:550" "Quatro:orange:660"; do
  IFS=: read -r nome cor freq <<< "$par"
  i=$((i+1))
  ffmpeg -loglevel error -y -f lavfi -i "color=c=$cor:s=600x600" -frames:v 1 capa.png
  ffmpeg -loglevel error -y -f lavfi -i "aevalsrc=0.6*sin(2*PI*60*t)*exp(-9*mod(t\,0.5))+0.18*sin(2*PI*$freq*t)*(0.5+0.5*sin(2*PI*0.7*t))+0.25*(random(0)-0.5)*exp(-28*mod(t+0.25\,0.5)):d=600:s=44100" -i capa.png \
    -map 0:a -map 1:v -c:a libmp3lame -c:v mjpeg -id3v2_version 3 -disposition:v attached_pic \
    -metadata title="Robo $nome" -metadata artist="Canal Teste $(( (i+1)/2 ))" -metadata album="Album $i" \
    "robo$i.mp3"
done
# Capas difíceis: moldura (mostra qualquer corte), 16:9 e 4:3 com tarja preta.
ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=576x576" -vf "pad=600:600:12:12:magenta" -frames:v 1 moldura.png
ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=1280x720" -frames:v 1 larga.png
ffmpeg -loglevel error -y -f lavfi -i "testsrc2=s=480x270" -vf "pad=480:360:0:45:black" -frames:v 1 tarja.png
# Música de verdade, com licença aberta (acervo de exemplo do librosa).
L=https://raw.githubusercontent.com/librosa/data/main/audio
curl -fsSL -o batida.ogg "$L/Kevin_MacLeod_-_Vibe_Ace.ogg"
curl -fsSL -o bateria.ogg "$L/admiralbob77_-_Choice_-_Drum-bass.ogg"
curl -fsSLg -o orquestra.ogg "$L/Hungarian_Dance_number_5_-_Allegro_in_F_sharp_minor_(string_orchestra).ogg"
for par in "Moldura:moldura:batida" "Larga:larga:bateria" "Tarja:tarja:orquestra"; do
  IFS=: read -r nome capa som <<< "$par"
  ffmpeg -loglevel error -y -stream_loop 8 -i "$som.ogg" -i "$capa.png" -map 0:a -map 1:v -t 180 \
    -c:a libmp3lame -c:v mjpeg -q:v 2 -id3v2_version 3 -disposition:v attached_pic \
    -metadata title="Capa $nome" -metadata artist="Canal Teste 3" -metadata album="Album $nome" "capa-$nome.mp3"
done
rm *.png *.ogg
[ "$1" = so-gerar ] && exit 0
adb shell mkdir -p /sdcard/Music/Teste
for f in *.mp3; do
  adb push "$f" "/sdcard/Music/Teste/$f"
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Music/Teste/$f" >/dev/null
done
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null || true
sleep 10
