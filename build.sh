#!/bin/bash
# Super-lightweight APK build: aapt2 + javac + d8 + apksigner (no Gradle)
set -e
BASE=/var/tmp/morsebuild
export JAVA_HOME="$BASE/tools/jdk17"
export ANDROID_HOME="$BASE/tools/sdk"
export PATH="$JAVA_HOME/bin:$PATH"

APP=/home/user/morse-app
OUTNAME=${1:-morse.apk}
OUT=$APP/out
rm -rf "$OUT" && mkdir -p "$OUT"

AAPT2="$ANDROID_HOME/build-tools/35.0.0/aapt2"
D8="$ANDROID_HOME/build-tools/35.0.0/d8"
ZIPALIGN="$ANDROID_HOME/build-tools/35.0.0/zipalign"
APKSIGNER="$ANDROID_HOME/build-tools/35.0.0/apksigner"

ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"

echo "=== 1. compile resources ==="
mkdir -p "$OUT/res"
"$AAPT2" compile --dir "$APP/src/main/res" -o "$OUT/res/compiled.zip"

echo "=== 2. link (also generates R.java) ==="
mkdir -p "$OUT/gen"
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  "$OUT/res/compiled.zip" \
  --manifest "$APP/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 21 \
  --target-sdk-version 35 \
  --version-code 1 \
  --version-name 0.1.0 \
  -o "$OUT/base.apk"

echo "=== 3. javac ==="
mkdir -p "$OUT/classes"
find "$APP/src/main/java" -name "*.java" > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -source 8 -target 8 -nowarn \
  -cp "$ANDROID_JAR:$OUT/gen" \
  -d "$OUT/classes" \
  @"$OUT/sources.txt" \
  $(find "$OUT/gen" -name "*.java")

echo "=== 4. d8 ==="
mkdir -p "$OUT/dex"
"$D8" --release --lib "$ANDROID_JAR" \
  --output "$OUT/dex" \
  $(find "$OUT/classes" -name "*.class")

echo "=== 5. add dex to apk (classes.dex must be at ROOT) ==="
( cd "$OUT" && cp dex/classes.dex . && zip -q base.apk classes.dex )
( cd "$OUT" && unzip -l base.apk | grep -E "\.dex|\.arsc|AndroidManifest" )

echo "=== 6. zipalign ==="
"$ZIPALIGN" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

echo "=== 7. sign ==="
KS=/home/user/private-signing/dns-vless-lite.jks
PASS=$(cat /home/user/private-signing/dns-vless-lite.password)
"$APKSIGNER" sign --ks "$KS" --ks-key-alias dns-vless-lite --ks-pass pass:"$PASS" \
  --key-pass pass:"$PASS" --out "$OUT/$OUTNAME" "$OUT/aligned.apk"
"$APKSIGNER" verify --print-certs "$OUT/$OUTNAME" | head -3

echo "=== 8. verify apk ==="
unzip -l "$OUT/$OUTNAME" | tail -5
ls -la "$OUT/$OUTNAME"
echo "=== DONE: $OUT/$OUTNAME ==="
