#!/usr/bin/env bash
# Draws the band in one colour from 48 sides, 12 at a time, and cuts the sheets into single pictures. GitHub runs this (band.yml).
set -euo pipefail
cd "$(dirname "$0")"; colour=$1; out=out/$colour; mkdir -p "$out"
python3 -m http.server 8768 --bind 127.0.0.1 >/dev/null 2>&1 & trap 'kill %1' EXIT; sleep 1
flags="--headless=new --no-sandbox --use-angle=swiftshader --enable-unsafe-swiftshader --hide-scrollbars --disable-extensions --default-background-color=00000000"
angles() { python3 -c "print(','.join(str((322+7.5*(k+12*$1))%360) for k in range(12)))"; }
for p in 0 1 2 3; do
  google-chrome $flags --user-data-dir="$PWD/profile" --window-size=1920,1440 --timeout=60000 --screenshot="$PWD/sheet$p.png" "http://127.0.0.1:8768/index.html?list=$(angles $p)&w=480&c=4&d=205&k=$colour"
  if [ "$colour" = black ]; then google-chrome $flags --user-data-dir="$PWD/profile" --timeout=60000 --virtual-time-budget=120000 --dump-dom "http://127.0.0.1:8768/index.html?list=$(angles $p)&w=60&c=4&d=205" | grep -oE 'id="pos">[^<]*' | sed 's/id="pos">//' > "lamp$p.json"; fi
done
python3 cut.py "$out" "$colour"
