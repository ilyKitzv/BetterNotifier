#!/usr/bin/env bash
# Source this file to get Java, the Android SDK and adb for this project:
#   source scripts/env.sh
if [ -z "${JAVA_HOME:-}" ] && command -v brew >/dev/null 2>&1; then
  export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
fi
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
