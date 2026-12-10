#!/bin/bash
# Signs an unsigned Couchside archive with Apple's cloud signing and uploads it
# to App Store Connect, where it shows up in TestFlight once Apple has
# processed it. Nothing to sign with is kept anywhere: Xcode uses the team's
# cloud-managed distribution certificate and makes the provisioning profile.
#
# Needs an App Store Connect API key with the Admin role (cloud signing refuses
# lower roles), given as environment variables from repository secrets:
#   ASC_KEY_ID      the key's ID
#   ASC_ISSUER_ID   the issuer ID shown above the list of keys
#   ASC_KEY_P8      the text of the AuthKey_<key ID>.p8 file
#   APPLE_TEAM_ID   the 10-character Team ID
#
# Usage, from apps/tvos: scripts/upload-testflight.sh <archive path>
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "usage: $0 <archive path>" >&2
  exit 64
fi
archive_path=$1
for name in ASC_KEY_ID ASC_ISSUER_ID ASC_KEY_P8 APPLE_TEAM_ID; do
  if [ -z "${!name:-}" ]; then
    echo "::error::$name isn't set. See apps/tvos/README.md, TestFlight."
    exit 1
  fi
done

# The key only ever sits in the runner's temp folder, which the workflow
# deletes afterwards. Carriage returns come from pasting it on Windows.
work="${RUNNER_TEMP:?}/asc"
mkdir -p "$work"
chmod 700 "$work"
key_path="$work/AuthKey_${ASC_KEY_ID}.p8"
(umask 077 && printf '%s\n' "$ASC_KEY_P8" | tr -d '\r' > "$key_path")

options="$work/ExportOptions.plist"
cat > "$options" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>method</key>
	<string>app-store-connect</string>
	<key>destination</key>
	<string>upload</string>
	<key>signingStyle</key>
	<string>automatic</string>
	<key>teamID</key>
	<string>${APPLE_TEAM_ID}</string>
</dict>
</plist>
EOF
plutil -lint "$options"

xcodebuild -exportArchive \
  -archivePath "$archive_path" \
  -exportOptionsPlist "$options" \
  -exportPath "$work/export" \
  -allowProvisioningUpdates \
  -authenticationKeyPath "$key_path" \
  -authenticationKeyID "$ASC_KEY_ID" \
  -authenticationKeyIssuerID "$ASC_ISSUER_ID"

echo "Uploaded. Apple processes the build before it appears in TestFlight, usually within half an hour."
