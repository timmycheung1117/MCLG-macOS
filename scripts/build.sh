#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
tmp=$(mktemp -d "$PWD/build/compile.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/classes" "$tmp/look-build"
cp -R vendor/mac vendor/appearance "$tmp/"
if [[ -n "${MIXIN_CLASSPATH:-}" ]]; then
  javac -proc:none --release 17 -cp "$MIXIN_CLASSPATH" -d "$tmp/appearance" src/appearance/java/*.java
  javac -proc:none -Xlint:-options --release 8 -cp "$MIXIN_CLASSPATH" -d "$tmp/mac" src/bridge/java/MacWindow.java
fi
javac --release 17 -cp vendor/look/asm.jar -d "$tmp/look-build" src/agent/java/LookAgent.java src/appearance/java/Textures.java
python3 scripts/look-build.py "$tmp"
javac --release 17 -encoding UTF-8 -d "$tmp/classes" -cp vendor/gson.jar src/main/java/*.java
javac -Xlint:-options --release 8 -d "$tmp/classes" src/bridge/java/SessionBridge.java
(cd "$tmp/classes" && jar xf "$OLDPWD/vendor/gson.jar" com)
jar cfe "$tmp/MCLG.jar" MCLG -C "$tmp/classes" . -C resources changes.txt -C resources intro.wav -C resources alipay.jpg -C resources wechat.jpg -C resources release.pub -C resources game.json -C resources fabric.json -C vendor LICENSE-Gson.txt -C "$tmp" appearance -C "$tmp" mac
mv "$tmp/MCLG.jar" build/MCLG.jar
cp 'scripts/启动 MCLG.command' build/
