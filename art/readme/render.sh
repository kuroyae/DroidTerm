#!/usr/bin/env bash
# Render the README images from the store screenshots. Needs Chromium and Roboto.
set -euo pipefail
cd "$(dirname "$0")"
render() {
    "${CHROMIUM:-chromium-browser}" --headless --no-sandbox --disable-gpu --hide-scrollbars \
        --allow-file-access-from-files --default-background-color=00000000 \
        --force-device-scale-factor=2 --window-size="1200,$2" \
        --screenshot="$PWD/../../docs/images/$1.png" "file://$PWD/$1.html"
}
render hero 600
