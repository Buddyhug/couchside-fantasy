#!/bin/bash
# Archives Couchside for Apple TV in Release, without code signing. GitHub's
# Macs have no certificates: the TestFlight workflow signs the app while it
# exports it (see upload-testflight.sh).
#
# Usage, from apps/tvos after `xcodegen generate`:
#   scripts/archive.sh <archive path> [build number]
# The build number becomes CFBundleVersion. Each TestFlight upload needs a
# higher one, so the workflow passes its run number.
set -euo pipefail

if [ $# -lt 1 ] || [ $# -gt 2 ]; then
  echo "usage: $0 <archive path> [build number]" >&2
  exit 64
fi
archive_path=$1
build_number=${2:-1}

xcodebuild archive -quiet \
  -project Couchside.xcodeproj \
  -scheme Couchside \
  -configuration Release \
  -destination 'generic/platform=tvOS' \
  -archivePath "$archive_path" \
  -derivedDataPath "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/CouchsideDerivedData" \
  CURRENT_PROJECT_VERSION="$build_number" \
  CODE_SIGNING_ALLOWED=NO

echo "Archived build $build_number at $archive_path"
