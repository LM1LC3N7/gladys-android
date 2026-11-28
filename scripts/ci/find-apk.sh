#!/usr/bin/env bash
# Print the absolute path of the single release APK matching APK_GLOB
# (config/ci.env). Fails if there is none or more than one.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# shellcheck source-path=SCRIPTDIR/../..
# shellcheck source=config/ci.env
source "$ROOT/config/ci.env"
cd "$ROOT"
shopt -s nullglob
# shellcheck disable=SC2206 # glob expansion is the point
apks=($APK_GLOB)
if [[ ${#apks[@]} -ne 1 ]]; then
    echo "::error::expected exactly one APK matching $APK_GLOB, found ${#apks[@]}" >&2
    exit 1
fi
echo "$ROOT/${apks[0]}"
