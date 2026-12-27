#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/tests
javac -encoding UTF-8 -cp build/MCLG.jar -d build/tests tests/*.java tools/{Remote,VerifySite}.java
for t in VerifyDownloads VerifyModpacks VerifyInstances VerifyLooks VerifyOnlineLook VerifyResourceUpdates VerifyVisuals VerifyProgress; do
  java -Djava.awt.headless=true -cp build/MCLG.jar:build/tests "$t"
done
dir=$(mktemp -d "$PWD/build/upgrade.XXXXXX")
trap 'rm -rf "$dir"' EXIT
# Redirect only the test copy of the built-in endpoints to isolated, offline fixtures.
mkdir "$dir/fallback"
sed -E 's@(OFFICIAL|MIRROR)[[:space:]]*=[[:space:]]*URI.create\("[^"]+"\)@\1=Path.of(System.getProperty("user.home"),"\1").toUri()@g' \
  src/main/java/Updates.java > "$dir/fallback/Updates.java"
javac -cp build/MCLG.jar -d "$dir/fallback" "$dir/fallback/Updates.java"
java -Duser.home="$dir/fallback" -cp "$dir/fallback:build/MCLG.jar:build/tests" VerifyUpdateFallback
if [[ -n "${1:-}" ]]; then
  # Emulate an older client against a real, already signed release.
  sed -E 's/String VERSION="[^"]+"/String VERSION="0.0.1"/' src/main/java/Updates.java > "$dir/Updates.java"
  javac -cp build/MCLG.jar -d "$dir" "$dir/Updates.java"
  java -cp "$dir:build/MCLG.jar:build/tests" VerifyUpgrade "$dir" "$1"
fi
