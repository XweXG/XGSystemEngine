#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-/home/user/android-tools}"
JAVA_HOME="${JAVA_HOME:-/home/user/android-tools/jdk}"
BT="$SDK/bt/android-14"
JAR="$SDK/plat/android-13/android.jar"
KEYSTORE="$ROOT/keystore/xse-release.jks"
KS_PASS="${XSE_KS_PASS:?请先设置 XSE_KS_PASS 环境变量（签名口令不写入仓库）}"

if [ ! -f "$KEYSTORE" ]; then
  mkdir -p "$ROOT/keystore"
  "$JAVA_HOME/bin/keytool" -genkeypair -v -keystore "$KEYSTORE" -alias xse \
    -storetype PKCS12 -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=XG System Engine, OU=XSE, O=XG, L=Xiamen, ST=Fujian, C=CN" >/dev/null
fi

build_variant() {
  local name="$1" minapi="$2" minver="$3" outname="$4"
  local src="$ROOT/$name"
  local out="$ROOT/out/$name"
  rm -rf "$out" && mkdir -p "$out/classes" "$out/dex" "$out/res"

  "$JAVA_HOME/bin/javac" -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$JAR" -d "$out/classes" $(find "$src/src" "$ROOT/common/src" -name '*.java')
  find "$out/classes" -name '*.class' -print0 | \
    xargs -0 "$BT/d8" --release --lib "$JAR" --min-api "$minapi" --output "$out/dex"

  "$BT/aapt2" compile --dir "$src/res" -o "$out/res.zip"
  "$BT/aapt2" link -o "$out/base.apk" -I "$JAR" --manifest "$src/AndroidManifest.xml" \
    -R "$out/res.zip" --auto-add-overlay --min-sdk-version "$minapi" --target-sdk-version 33
  (cd "$out/dex" && zip -q "$out/base.apk" classes.dex)

  "$BT/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"
  "$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias xse \
    --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --out "$ROOT/out/$outname" "$out/aligned.apk"
  "$BT/apksigner" verify --print-certs "$ROOT/out/$outname" | head -4
}

build_variant full 24 "Android 7.0+" "XSE-Full-3.1.0.apk"
build_variant lite 19 "Android 4.4+" "XSE-Lite-3.1.0.apk"

ls -lh "$ROOT/out"/*.apk


