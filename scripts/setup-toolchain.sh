#!/usr/bin/env bash
# One-time toolchain setup for macOS. Installs, without sudo:
#   - OpenJDK 17 via Homebrew (keg-only: does not change the system-wide Java)
#   - Android SDK command-line tools, platform-tools (adb), platform 35 and build-tools 35.0.0
#     into ~/Library/Android/sdk (about 1 GB)
# and writes local.properties so Gradle can find the SDK.
#
# sdkmanager will ask you to accept the Android SDK licences.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
CLT_ZIP_URL="https://dl.google.com/android/repository/commandlinetools-mac-11076708_latest.zip"

echo "== OpenJDK 17"
brew list openjdk@17 >/dev/null 2>&1 || brew install openjdk@17
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
"$JAVA_HOME/bin/java" -version

echo "== Android command-line tools -> $SDK"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  tmp="$(mktemp -d)"
  curl -fL -o "$tmp/clt.zip" "$CLT_ZIP_URL"
  unzip -q "$tmp/clt.zip" -d "$tmp"
  mkdir -p "$SDK/cmdline-tools"
  mv "$tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$tmp"
fi

echo "== SDK packages (accept the licences when asked)"
"$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses
"$SDK/cmdline-tools/latest/bin/sdkmanager" "platform-tools" "platforms;android-35" "build-tools;35.0.0"

echo "sdk.dir=$SDK" > "$PROJECT_DIR/local.properties"

echo
echo "Done. Next:"
echo "  source scripts/env.sh"
echo "  ./gradlew assembleDebug"
