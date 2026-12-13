#!/usr/bin/env bash
# Build Mystère Color without Gradle.
#   SDK=/path/with/android-35-platform-and-build-tools ./build.sh
# Needs: $SDK/android-35/android.jar and $SDK/android-15 (build-tools 35: aapt2, d8, zipalign, apksigner)
# Signing key: signing/mystere-color.p12 (+ signing/password.txt). Created on first build if absent:
# keep it, every later version must be signed with the same key to install as an update.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${SDK:-/root/sdk}
JAR=$SDK/android-35/android.jar
BT=$SDK/android-15
OUT=out
rm -rf $OUT && mkdir -p $OUT/res $OUT/gen $OUT/classes $OUT/dex

$BT/aapt2 compile --dir app/src/main/res -o $OUT/res/res.zip
$BT/aapt2 link -o $OUT/base.apk -I $JAR --manifest app/src/main/AndroidManifest.xml \
  --java $OUT/gen -A app/src/main/assets -0 bin -0 jpg -0 png --min-sdk-version 26 --target-sdk-version 34 \
  $OUT/res/res.zip
javac -source 8 -target 8 -encoding UTF-8 -Xlint:-options -bootclasspath $JAR:$BT/core-lambda-stubs.jar -d $OUT/classes \
  $(find $OUT/gen app/src/main/java -name '*.java')
$BT/d8 --release --lib $JAR --min-api 26 --output $OUT/dex $(find $OUT/classes -name '*.class')
cp $OUT/base.apk $OUT/unsigned.apk
(cd $OUT/dex && zip -q ../unsigned.apk classes.dex)
$BT/zipalign -f -p 4 $OUT/unsigned.apk $OUT/aligned.apk

mkdir -p signing
if [ ! -f signing/mystere-color.p12 ]; then
  head -c 24 /dev/urandom | base64 | tr -d '/+=' > signing/password.txt
  keytool -genkeypair -keystore signing/mystere-color.p12 -storetype PKCS12 -alias mystere \
    -keyalg RSA -keysize 3072 -validity 20000 -dname "CN=Mystere Color" \
    -storepass "$(cat signing/password.txt)" -keypass "$(cat signing/password.txt)" >/dev/null
fi
$BT/apksigner sign --ks signing/mystere-color.p12 --ks-pass file:signing/password.txt \
  --out $OUT/Mystere-Color.apk $OUT/aligned.apk
$BT/apksigner verify $OUT/Mystere-Color.apk
ls -la $OUT/Mystere-Color.apk
