#!/bin/bash
# Convert every source image: ./run_all.sh SOURCES_DIR OUT_DIR
cd "$(dirname "$0")"
mkdir -p "$2"
ls "$1"/*.jpg | xargs -P ${JOBS:-4} -I{} sh -c 'n=$(basename {} .jpg); python3 convert.py {} "$0/$n" art-$n --min-area 24 --k-max 50 --target 3.2 --tiles 30000 > "$0/$n.log" 2>&1 || echo FAIL $n' "$2"
