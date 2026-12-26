#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
version=${1:?Provide a signed MCLG version}
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
release=${2:-"../releases/macOS/$version"}
[[ "$(head -1 "$release/latest.txt")" == "$version" ]]
mkdir -p build
tmp=$(mktemp -d "/private/tmp/mac-app.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
app="$tmp/MCLG.app"
resources="$app/Contents/Resources"
mkdir -p "$resources" "$app/Contents/MacOS"
cp -X "$release/MCLG.jar" "$release/latest.txt" resources/release.pub "$resources/"
# Store the existing 256px PNG unchanged in the native ICNS container.
python3 - "$resources/MCLG.icns" <<'ICON'
from pathlib import Path
import struct,sys
png=Path("../MCLG-Website/assets/icons/MCLG.png").read_bytes()
assert struct.unpack(">II",png[16:24])==(256,256)
Path(sys.argv[1]).write_bytes(struct.pack(">4sI4sI",b"icns",len(png)+16,b"ic08",len(png)+8)+png)
ICON
cat > "$app/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>MCLG</string>
<key>CFBundleName</key><string>MCLG</string>
<key>CFBundleIdentifier</key><string>com.timmycheung1117.mclg</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleIconFile</key><string>MCLG.icns</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>CFBundleVersion</key><string>$version</string>
<key>LSMinimumSystemVersion</key><string>14.0</string>
<key>NSHighResolutionCapable</key><true/>
</dict></plist>
PLIST
for arch in arm64 x86_64; do
    swiftc -target "$arch-apple-macosx14.0" -O -module-cache-path "$PWD/build/SwiftModules" \
        src/macos/main.swift src/macos/Runtime.swift -o "$tmp/$arch"
done
lipo -create "$tmp/arm64" "$tmp/x86_64" -output "$app/Contents/MacOS/MCLG"
if [[ -n "${MCLG_DEVELOPER_ID:-}" ]]; then
    codesign --force --options runtime --timestamp --sign "$MCLG_DEVELOPER_ID" "$app"
else
    codesign --force --sign - "$app"
fi
codesign --verify --strict --deep "$app"
"$app/Contents/MacOS/MCLG" --verify
out=${3:-"build/mac-$version"}
mkdir -p "$out"
[[ ! -e "$out/MCLG.app" ]] || { echo "Application already exists in $out" >&2; exit 1; }
ditto --norsrc --noextattr "$app" "$out/MCLG.app"
codesign --verify --strict --deep "$out/MCLG.app"
