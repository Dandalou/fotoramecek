#!/bin/bash
# Vygeneruje testovací fotky pro instrumentované testy (CI: ubuntu s imagemagick, libheif-examples, exiftool).
set -euo pipefail
OUT=app/src/androidTest/assets
mkdir -p "$OUT"
TMP=$(mktemp -d)

# 400 × 300 s EXIF orientací 6, GPS a datem pořízení.
convert -size 400x300 gradient:steelblue-orange "$OUT/rotated_gps.jpg"
exiftool -q -overwrite_original -n -Orientation=6 -GPSLatitude=50.08 -GPSLatitudeRef=N \
  -GPSLongitude=14.42 -GPSLongitudeRef=E -DateTimeOriginal="2024:05:01 10:00:00" "$OUT/rotated_gps.jpg"

# Velká fotka 6000 × 4000 (zmenšení na 2560).
convert -size 6000x4000 plasma:fractal -quality 70 "$OUT/large.jpg"

# PNG s průhledností.
convert -size 300x200 xc:none -fill "rgba(200,50,50,0.6)" -draw "circle 150,100 150,20" "$OUT/transparent.png"

# HEIC 640 × 480 (formát z iPhonu).
convert -size 640x480 gradient:seagreen-khaki "$TMP/heic-src.png"
heif-enc -q 60 -o "$OUT/photo.heic" "$TMP/heic-src.png"

# Fotky pro snímky obrazovky (krajina a portrét).
mkdir -p screens
convert -size 1600x1000 gradient:'#26415f'-'#d9a35b' -fill '#f4ede1' -draw "circle 1200,300 1200,220" screens/landscape.jpg
convert -size 900x1400 gradient:'#2f5d50'-'#cfe3c8' screens/portrait.jpg
ls -la "$OUT" screens
