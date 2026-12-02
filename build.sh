#!/usr/bin/env bash
# Builds a signed release APK with aapt2 + javac (or ecj) + d8 + apksigner.
# Output: build/kiki-release.apk
set -euo pipefail
cd "$(dirname "$0")"

SDK_JAR=${SDK_JAR:-$HOME/android-sdk/android-36/android.jar}
# aapt2 may be too old to parse the newest platform jar's resources.arsc;
# allow a separate (older, parseable) jar just for resource linking.
AAPT_SDK_JAR=${AAPT_SDK_JAR:-$SDK_JAR}
# d8 may be too old to read the newest platform jar as --lib; allow a separate
# (older, readable) jar for the dexing lib path.
D8_LIB=${D8_LIB:-$SDK_JAR}
KEYSTORE=${KEYSTORE:-$(pwd)/.buddy-keys/release.jks}
APP_ID=${APP_ID:-app.elu.assistant}
JAVA_NAMESPACE=app.buddy.assistant
INFO=app/src/main/java/app/buddy/assistant/BuildInfo.java
VERSION_NAME=$(sed -n 's/.*VERSION = "\(.*\)";/\1/p' "$INFO")
VERSION_CODE=$(sed -n 's/.*VERSION_CODE = \([0-9]*\);/\1/p' "$INFO")
SRC=app/src/main
FLAVOR=${FLAVOR:-github}
OUT=build

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/assets"

# Native libraries: build from source if NDK/Termux clang is present, else use prebuilt arm64-v8a
if [[ ! -f $SRC/jniLibs/arm64-v8a/libproot.so ]]; then
  if [[ -d prebuilt/arm64-v8a ]] && ls prebuilt/arm64-v8a/*.so >/dev/null 2>&1; then
    mkdir -p "$SRC/jniLibs/arm64-v8a"
    cp prebuilt/arm64-v8a/*.so "$SRC/jniLibs/arm64-v8a/"
  else
    native/build.sh
  fi
fi

echo "1/6 Compiling resources"
aapt2 compile --dir "$SRC/res" -o "$OUT/res.zip"

echo "2/6 Linking resources and manifest"
sed "s|<manifest |<manifest package=\"$APP_ID\" |" "$SRC/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
cp -rL "$SRC/assets/"* "$OUT/assets/"
rm -rf "$OUT/assets/linux/test"
aapt2 link -I "$AAPT_SDK_JAR" --manifest "$OUT/AndroidManifest.xml" \
  --custom-package "$JAVA_NAMESPACE" \
  --min-sdk-version 30 --target-sdk-version 36 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -A "$OUT/assets" --java "$OUT/gen" -o "$OUT/base.apk" "$OUT/res.zip"

echo "3/6 Compiling Java"
if command -v javac >/dev/null 2>&1; then
  javac --release 8 -classpath "$SDK_JAR" -Xlint:-options -encoding UTF-8 \
    -d "$OUT/classes" $(find "$SRC/java" "app/src/$FLAVOR/java" "$OUT/gen" -name '*.java')
else
  BOOTCP="$SDK_JAR"
  [[ -n "${LAMBDA_STUB_JAR:-}" ]] && BOOTCP="$SDK_JAR:$LAMBDA_STUB_JAR"
  ecj -1.8 -bootclasspath "$BOOTCP" -encoding UTF-8 -nowarn \
    -d "$OUT/classes" $(find "$SRC/java" "app/src/$FLAVOR/java" "$OUT/gen" -name '*.java')
fi

echo "4/6 Dexing"
d8 --release --min-api 30 --lib "$D8_LIB" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "5/6 Packaging and aligning"
cp "$OUT/base.apk" "$OUT/unaligned.apk"
python3 - "$OUT/unaligned.apk" "$OUT/dex/classes.dex" "$SRC/jniLibs" <<'EOF'
import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
    jni = sys.argv[3]
    if os.path.isdir(jni):
        for abi in sorted(os.listdir(jni)):
            for name in sorted(os.listdir(os.path.join(jni, abi))):
                z.write(os.path.join(jni, abi, name), "lib/%s/%s" % (abi, name))
EOF
python3 tools/zipalign.py "$OUT/unaligned.apk" "$OUT/aligned.apk"

echo "6/6 Signing"
if [ ! -f "$KEYSTORE" ]; then
  echo "Creating release keystore at $KEYSTORE"
  mkdir -p "$(dirname "$KEYSTORE")"
  chmod 700 "$(dirname "$KEYSTORE")"
  PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  printf '%s' "$PASS" > "$(dirname "$KEYSTORE")/password"
  chmod 600 "$(dirname "$KEYSTORE")/password"
  keytool -genkeypair -keystore "$KEYSTORE" -alias elu -keyalg RSA -keysize 4096 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=Elu, O=Personal" >/dev/null 2>&1
fi
ALIAS=$(keytool -list -keystore "$KEYSTORE" -storepass:file "$(dirname "$KEYSTORE")/password" 2>/dev/null | grep PrivateKeyEntry | head -1 | cut -d, -f1)
ALIAS=${ALIAS:-elu}
apksigner sign --ks "$KEYSTORE" --ks-key-alias "$ALIAS" \
  --ks-pass "file:$(dirname "$KEYSTORE")/password" \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT/kiki-release.apk" "$OUT/aligned.apk"
apksigner verify "$OUT/kiki-release.apk"

ls -lh "$OUT/kiki-release.apk"
echo "Built $OUT/kiki-release.apk (Kiki v$VERSION_NAME, code $VERSION_CODE)"
