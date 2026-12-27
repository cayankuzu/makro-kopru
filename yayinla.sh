#!/usr/bin/env bash
# Yeni sürüm yayınlar. Telefonlar bunu GitHub Releases'tan görür.
#   bash yayinla.sh kucuk "Ne değişti"   2.1.0 -> 2.1.1  sormadan, arka planda kurulur (OTA)
#   bash yayinla.sh buyuk "Ne değişti"   2.1.3 -> 2.2.0  bildirim gelir, uygulamadaki düğmeyle kurulur
#   bash yayinla.sh ayni  "Ne değişti"   SURUM dosyasındaki numarayla yayınlar
set -euo pipefail
cd "$(dirname "$0")"
[ $# -ge 2 ] || { sed -n 2,5p "$0"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Önce değişiklikleri kaydet (git commit)."; git status --short; exit 1; }
ESKI="$(tr -d '\r\n ' < SURUM)"; IFS=. read -r A B C <<< "$ESKI"
case "$1" in kucuk) V="$A.$B.$((C + 1))";; buyuk) V="$A.$((B + 1)).0";; ayni) V="$ESKI";; *) echo "kucuk, buyuk ya da ayni yaz"; exit 1;; esac
echo "$V" > SURUM; NOT="$2"
trap 'git checkout -q SURUM' ERR
SON="$(bash build.sh | tee /dev/stderr | tail -1)"; [[ "$SON" == *"$V"* ]]
"$(cygpath -m "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}")/build-tools/36.1.0/apksigner.bat" verify --print-certs MakroKopru.apk | grep -q 'O=MeMoDe' || { echo "Yayın anahtarıyla imzalanmamış, yayınlanmadı."; false; }
rm -rf build/yayin; mkdir -p build/yayin; cp MakroKopru.apk build/yayin/
V="$V" NOT="$NOT" python - <<'PY'
import hashlib, json, os, zipfile
v = os.environ["V"]; a, b, c = map(int, v.split(".")); apk = open("MakroKopru.apk", "rb").read()
json.dump({"kod": a * 10000 + b * 100 + c, "surum": v, "not": os.environ["NOT"], "boyut": len(apk), "sha256": hashlib.sha256(apk).hexdigest(),
           "apk": f"https://github.com/cayankuzu/makro-kopru/releases/download/v{v}/MakroKopru.apk"}, open("build/yayin/surum.json", "w", encoding="utf8"), ensure_ascii=False, indent=1)
with zipfile.ZipFile("build/yayin/MakroKopru-Kurulum.zip", "w", zipfile.ZIP_DEFLATED) as z:
    for f in ("MakroKopru.apk", "Baslat.bat", "OKU.txt"): z.write(f, "MakroKopru/" + f)
PY
sed -i "s|<span id=\"surum\">[^<]*|<span id=\"surum\">Sürüm $V|" web/index.html # site numarayı GitHub'dan okur; bu, ulaşamazsa görünen
git diff --quiet || git commit -qam "Sürüm $V"
trap - ERR
git tag "v$V"; git push -q origin HEAD "v$V"
gh release create "v$V" build/yayin/* --title "Makro Köprü $V" --notes "$NOT" --latest
