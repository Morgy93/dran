#!/usr/bin/env bash
# Veröffentlicht die Version aus gradle.properties.
#
# GitHub hat die App für diesen Commit schon gebaut und geprüft. Hier wird sie nur noch signiert und
# als Release hochgeladen. Der Schlüssel verlässt diesen Rechner dabei nie, Android nimmt Updates
# aber nur mit ihm an.
#
# Aufruf: tools/release.sh "Was ist neu?"
set -euo pipefail
cd "$(dirname "$0")/.."

notes=${1:?Bitte kurz angeben, was neu ist.}
repo=Morgy93/dran
keys=${DRAN_KEYS:-$HOME/.config/dran}
version=$(sed -n 's/^dran\.version=//p' gradle.properties)
commit=$(git rev-parse HEAD)

fail() { echo "Abbruch: $*" >&2; exit 1; }
[ -f "$keys/dran.p12" ] || fail "Kein Schlüssel unter $keys. Wie er entsteht, steht in der README unter Veröffentlichen."
[ -z "$(git status --porcelain)" ] || fail "Es gibt noch nicht eingecheckte Änderungen."
gh release view "v$version" -R $repo >/dev/null 2>&1 && fail "v$version gibt es schon. Version in gradle.properties erhöhen."
run=$(gh run list -R $repo --workflow android.yml --commit "$commit" --status success -L 1 --json databaseId -q '.[0].databaseId')
[ -n "$run" ] || fail "Für ${commit:0:7} gibt es keinen erfolgreichen Lauf auf GitHub."

work=$PWD/build/release
rm -rf "$work" && mkdir -p "$work"
gh run download "$run" -R $repo -n release -D "$work"
apk=$(find "$work" -name app-release-unsigned.apk)

docker build -q -t dran-bau tools/docker >/dev/null
docker run --rm -v "$keys":/keys:ro -v "$(dirname "$apk")":/work dran-bau sh -eu -c '
    signer=$ANDROID_HOME/build-tools/36.0.0/apksigner
    $signer sign --ks /keys/dran.p12 --ks-pass file:/keys/passwort --ks-key-alias dran \
        --v4-signing-enabled false --in /work/app-release-unsigned.apk --out /work/Dran.apk
    $signer verify --print-certs /work/Dran.apk'
signed=$(dirname "$apk")/Dran.apk

code=0
for part in ${version//./ }; do code=$((code * 100 + part)); done
jq -n --argjson code "$code" --arg name "$version" --arg notes "$notes" \
    --arg sum "$(shasum -a 256 "$signed" | cut -d' ' -f1)" \
    '{versionCode: $code, versionName: $name, sha256: $sum, notes: $notes}' | tee "$work/update.json"

gh release create "v$version" -R $repo --target "$commit" --title "Dran $version" --notes "$notes" "$signed" "$work/update.json"
