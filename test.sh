#!/usr/bin/env bash
# Şarkı eşleştirme kurallarını bilgisayarda dener (telefon gerekmez).
set -euo pipefail
cd "$(dirname "$0")"
JAR="$(cygpath -m "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}")/platforms/android-36/android.jar"; mkdir -p build/test
MSYS_NO_PATHCONV=1 javac -encoding UTF-8 -Xlint:-options -classpath "$JAR" -d build/test src/tr/kopru/makro/Track.java test/tr/kopru/makro/*.java
MSYS_NO_PATHCONV=1 java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -classpath "build/test;$JAR" tr.kopru.makro.TrackTest
