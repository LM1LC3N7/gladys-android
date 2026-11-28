#!/usr/bin/env bash
# Download pinned CLI tools into .ci-tools/ and verify their SHA-256.
# Usage: scripts/ci/tools.sh ktlint|detekt   -> prints the tool path.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# shellcheck source-path=SCRIPTDIR/../..
# shellcheck source=config/ci.env
source "$ROOT/config/ci.env"
DEST="$ROOT/.ci-tools"
mkdir -p "$DEST"
echo "*" > "$DEST/.gitignore"

fetch() { # url sha256 output
    local url="$1" sum="$2" out="$3"
    if [[ ! -f "$out" ]] || ! echo "$sum  $out" | sha256sum --check --status; then
        curl --fail --silent --show-error --location --retry 3 --output "$out.tmp" "$url"
        echo "$sum  $out.tmp" | sha256sum --check --quiet
        mv "$out.tmp" "$out"
    fi
}

case "${1:-}" in
    ktlint)
        out="$DEST/ktlint-$KTLINT_VERSION"
        fetch "https://github.com/pinterest/ktlint/releases/download/$KTLINT_VERSION/ktlint" \
            "a3fd620207d5c40da6ca789b95e7f823c54e854b7fade7f613e91096a3706d75" "$out"
        chmod +x "$out"
        echo "$out"
        ;;
    detekt)
        out="$DEST/detekt-cli-$DETEKT_VERSION-all.jar"
        fetch "https://github.com/detekt/detekt/releases/download/v$DETEKT_VERSION/detekt-cli-$DETEKT_VERSION-all.jar" \
            "2ce2ff952e150baf28a29cda70a363b0340b3e81a55f43e51ec5edffc3d066c1" "$out"
        echo "$out"
        ;;
    *)
        echo "usage: $0 ktlint|detekt" >&2
        exit 2
        ;;
esac
