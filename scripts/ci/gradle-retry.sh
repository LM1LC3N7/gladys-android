#!/usr/bin/env bash
# Runs ./gradlew with the given arguments, and runs it again (up to 3 times, 30 s
# then 60 s apart) only when Maven Central refused to serve dependencies with
# "429 Too Many Requests": GitHub runners share IP addresses and get rate
# limited now and then. Any other failure (tests, lint, compilation) fails at
# once, never retried.
set -uo pipefail

log="$(mktemp)"
trap 'rm -f "$log"' EXIT

for attempt in 1 2 3; do
  if ./gradlew --no-daemon "$@" 2>&1 | tee "$log"; then
    exit 0
  fi
  if ! grep -q "Received status code 429" "$log" || [ "$attempt" -eq 3 ]; then
    exit 1
  fi
  delay=$((attempt * 30))
  echo "::warning::Maven repository rate limit (HTTP 429), attempt $attempt failed; retrying in ${delay} s"
  sleep "$delay"
done
