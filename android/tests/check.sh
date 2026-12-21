#!/usr/bin/env bash
# Core tests run without an Android device, SDK or project signing key.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${TMPDIR:=/tmp}"
out=$(mktemp -d "${TMPDIR%/}/swipe-checks.XXXXXXXX")
trap 'rm -rf -- "$out"' EXIT
pkg=app/src/main/java/org/example/swipe
kotlinc "$pkg"/{CardGesture,FixedGallerySpec,GalleryOrder,MediaLabels,PreviewViewport,ReviewState,SwipeLayoutMetrics}.kt tests/*Checks.kt -include-runtime -d "$out/checks.jar"
for suite in CardGesture FixedGallery GalleryOrder MediaLabels PreviewViewport ReviewState SwipeLayout; do
    java -cp "$out/checks.jar" "org.example.swipe.${suite}ChecksKt"
done
