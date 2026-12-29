#!/bin/bash
# Buduje aplikację 3DS w oficjalnym obrazie devkitPro. Potrzebuje makerom i bannertool w PATH albo w MAKEROM/BANNER.
set -e
cd "$(dirname "$0")"
python3 gfx/zasoby.py
M=$(realpath "${MAKEROM:-$(command -v makerom)}"); N=$(realpath "${BANNER:-$(command -v bannertool)}")
docker run --rm -v "$PWD:/w" -v "$M:/usr/local/bin/makerom" -v "$N:/usr/local/bin/bannertool" -w /w \
  devkitpro/devkitarm make -j4 "$@"
