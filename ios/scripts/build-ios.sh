#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ $(uname -s) != Darwin ]]; then
  echo 'iPhoneOS compilation requires macOS with the official Xcode installed.' >&2
  exit 2
fi
xcodebuild -version
[[ $(xcrun --sdk iphoneos --show-sdk-platform-path) == */iPhoneOS.platform ]]

# Fresh output prevents reusing stale products or IPA files.
if [[ -e build/package || -e build/derived ]]; then
  echo "Use a fresh copy of the source (build/package or build/derived already exists)." >&2
  exit 1
fi
mkdir -p build/package/Payload

xcodebuild -project Swipe.xcodeproj -scheme Swipe -configuration Release \
  -sdk iphoneos -destination 'generic/platform=iOS' -derivedDataPath build/derived \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO ARCHS=arm64 ONLY_ACTIVE_ARCH=NO ENABLE_BITCODE=NO build

app="build/derived/Build/Products/Release-iphoneos/Swipe.app"
test -d "$app"
[[ $(xcrun lipo -archs "$app/Swipe") == arm64 ]]
ditto "$app" build/package/Payload/Swipe.app
(cd build/package && /usr/bin/zip -qry Swipe.ipa Payload)
python3 scripts/check-ipa.py build/package/Swipe.ipa
shasum -a 256 build/package/Swipe.ipa
