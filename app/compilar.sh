#!/usr/bin/env bash
# Compila fotos-al-dia.apk sin Gradle. En Ubuntu:
#   apt install default-jdk aapt apksigner zipalign dalvik-exchange libandroid-json-java zip
# Necesita: ANDROID_JAR (android.jar de la API 35), JAR_RECURSOS (el de la API 34, si aapt2 es antiguo), LLAVE y CLAVE_LLAVE.
# dalvik-exchange no admite lambdas. Para publicar una versión nueva, sube VERSION y usa la misma llave.
set -eo pipefail
export LC_ALL=C.UTF-8
cd "$(dirname "$0")"
J=/usr/share/java/com.android.json.jar
S="$(mktemp -d)"; trap 'rm -rf "$S"' EXIT
mkdir "$S/p" "$S/clases"
javac -nowarn -encoding UTF-8 -cp $J -d "$S/p" src/es/fotosaldia/{Fallo,Turno,Historial,Ordenes,Hash,Graph,Movil,Motor,Nombres,Mudanza,Rastro,Cola,Papelera,Copia,Reconocedor,Buscador,Mejores}.java ../pruebas/Pruebas.java
java -Dsun.net.httpserver.nodelay=true -cp "$S/p:$J" es.fotosaldia.Pruebas | grep BIEN
VERSION="${VERSION:?Falta VERSION, por ejemplo VERSION=2}"
SALIDA=../fotos-al-dia.apk
aapt2 compile --dir res -o "$S/res.zip"
aapt2 link -I "${JAR_RECURSOS:-$ANDROID_JAR}" --manifest AndroidManifest.xml --java "$S/gen" -o "$S/base.apk" \
  --min-sdk-version 30 --target-sdk-version 35 --version-code "$VERSION" --version-name "$VERSION" "$S/res.zip"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$ANDROID_JAR" -d "$S/clases" \
  $(find src terceros/java "$S/gen" -name '*.java')
JAVA_XMX=2g dalvik-exchange --dex --min-sdk-version=28 --output="$S/classes.dex" "$S/clases"
cp -r lib assets "$S/"
(cd "$S" && zip -qrD -9 base.apk classes.dex lib assets)
zipalign -f 4 "$S/base.apk" "$S/lista.apk"
apksigner sign --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --min-sdk-version 23 --ks "$LLAVE" --ks-pass env:CLAVE_LLAVE --out "$SALIDA" "$S/lista.apk"
apksigner verify --print-certs "$SALIDA" | grep -v WARNING
echo "$VERSION" > ../version.txt
