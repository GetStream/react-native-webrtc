#!/usr/bin/env bash
# Builds examples/GumTestApp with Swift Package Manager instead of CocoaPods (iOS Simulator, no signing).
# Works on a throwaway copy, examples/GumTestApp-spm/ (gitignored), so the committed CocoaPods project
# stays untouched. The copy sits next to GumTestApp because the app resolves this library as `../..`.
# Prerequisite: `npm install` in examples/GumTestApp.
# Usage: tools/ios-spm-build.sh <Debug|Release>
set -euo pipefail

configuration="${1:-}"
if [[ "$configuration" != "Debug" && "$configuration" != "Release" ]]; then
  echo "usage: $0 <Debug|Release>" >&2
  exit 1
fi

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
src="$repo_root/examples/GumTestApp"
dst="$repo_root/examples/GumTestApp-spm"

if [[ ! -d "$src/node_modules" ]]; then
  echo "error: run \`npm install\` in examples/GumTestApp first" >&2
  exit 1
fi

# Read by examples/GumTestApp/react-native.config.js: skip `pod install` during autolinking.
export GUMTESTAPP_SPM=1
# CocoaPods (`pod deintegrate`) needs a UTF-8 locale.
export LANG=en_US.UTF-8
export LC_ALL=en_US.UTF-8

echo "Copying GumTestApp to $dst"
rm -rf "$dst"
mkdir -p "$dst"
rsync -a \
  --exclude '/node_modules' \
  --exclude '/ios/Pods' \
  --exclude '/ios/build' \
  --exclude '/android/build' \
  --exclude '/android/app/build' \
  --exclude '/android/.gradle' \
  "$src/" "$dst/"
# APFS clone: fast and takes no extra space.
cp -cR "$src/node_modules" "$dst/node_modules"

cd "$dst/ios"
npx react-native spm add --deintegrate --yes

if [[ ! -f GumTestApp.xcodeproj/.spm-injected.json ]]; then
  echo "error: \`react-native spm add\` did not inject Swift packages into GumTestApp.xcodeproj" >&2
  exit 1
fi

xcodebuild \
  -project GumTestApp.xcodeproj \
  -scheme GumTestApp \
  -configuration "$configuration" \
  -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build/spm \
  CODE_SIGNING_ALLOWED=NO \
  build
