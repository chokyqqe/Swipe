#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sandbox="$(mktemp -d "${TMPDIR:-/tmp}/swipe-review.XXXXXX")"
trap 'rm -rf "$sandbox"' EXIT
compiler="${SWIFTC:-swiftc}"
"$compiler" -swift-version 5 -module-cache-path "$sandbox/modules" \
  Swipe/SwipeReviewState.swift Tests/SwipeReviewChecks.swift -o "$sandbox/SwipeReviewChecks"
"$sandbox/SwipeReviewChecks"
