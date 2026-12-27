#!/usr/bin/env bash
# Kullanım: bash build.sh  ->  MakroKopru.apk (sürüm: SURUM dosyası)
# İmza: MAKRO_IMZA klasöründeki makro-kopru.jks + sifre.txt. Yoksa hata ayıklama anahtarı kullanılır; o APK yayındaki sürümün üzerine kurulmaz.
set -euo pipefail
cd "$(dirname "$0")"
SDK="$(cygpath -m "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}")"; BT="$SDK/build-tools/36.1.0"; JAR="$SDK/platforms/android-36/android.jar"
V="$(tr -d '\r\n ' < SURUM)"; IFS=. read -r A B C <<< "$V"; KOD=$((A * 10000 + B * 100 + C))
rm -rf build; mkdir -p build/classes build/dex build/stubs build/gen
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml --java build/gen --version-code $KOD --version-name "$V" build/res.zip
javac -encoding UTF-8 -Xlint:-options -source 17 -target 17 -classpath "$JAR" -d build/stubs stubs/android/app/*.java
MSYS_NO_PATHCONV=1 javac -encoding UTF-8 -Xlint:-options -source 17 -target 17 -classpath "build/stubs;$JAR" -d build/classes build/gen/tr/kopru/makro/R.java src/tr/kopru/makro/*.java
"$BT/d8.bat" --release --min-api 33 --lib "$JAR" --classpath build/stubs --output build/dex $(find build/classes -name '*.class')
(cd build/dex && python -c "import zipfile;z=zipfile.ZipFile('../base.apk','a',zipfile.ZIP_DEFLATED);z.write('classes.dex')")
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk
K="$(cygpath -m "${MAKRO_IMZA:-$USERPROFILE/Desktop/app_secrets/MakroKopru_secrets}")"
if [ -f "$K/makro-kopru.jks" ]; then IMZA=(--ks "$K/makro-kopru.jks" --ks-pass "file:$K/sifre.txt"); else echo "UYARI: yayın anahtarı yok, hata ayıklama anahtarıyla imzalanıyor"; IMZA=(--ks "$(cygpath -m "$USERPROFILE")/.android/debug.keystore" --ks-pass pass:android); fi
"$BT/apksigner.bat" sign "${IMZA[@]}" --v4-signing-enabled false --out MakroKopru.apk build/aligned.apk
"$BT/apksigner.bat" verify MakroKopru.apk && echo "MakroKopru.apk $V ($KOD) $(stat -c %s MakroKopru.apk) bayt"
