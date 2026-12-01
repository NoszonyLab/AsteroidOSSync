#!/bin/bash
# build.sh <new directory>: a Flatpak bundle of what ./gradlew :desktop:createDistributable made
set -euo pipefail
id=io.github.noszonylab.asteroiddesk
here=$(cd "$(dirname "$0")" && pwd)
out=$1
mkdir "$out"
# ssh and secret-tool are in this runtime. Nothing is compiled, so it is its own SDK.
flatpak build-init "$out/app" $id org.gnome.Platform org.gnome.Platform 51
files=$out/app/files
install -d "$files/bin" "$files/lib" "$files/share/licenses/$id"
cp -a "$here/../build/compose/binaries/main/app/asteroid-desk" "$files/lib/"
ln -s ../lib/asteroid-desk/bin/asteroid-desk "$files/bin/asteroid-desk"
install -Dm 644 "$here/$id.desktop" -t "$files/share/applications"
install -Dm 644 "$here/$id.metainfo.xml" -t "$files/share/metainfo"
install -Dm 644 "$here/../../app/src/main/ic_launcher-web.png" "$files/share/icons/hicolor/512x512/apps/$id.png"
install -m 644 "$here/../../LICENSE" "$files/share/licenses/$id/"
# The keyring and the files come by portals
flatpak build-finish "$out/app" --command=asteroid-desk --share=network --share=ipc --socket=x11 --device=dri
flatpak build-export "$out/repo" "$out/app"
flatpak build-bundle "$out/repo" "$out/asteroid-desk.flatpak" $id
