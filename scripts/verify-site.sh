#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/verify-site
javac -cp build/MCLG.jar -d build/verify-site tools/{VerifySite,Remote}.java
exec java -cp build/MCLG.jar:build/verify-site VerifySite "$@"
