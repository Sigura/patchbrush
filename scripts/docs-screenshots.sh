#!/usr/bin/env bash
# Renders the pictures in docs/images with the app's Robolectric tests.
set -euo pipefail
cd "$(dirname "$0")/.."

command -v java >/dev/null || { echo "Java 17 or newer is required" >&2; exit 1; }
[ -d "${ANDROID_HOME:-}" ] || { echo "ANDROID_HOME must point to an Android SDK" >&2; exit 1; }

OUT="$PWD/build/docs-screenshots"
rm -rf "$OUT"
mkdir -p "$OUT" docs/images

echo "== Rendering screens"
./gradlew :app:testDebugUnitTest --rerun -Pscreenshots="$OUT" \
  --tests '*DocsScreenshotTest' \
  --tests '*TvModeTest.theArrowsReachEveryTileOfTheStartScreen' \
  --tests '*TvModeTest.okOpensTheActionsAndBackClosesThemThenTheViewer' \
  --tests '*TvModeTest.theArrowsReviewAFolderAndNothingIsDeletedBeforeTheEnd'

echo "== Copying to docs/images"
for name in editor-desktop editor-phone smart-patch selection crop shortcuts tv-start tv-actions review; do
  [ -f "$OUT/$name.png" ] || { echo "No screenshot named $name was rendered" >&2; exit 1; }
  cp "$OUT/$name.png" docs/images/
  echo "docs/images/$name.png"
done
