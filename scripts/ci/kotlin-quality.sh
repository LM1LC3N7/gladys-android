#!/usr/bin/env bash
# Fast Kotlin gate: ktlint (style) then detekt (code smells, complexity,
# potential bugs). No Gradle needed, runs in seconds.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
REPORTS="$ROOT/build/reports/ci"
mkdir -p "$REPORTS"

if ! git ls-files -- '*.kt' '*.kts' | grep -q .; then
    echo "No Kotlin sources: skipping."
    exit 0
fi

status=0

echo "::group::ktlint"
ktlint="$(scripts/ci/tools.sh ktlint)"
"$ktlint" --editorconfig="$ROOT/config/ktlint.editorconfig" --relative --reporter=plain --reporter="sarif,output=$REPORTS/ktlint.sarif" \
    '**/*.kt' '**/*.kts' '!**/build/**' || status=1
echo "::endgroup::"

echo "::group::detekt"
detekt="$(scripts/ci/tools.sh detekt)"
java -jar "$detekt" \
    --input "$ROOT" \
    --excludes '**/build/**,**/.gradle/**,**/.ci-tools/**' \
    --config "$ROOT/config/detekt.yml" \
    --build-upon-default-config \
    --baseline "$ROOT/config/detekt-baseline.xml" \
    --report "sarif:$REPORTS/detekt.sarif" \
    --report "html:$REPORTS/detekt.html" || status=1
echo "::endgroup::"

if [[ $status -ne 0 ]]; then
    echo "::error::Kotlin quality gate failed. Auto-format with: \$(scripts/ci/tools.sh ktlint) -F"
fi
exit $status
