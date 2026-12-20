#!/bin/bash
# Checks that an archive from archive.sh holds the app and, inside it, the
# Live Activity widget extension, each with the bundle id project.yml gives it.
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "usage: $0 <archive path>" >&2
  exit 64
fi
app="$1/Products/Applications/CouchsideCompanion.app"
appex="$app/PlugIns/CouchsideLiveActivity.appex"

fail() { echo "::error::$1"; exit 1; }

[ -d "$app" ] || fail "No CouchsideCompanion.app in the archive"
[ -d "$appex" ] || fail "The app doesn't embed CouchsideLiveActivity.appex"

plist_value() { /usr/libexec/PlistBuddy -c "Print :$2" "$1/Info.plist" 2>/dev/null || true; }

[ "$(plist_value "$app" CFBundleIdentifier)" = "com.buddyhug.couchside.companion" ] \
  || fail "The app's bundle id is wrong"
[ "$(plist_value "$appex" CFBundleIdentifier)" = "com.buddyhug.couchside.companion.liveactivity" ] \
  || fail "The extension's bundle id is wrong"
[ "$(plist_value "$appex" NSExtension:NSExtensionPointIdentifier)" = "com.apple.widgetkit-extension" ] \
  || fail "The extension isn't a WidgetKit extension"
[ "$(plist_value "$app" NSSupportsLiveActivities)" = "true" ] \
  || fail "The app doesn't declare NSSupportsLiveActivities"

echo "Archive OK: CouchsideCompanion.app embeds CouchsideLiveActivity.appex"
