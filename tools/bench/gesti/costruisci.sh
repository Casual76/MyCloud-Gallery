#!/bin/bash
# Costruisce l'APK dei gesti di misura, senza Gradle: prove su JVM, poi aapt2, javac, d8, zipalign e firma con la chiave di debug.
# uso: costruisci.sh <apk di arrivo>
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/android-sdk}; BT=$SDK/build-tools/36.0.0; JAR=$SDK/platforms/android-36/android.jar
OUT=$(realpath -m "$1"); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/prove" "$T/finti" "$T/classi" "$T/dex" "$(dirname "$OUT")"
javac --release 17 -Xlint:all -Werror -d "$T/prove" src/dev/pampa/mycloudgallery/gesti/Letture.java prove/ProvaLetture.java
java -cp "$T/prove" dev.pampa.mycloudgallery.gesti.ProvaLetture
javac --release 17 -Xlint:all -Werror -d "$T/finti" $(find prove/finti -name '*.java') src/dev/pampa/mycloudgallery/gesti/*.java prove/ProvaGesti.java
java -cp "$T/finti" dev.pampa.mycloudgallery.gesti.ProvaGesti
javac --release 17 -Xlint:all,-options -Werror -cp "$JAR" -d "$T/classi" src/dev/pampa/mycloudgallery/gesti/*.java
"$BT/d8" --release --min-api 35 --lib "$JAR" --output "$T/dex" $(find "$T/classi" -name '*.class')
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --version-code 1 --version-name 1 -o "$T/base.apk"
# Data fissa nello zip: dagli stessi sorgenti esce la stessa impronta.
python3 -c "import sys,zipfile;z=zipfile.ZipFile(sys.argv[1],'a');z.writestr(zipfile.ZipInfo('classes.dex',(2026,1,1,0,0,0)),open(sys.argv[2],'rb').read(),zipfile.ZIP_DEFLATED);z.close()" \
  "$T/base.apk" "$T/dex/classes.dex"
"$BT/zipalign" -f 4 "$T/base.apk" "$T/allineato.apk"
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --ks-key-alias androiddebugkey --out "$T/firmato.apk" "$T/allineato.apk"
"$BT/apksigner" verify --min-sdk-version 35 "$T/firmato.apk"
mv "$T/firmato.apk" "$OUT"; stat -c '%s byte  %n' "$OUT"; sha256sum "$OUT"
