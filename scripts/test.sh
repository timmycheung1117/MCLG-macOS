#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/tests
javac -encoding UTF-8 -cp build/MCLG.jar -d build/tests tests/*.java tools/{Remote,VerifySite}.java
for t in VerifyDownloads VerifyModpacks VerifyInstances VerifyLooks VerifyOnlineLook VerifyResourceUpdates VerifyVisuals VerifyProgress; do
  java -Djava.awt.headless=true -cp build/MCLG.jar:build/tests "$t"
done
if [[ -n "${1:-}" ]]; then
  # Emulate an older client against a real, already signed release.
  dir=$(mktemp -d "$PWD/build/upgrade.XXXXXX")
  trap 'rm -rf "$dir"' EXIT
  sed -E 's/String VERSION="[^"]+"/String VERSION="0.0.1"/' src/main/java/Updates.java > "$dir/Updates.java"
  javac -cp build/MCLG.jar -d "$dir" "$dir/Updates.java"
  java -cp "$dir:build/MCLG.jar:build/tests" VerifyUpgrade "$dir" "$1"
fi
