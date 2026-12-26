#!/bin/bash
# Run after the public release has been verified and the two source commits reviewed.
set -euo pipefail
cd "$(dirname "$0")/../.."
version=${1:?Provide the published version}
[[ "$version" =~ ^[0-9]+(\.[0-9]+){1,2}$ && ! -e .private/pending-site ]]
python3 - "$version" <<'PY'
from pathlib import Path
import hashlib, json, sys
v=sys.argv[1]
jar=Path('releases/macOS')/v/'MCLG.jar'
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
if Path('.private/published-site').read_text()!=v+'\n'+digest+'\n':
    sys.exit('Verify the public release first')
if json.loads(Path('MCLG-Website/data/releases.json').read_text())['macOS']!=v or not Path('MCLG-macOS/resources/changes.txt').read_text().startswith('MCLG '+v+'\n'):
    sys.exit('Website or launcher version mismatch')
PY
repos=(MCLG-macOS MCLG-Website)
for repo in "${repos[@]}"; do
  url="https://github.com/timmycheung1117/$repo.git"
  [[ "$(git -C "$repo" remote get-url --push --all origin)" == "$url" ]]
  [[ "$(git -C "$repo" symbolic-ref --short HEAD)" == main ]]
  git -C "$repo" diff --quiet HEAD --
  git -C "$repo" fetch --no-tags origin main
  git -C "$repo" merge-base --is-ancestor FETCH_HEAD HEAD || { echo "Resolve diverged $repo before pushing"; exit 1; }
  # Inspect every outgoing commit, including files subsequently deleted.
  git -C "$repo" log --format= --name-only -z FETCH_HEAD..HEAD | python3 -c '
import sys
from pathlib import PurePosixPath
for name in sys.stdin.buffer.read().decode().split("\0"):
    if not name: continue
    p=PurePosixPath(name)
    if set(p.parts)&{"archive",".private",".test",".cache","releases","mclg-public","mclg-ios-private-test","local-only","dist","build","saves","game","node_modules"} or p.suffix.lower() in {".key",".pem",".p12",".ipa",".dmg",".jar",".zip",".jks"}:
        sys.exit("Refusing non-source file "+name)'
done
for repo in "${repos[@]}"; do
  git -C "$repo" push origin refs/heads/main:refs/heads/main
  [[ "$(git -C "$repo" ls-remote origin refs/heads/main | cut -f1)" == "$(git -C "$repo" rev-parse HEAD)" ]]
  echo "Verified $repo main"
done
