#!/bin/bash
# Transforma cada gravação de animação em uma folha de quadros (PNG).
cd resultado || exit 0
for v in anim-*.mp4; do
  [ -f "$v" ] || continue
  ffmpeg -loglevel error -y -i "$v" -vf "select='between(t,0.5,2.3)',fps=15,scale=216:-1,tile=7x4" -frames:v 1 "${v%.mp4}.png" || true
done
# fotos menores para caber no repositório
for p in [0-9]*.png; do
  ffmpeg -loglevel error -y -i "$p" -vf "scale='min(540,iw)':-2" tmp.png && mv tmp.png "$p"
done
rm -f ./*.mp4
