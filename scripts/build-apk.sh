#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ANDROID_DIR="$ROOT_DIR/android"
BUILD_DIR="$ROOT_DIR/build"
RES_FLAT_DIR="$BUILD_DIR/res-flat"
GEN_DIR="$BUILD_DIR/gen"
CLASSES_DIR="$BUILD_DIR/classes"
TEST_CLASSES_DIR="$BUILD_DIR/test-classes"
DEX_DIR="$BUILD_DIR/dex"

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$SDK_ROOT" ]]; then
  echo "ERROR: ANDROID_HOME / ANDROID_SDK_ROOT is not set." >&2
  exit 1
fi

BUILD_TOOLS_VERSION="${ANDROID_BUILD_TOOLS_VERSION:-34.0.0}"
COMPILE_SDK="${ANDROID_COMPILE_SDK:-30}"

ANDROID_JAR="$SDK_ROOT/platforms/android-$COMPILE_SDK/android.jar"
BUILD_TOOLS="$SDK_ROOT/build-tools/$BUILD_TOOLS_VERSION"
AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

for tool in "$ANDROID_JAR" "$AAPT2" "$D8" "$ZIPALIGN" "$APKSIGNER"; do
  if [[ ! -e "$tool" ]]; then
    echo "ERROR: Required Android SDK file missing: $tool" >&2
    exit 1
  fi
done

rm -rf "$RES_FLAT_DIR" "$GEN_DIR" "$CLASSES_DIR" "$TEST_CLASSES_DIR" "$DEX_DIR"
mkdir -p "$RES_FLAT_DIR" "$GEN_DIR" "$CLASSES_DIR" "$TEST_CLASSES_DIR" "$DEX_DIR"

echo "[1/6] Running protocol unit tests..."
javac -source 11 -target 11 -encoding UTF-8 -d "$TEST_CLASSES_DIR" \
  "$ANDROID_DIR/src/com/gcloud/xboxcontroller/XboxBleProtocol.java" \
  "$ANDROID_DIR/test/com/gcloud/xboxcontroller/XboxBleProtocolTest.java"
java -cp "$TEST_CLASSES_DIR" com.gcloud.xboxcontroller.XboxBleProtocolTest

echo "[2/6] Compiling resources with aapt2..."
"$AAPT2" compile --dir "$ANDROID_DIR/res" -o "$RES_FLAT_DIR/resources.zip"

APK_UNSIGNED="$BUILD_DIR/gcloud-controller-unsigned.apk"
APK_ALIGNED="$BUILD_DIR/gcloud-controller-aligned.apk"
APK_FINAL="$BUILD_DIR/gcloud-controller.apk"

echo "[3/6] Linking resources & generating R.java..."
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  --manifest "$ANDROID_DIR/AndroidManifest.xml" \
  --java "$GEN_DIR" \
  -o "$APK_UNSIGNED" \
  "$RES_FLAT_DIR/resources.zip"

echo "[4/6] Compiling Java sources..."
mapfile -t JAVA_FILES < <(find "$ANDROID_DIR/src" "$GEN_DIR" -name "*.java" | sort)
javac -source 11 -target 11 -encoding UTF-8 -classpath "$ANDROID_JAR" -d "$CLASSES_DIR" "${JAVA_FILES[@]}"

echo "[5/6] Dexing bytecode with d8..."
mapfile -t CLASS_FILES < <(find "$CLASSES_DIR" -name "*.class" | sort)
"$D8" --min-api 28 --lib "$ANDROID_JAR" --output "$DEX_DIR" "${CLASS_FILES[@]}"

(cd "$DEX_DIR" && jar uf "$APK_UNSIGNED" classes.dex)

echo "[6/6] Zipaligning and signing APK..."
"$ZIPALIGN" -f -p 4 "$APK_UNSIGNED" "$APK_ALIGNED"

KEYSTORE="${ANDROID_KEYSTORE_PATH:-$BUILD_DIR/debug.keystore}"
KEY_ALIAS="${ANDROID_KEY_ALIAS:-gcloud}"
STORE_PASS="${ANDROID_KEYSTORE_PASS:-android}"
KEY_PASS="${ANDROID_KEY_PASS:-android}"

if [[ ! -f "$KEYSTORE" ]]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$STORE_PASS" -keypass "$KEY_PASS" \
    -dname "CN=GCloudController,O=gcloud-xbox-controller,C=US" >/dev/null 2>&1
fi

"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$STORE_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --out "$APK_FINAL" \
  "$APK_ALIGNED"

"$APKSIGNER" verify --verbose "$APK_FINAL" >/dev/null
echo "Built & verified APK: $APK_FINAL"
