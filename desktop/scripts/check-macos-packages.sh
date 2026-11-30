#!/usr/bin/env bash
set -euo pipefail

version=$(node -p "require('./package.json').version")
mount=$(mktemp -d)
cleanup() {
  hdiutil detach "$mount" >/dev/null 2>&1 || true
  rmdir "$mount" || true
}
trap cleanup EXIT

for arch in x64 arm64; do
  dmg="dist/Viby-macos-$arch.dmg"
  hdiutil attach -readonly -nobrowse -mountpoint "$mount" "$dmg" >/dev/null
  app="$mount/Viby.app"
  plist="$app/Contents/Info.plist"
  codesign --verify --strict --verbose=2 "$app"
  test "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleName' "$plist")" = Viby
  test "$(/usr/libexec/PlistBuddy -c 'Print :CFBundleDisplayName' "$plist")" = Ondavi
  actual=$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$plist")
  if [ "$actual" != "$version" ]; then
    echo "$dmg has version $actual, expected $version" >&2
    exit 1
  fi
  hdiutil detach "$mount" >/dev/null
done

mv dist/Viby-macos-x64.dmg dist/Viby-macos-intel.dmg
mv dist/Viby-macos-arm64.dmg dist/Viby-macos-arm.dmg
