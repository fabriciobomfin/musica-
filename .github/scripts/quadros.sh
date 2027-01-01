#!/bin/bash
# Junta os quadros de cada animação em uma folha e diminui as fotos.
cd resultado || exit 0
for base in $(ls anim-*-q0.png 2>/dev/null | sed 's/-q0.png$//'); do
  ffmpeg -loglevel error -y -i "$base-q%d.png" -vf "scale=270:-1,tile=8x1" -frames:v 1 "$base.png" < /dev/null || true
  rm -f "$base"-q*.png
done
for p in [0-9]*.png; do
  ffmpeg -loglevel error -y -i "$p" -vf "scale='min(540,iw)':-2" tmp.png < /dev/null && mv tmp.png "$p"
done
