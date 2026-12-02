#!/bin/bash
# Build manual "MusangAPI" tanpa Gradle.
# Pola yang sama seperti ngewed-flow-app (Gradle daemon tidak bisa
# berkomunikasi di VM ini).
# Langkah: aapt2 compile -> aapt2 link -> javac -> jar + d8 -> zipalign -> apksigner.
set -e
export JAVA_HOME=~/java/jdk-17
export ANDROID_HOME=~/Android/sdk
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/34.0.0"
APP=~/workspace/musangapi-app
cd "$APP"

rm -rf build-manual
mkdir -p build-manual/compiled build-manual/classes build-manual/dex build-manual/gen

echo "== 1. aapt2 compile (resources) =="
"$BT/aapt2" compile --dir app/src/main/res -o build-manual/compiled.zip

echo "== 2. aapt2 link (APK + R.java) =="
"$BT/aapt2" link -o build-manual/app-unaligned.apk \
  --manifest app/src/main/AndroidManifest.xml \
  -I "$ANDROID_HOME/platforms/android-34/android.jar" \
  --java build-manual/gen \
  --min-sdk-version 24 --target-sdk-version 34 \
  --auto-add-overlay \
  build-manual/compiled.zip

echo "== 3. javac =="
find app/src/main/java -name '*.java' > build-manual/sources.txt
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 -nowarn \
  -bootclasspath "$ANDROID_HOME/platforms/android-34/android.jar" \
  -d build-manual/classes \
  @build-manual/sources.txt build-manual/gen/com/ngewed/musangapi/R.java

echo "== 4. jar + d8 (dex) =="
"$JAVA_HOME/bin/jar" --create --file build-manual/classes.jar \
  -C build-manual/classes .
"$BT/d8" --lib "$ANDROID_HOME/platforms/android-34/android.jar" \
  --min-api 24 --output build-manual/dex build-manual/classes.jar

echo "== 5. tambah classes.dex ke APK =="
python3 - <<'EOF'
import zipfile
with zipfile.ZipFile('build-manual/app-unaligned.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build-manual/dex/classes.dex', 'classes.dex')
EOF

echo "== 6. zipalign =="
"$BT/zipalign" -f 4 build-manual/app-unaligned.apk build-manual/app-aligned.apk

echo "== 7. keystore debug (buat sekali) =="
if [ ! -f "$APP/debug.keystore" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$APP/debug.keystore" \
    -alias androiddebugkey -storepass android -keypass android \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" -noprompt
fi

echo "== 8. apksigner sign =="
"$BT/apksigner" sign --ks "$APP/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out build-manual/app-debug.apk build-manual/app-aligned.apk

echo "== 9. verifikasi =="
"$BT/apksigner" verify build-manual/app-debug.apk
"$BT/aapt2" dump badging build-manual/app-debug.apk
ls -la build-manual/app-debug.apk

echo "== 10. salin ke your_files =="
cp build-manual/app-debug.apk ~/workspace/your_files/musangapi.apk
sha256sum ~/workspace/your_files/musangapi.apk
echo MANUAL_BUILD_OK
