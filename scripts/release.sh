#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${1:?Provide the release version}"
unset MCLG_RELEASES
bash scripts/test.sh
java tools/Release.java "$1"
bash scripts/verify-site.sh
node ../MCLG-Website/tests/verify-ios.cjs
