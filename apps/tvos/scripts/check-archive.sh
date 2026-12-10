#!/bin/bash
# Checks an archive for what App Store Connect turns uploads away over: the
# layered app icon, both Top Shelf images and the export compliance answer.
# Also checks the plain-HTTP setting that most streams need. It prints the
# app's Info.plist and asset catalog first, so a failure shows what's there.
#
# Usage, from apps/tvos: scripts/check-archive.sh <archive path>
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "usage: $0 <archive path>" >&2
  exit 64
fi
app="$1/Products/Applications/Couchside.app"
plist="$app/Info.plist"
if [ ! -f "$plist" ]; then
  echo "::error::The archive has no Couchside.app"
  exit 1
fi
if [ ! -f "$app/Assets.car" ]; then
  echo "::error::The app has no compiled asset catalog (Assets.car)"
  exit 1
fi

echo "== Info.plist"
plutil -p "$plist"

echo "== Asset catalog"
xcrun assetutil --info "$app/Assets.car" | python3 -c '
import json, sys
for r in json.load(sys.stdin):
    if "Name" not in r:
        continue
    size = "{}x{}".format(r["PixelWidth"], r["PixelHeight"]) if "PixelWidth" in r else ""
    print("  {:<26} {:<14} {:>10} {:>2} {:<14} {}".format(
        r["Name"], r.get("AssetType", ""), size, r.get("Scale", ""),
        r.get("Idiom", ""), "opaque" if r.get("Opaque") else ""))
' || echo "  (couldn't list the asset catalog)"

missing=0
require() {
  if ! /usr/libexec/PlistBuddy -c "Print :$1" "$plist" > /dev/null 2>&1; then
    echo "::error::Info.plist has no $1 ($2)"
    missing=1
  fi
}
require CFBundleIcons:CFBundlePrimaryIcon "the Home Screen icon"
require TVTopShelfImage:TVTopShelfPrimaryImage "the Top Shelf image"
require TVTopShelfImage:TVTopShelfPrimaryImageWide "the wide Top Shelf image"
require ITSAppUsesNonExemptEncryption "the export compliance answer"
require NSAppTransportSecurity:NSAllowsArbitraryLoads "plain-HTTP streams"
if [ "$missing" -ne 0 ]; then
  exit 1
fi

version=$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$plist")
build=$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "$plist")
echo "Couchside $version ($build) has the icons, Top Shelf images and Info.plist keys App Store Connect checks."
