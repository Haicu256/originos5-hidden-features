#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT_APK="$ROOT/../module/apk/OriginOS5Companion.apk"

ANDROID_JAR="/home/hn/Android/Sdk/platforms/android-34/android.jar"
BT="/home/hn/Android/Sdk/build-tools/34.0.0"
JAVAC="/usr/bin/javac"
KEYSTORE="${O5HF_KEYSTORE:-$ROOT/local_release.jks}"
KS_PASS="${O5HF_KS_PASS:-o5hf_local_key}"
KS_ALIAS="${O5HF_KS_ALIAS:-o5hf}"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias "$KS_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Haicu256, OU=OriginOS5, O=O5HF, L=VN, ST=VN, C=VN" >/dev/null 2>&1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

mkdir -p "$WORK/stubs_cls" "$WORK/app_cls" "$WORK/dex"

# 1. Compile Xposed API stubs (compile-only, never packaged into DEX)
find "$ROOT/stubs" -name '*.java' > "$WORK/stubs.list"
"$JAVAC" --release 8 -cp "$ANDROID_JAR" -d "$WORK/stubs_cls" @"$WORK/stubs.list"

# 2. Compile Companion module sources
find "$ROOT/java" -name '*.java' > "$WORK/app.list"
"$JAVAC" --release 8 -cp "$ANDROID_JAR:$WORK/stubs_cls" -d "$WORK/app_cls" @"$WORK/app.list"

# 3. Convert to classes.dex with d8
find "$WORK/app_cls" -name '*.class' > "$WORK/classes.list"
"$BT/d8" --min-api 26 --release --lib "$ANDROID_JAR" --classpath "$WORK/stubs_cls" \
  --output "$WORK/dex" @"$WORK/classes.list"

# 4. Package resources + manifest + assets with aapt
"$BT/aapt" package -f -M "$ROOT/AndroidManifest.xml" \
  -S "$ROOT/res" -A "$ROOT/assets" \
  -I "$ANDROID_JAR" -F "$WORK/unsigned.apk"

# 5. Add classes.dex
(cd "$WORK/dex" && zip -q -j "$WORK/unsigned.apk" classes.dex)

# 6. Align (4-byte page-aligned) & Sign (v2 + v3)
"$BT/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
mkdir -p "$(dirname "$OUT_APK")"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT_APK" "$WORK/aligned.apk"

"$BT/apksigner" verify --verbose "$OUT_APK" | head -n 6
ls -lh "$OUT_APK"
