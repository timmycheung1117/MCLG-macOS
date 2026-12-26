#!/bin/bash
# Assemble exclusively from one signed public release. Keep the app outside
# file-provider directories until the image has been sealed and checked.
set -euo pipefail
cd "$(dirname "$0")/.."
version=${1:?Expected version}
release=${2:?Expected signed staging directory}
dest=${3:?Expected output DMG path}
[[ ! -e "$dest" && ! -L "$dest" ]] || { echo "Refusing to replace DMG" >&2; exit 1; }
work=$(mktemp -d /private/tmp/mclg-image.XXXXXX)
mounted=false
cleanup() {
    if $mounted; then hdiutil detach "$work/volume" -quiet || return; fi
    rm -rf "$work"
}
trap cleanup EXIT
bash scripts/mac-app.sh "$version" "$release" "$work/content"
ln -s /Applications "$work/content/Applications"
hdiutil create -quiet -volname "MCLG $version" -fs HFS+ -format UDZO \
    -srcfolder "$work/content" "$work/MCLG.dmg"
hdiutil verify -quiet "$work/MCLG.dmg"
hdiutil attach -quiet -readonly -nobrowse -mountpoint "$work/volume" "$work/MCLG.dmg"
mounted=true
app="$work/volume/MCLG.app"
[[ -L "$work/volume/Applications" && "$(readlink "$work/volume/Applications")" == /Applications ]]
for item in MCLG.jar latest.txt; do
    cmp "$app/Contents/Resources/$item" "$release/$item"
done
cmp "$app/Contents/Resources/release.pub" resources/release.pub
[[ "$(plutil -extract CFBundleShortVersionString raw "$app/Contents/Info.plist")" == "$version" ]]
archs="$(lipo -archs "$app/Contents/MacOS/MCLG")"
[[ "$archs" == "arm64 x86_64" || "$archs" == "x86_64 arm64" ]]
codesign --verify --strict --deep "$app"
"$app/Contents/MacOS/MCLG" --verify
hdiutil detach -quiet "$work/volume"
mounted=false
cp -X "$work/MCLG.dmg" "$dest"
shasum -a 256 "$dest"
