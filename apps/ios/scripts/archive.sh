#!/bin/bash
# Archives CouchsideCompanion for iOS in Release, without code signing.
set -euo pipefail

if [ $# -lt 1 ] || [ $# -gt 2 ]; then
  echo "usage: $0 <archive path> [build number]" >&2
  exit 64
fi
archive_path=$1
build_number=${2:-1}

xcodebuild archive -quiet \
  -project CouchsideCompanion.xcodeproj \
  -scheme CouchsideCompanion \
  -configuration Release \
  -destination 'generic/platform=iOS' \
  -archivePath "$archive_path" \
  -derivedDataPath "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/CouchsideIOSDerivedData" \
  CURRENT_PROJECT_VERSION="$build_number" \
  CODE_SIGNING_ALLOWED=NO

echo "Archived iOS build $build_number at $archive_path"
