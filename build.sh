#!/bin/bash
set -euo pipefail
export PATH=/tmp/kotlinc/bin:$PATH
SRC_DIR="$(cd "$(dirname "$0")" && pwd)"
B="/tmp/elite_vittal_build"
rm -rf "$B" && mkdir -p "$B/classes" "$B/dex" "$B/res"

kotlinc -no-stdlib \
  -cp "/tmp/android34.jar:/tmp/kotlinc/lib/kotlin-stdlib.jar" \
  -jvm-target 1.8 \
  -d "$B/classes" \
  "$SRC_DIR/java/com/example/ttdpicker/"*.kt

JAVA_TOOL_OPTIONS=-Xmx3g dalvik-exchange --dex \
  --min-sdk-version=26 --no-strict \
  --output="$B/dex/classes.dex" "$B/classes" /tmp/stdlib

cp -r "$SRC_DIR/res/." "$B/res/"
aapt package -f -M "$SRC_DIR/AndroidManifest.xml" -S "$B/res" \
  -I /tmp/android34.jar -F "$B/unsigned.apk" \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code "${VC:-24}" --version-name "${VN:-24.1-vittal}"

(cd "$B/dex" && aapt add ../unsigned.apk classes.dex >/dev/null)
zipalign -p -f 4 "$B/unsigned.apk" "$B/aligned.apk"

KS="${KS:-/tmp/keys/elite-vittal-signing-key.jks}"
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -storepass vittal123 -keypass vittal123 \
    -alias vittal -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Elite Vittal" >/dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:vittal123 --key-pass pass:vittal123 \
  --out "$SRC_DIR/Elite-Vittal-signed.apk" "$B/aligned.apk"
apksigner verify "$SRC_DIR/Elite-Vittal-signed.apk"
echo "BUILD_OK: $SRC_DIR/Elite-Vittal-signed.apk"
