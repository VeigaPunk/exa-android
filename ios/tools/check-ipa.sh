#!/usr/bin/env bash
# Checks a sideloadable IPA before it is published: one app for real iPhones, with its icon, typeface and licences, no entitlements
# (a free Apple ID cannot grant any).  Usage: tools/check-ipa.sh IPA
set -euo pipefail
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
unzip -q "$1" -d "$work"
[ "$(ls "$work")" = Payload ] && [ "$(ls "$work/Payload" | wc -l | tr -d ' ')" = 1 ] || { echo "error: not a single Payload/<Name>.app" >&2; exit 1; }
app=$(echo "$work"/Payload/*.app)
get() { plutil -extract "$1" raw -o - "$app/Info.plist"; }
exe="$app/$(get CFBundleExecutable)"
[ "$(lipo -archs "$exe")" = arm64 ] || { echo "error: not arm64 only" >&2; exit 1; }
[ "$(get DTPlatformName)" = iphoneos ] || { echo "error: not built for iPhone" >&2; exit 1; }
[ -f "$app/Assets.car" ] && get CFBundleIcons >/dev/null || { echo "error: no app icon" >&2; exit 1; }
for f in jetbrains_mono_regular.ttf jetbrains_mono_medium.ttf JetBrainsMono-OFL.txt exa-android-MIT.txt; do [ -f "$app/$f" ] || { echo "error: $f is missing" >&2; exit 1; }; done
[ ! -e "$app/embedded.mobileprovision" ] && [ ! -e "$app/PlugIns" ] || { echo "error: a profile or an extension" >&2; exit 1; }
if get NSAppTransportSecurity >/dev/null 2>&1; then echo "error: plain HTTP is allowed" >&2; exit 1; fi
codesign --verify --strict "$app"
if codesign --display --entitlements - --xml "$app" 2>/dev/null | grep -q '<key>'; then echo "error: entitlements" >&2; exit 1; fi
echo "ok: $(get CFBundleIdentifier) $(get CFBundleShortVersionString) ($(get CFBundleVersion)), iOS $(get MinimumOSVersion)+"
