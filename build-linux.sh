#!/usr/bin/env bash
# Build My OpenVPN APK on Linux/macOS without Gradle.
# Requires Android SDK build-tools 34, platform android-34 and JDK 17+.
#
#   ./build-linux.sh            # release APK
#   ./build-linux.sh --debug    # debuggable APK for CI/emulator tests
#
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
DEBUG=0
for arg in "$@"; do
  case "$arg" in
    --debug) DEBUG=1 ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  JDK="$JAVA_HOME"
else
  JDK="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
fi

[ -x "$BT/aapt2" ] || { echo "aapt2 not found in $BT" >&2; exit 1; }
[ -f "$PLATFORM" ] || { echo "android.jar not found at $PLATFORM" >&2; exit 1; }
[ -x "$JDK/bin/javac" ] || { echo "javac not found in $JDK" >&2; exit 1; }

VCODE="$(sed -n '1p' "$ROOT/version.txt" | tr -d '\r')"
VNAME="$(sed -n '2p' "$ROOT/version.txt" | tr -d '\r')"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/myopenvpn-build.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

echo "== prepare $VNAME ($VCODE) =="
cp "$ROOT/android/AndroidManifest.xml" "$WORK/"
cp -R "$ROOT/android/res" "$WORK/res"
cp -R "$ROOT/android/java" "$WORK/java"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex"
sed -i "s/android:versionCode=\"[^\"]*\"/android:versionCode=\"$VCODE\"/" "$WORK/AndroidManifest.xml"
sed -i "s/android:versionName=\"[^\"]*\"/android:versionName=\"$VNAME\"/" "$WORK/AndroidManifest.xml"
if [ "$DEBUG" = "1" ]; then
  sed -i 's/<application/<application android:debuggable="true"/' "$WORK/AndroidManifest.xml"
fi

echo "== resources =="
"$BT/aapt2" compile --dir "$WORK/res" -o "$WORK/res.zip"
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$WORK/AndroidManifest.xml" \
  --java "$WORK/gen" \
  -o "$WORK/base.apk" \
  --min-sdk-version 33 \
  --target-sdk-version 34 \
  --version-code "$VCODE" \
  --version-name "$VNAME" \
  "$WORK/res.zip"

echo "== java =="
find "$WORK/gen" "$WORK/java" -name '*.java' > "$WORK/sources.txt"
"$JDK/bin/javac" -encoding UTF-8 -source 17 -target 17 \
  -classpath "$PLATFORM" -nowarn -Xlint:-options \
  -d "$WORK/classes" @"$WORK/sources.txt"

echo "== dex =="
"$JDK/bin/jar" cf "$WORK/classes.jar" -C "$WORK/classes" .
"$BT/d8" --lib "$PLATFORM" --min-api 33 --output "$WORK/dex" "$WORK/classes.jar"

echo "== package =="
mkdir -p "$WORK/lib"
cp -R "$ROOT/android/jniLibs/." "$WORK/lib/"
(
  cd "$WORK"
  zip -q base.apk classes.dex
  zip -q -r base.apk lib
)
"$BT/zipalign" -f -p 4 "$WORK/base.apk" "$WORK/aligned.apk"

echo "== sign =="
if [ -n "${MYOPENVPN_KEYSTORE:-}" ] && [ -f "${MYOPENVPN_KEYSTORE:-}" ]; then
  KS="$MYOPENVPN_KEYSTORE"
else
  KS="$WORK/ci.keystore"
  "$JDK/bin/keytool" -genkeypair -keystore "$KS" -storepass android \
    -alias ci -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=My OpenVPN CI,O=CI,C=US" >/dev/null 2>&1
fi
if [ "$KS" = "${MYOPENVPN_KEYSTORE:-}" ]; then
  STOREPASS="${MYOPENVPN_STOREPASS:-myopenvpn}"
  ALIAS="${MYOPENVPN_ALIAS:-myopenvpn}"
  KEYPASS="${MYOPENVPN_KEYPASS:-$STOREPASS}"
else
  STOREPASS=android
  ALIAS=ci
  KEYPASS=android
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$ALIAS" \
  --ks-pass "pass:$STOREPASS" --key-pass "pass:$KEYPASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$WORK/app.apk" "$WORK/aligned.apk"
"$BT/apksigner" verify "$WORK/app.apk"

if [ "$DEBUG" = "1" ]; then
  OUT="$ROOT/my-open-vpn-debug.apk"
else
  OUT="$ROOT/my-open-vpn.apk"
fi
cp "$WORK/app.apk" "$OUT"
echo "APK: $OUT ($(du -h "$OUT" | cut -f1))"
