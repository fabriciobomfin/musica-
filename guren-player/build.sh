#!/bin/bash
# Build manual do Multiplayer (sem Gradle).
# Motivo: o sandbox bloqueia TCP de processos Java, e o daemon do Gradle
# se comunica por TCP em 127.0.0.1, entao o Gradle nao funciona aqui.
# Este script usa apenas ferramentas locais: aapt2, kotlinc, d8, apksigner.
#
# 1.3.3: embute o NewPipeExtractor v0.27.1 (motor primario, com PO token
# via WebView/BotGuard portado do NewPipe) + dependencias do POM dele
# (nanojson, jsoup 1.24.1, jsr305 3.0.2, protobuf-javalite 4.36.2,
# rhino+rhino-engine 1.8.1), com core library desugaring
# (desugar_jdk_libs_nio 2.1.5) e assets (po_token.html).
# O d8 das build-tools 34 quebra (NPE) no Rhino 1.8.1; por isso o dex usa
# o d8 das build-tools 35 (baixadas se faltarem).
set -e
cd "$(dirname "$0")"

SDK="$HOME/Android/sdk"
AAPT2="$SDK/build-tools/34.0.0/aapt2"
APKSIGNER="$SDK/build-tools/34.0.0/apksigner"
ZIPALIGN="$SDK/build-tools/34.0.0/zipalign"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KOTLINC="$HOME/kotlinc/bin/kotlinc"
KOTLIN_STDLIB="$HOME/kotlinc/lib/kotlin-stdlib.jar"
LAME_JAR="libs/aar/classes.jar"
# A versão mora só em version.json.
VERSION_CODE=$(python3 -c 'import json;print(json.load(open("version.json"))["versionCode"])')
VERSION_NAME=$(python3 -c 'import json;print(json.load(open("version.json"))["versionName"])')
OUT_APK="Guren-Player-$VERSION_NAME.apk"
# O código continua em com.sol.player; o app que o Android instala é
# com.multiplayer.app (nome Multiplayer). TESTE=1 gera um app separado.
MANIFEST="app/src/main/AndroidManifest.xml"
APP_ID="com.multiplayer.app"
OUT_APK="Multiplayer-$VERSION_NAME.apk"
if [ "${TESTE:-0}" = "1" ]; then
  mkdir -p build
  APP_ID="com.multiplayer.app.teste"
  sed -e 's/com\.multiplayer\.app\.updateprovider/com.multiplayer.app.teste.updateprovider/' \
      -e 's/android:label="Multiplayer"/android:label="Multiplayer TESTE"/g' \
      "$MANIFEST" > build/AndroidManifest-teste.xml
  MANIFEST="build/AndroidManifest-teste.xml"
  OUT_APK="Multiplayer-TESTE-$VERSION_NAME.apk"
fi
RENAME=(--rename-manifest-package "$APP_ID")

# --- dependencias do NewPipeExtractor (baixar se faltarem) ---
fetch_lib() { # arquivo url
  if [ ! -f "libs/$1" ]; then
    echo "baixando libs/$1"
    curl -fsSL -o "libs/$1" "$2"
  fi
}
mkdir -p libs
fetch_lib NewPipeExtractor-v0.27.1.jar \
  "https://jitpack.io/com/github/TeamNewPipe/NewPipeExtractor/v0.27.1/NewPipeExtractor-v0.27.1.jar"
fetch_lib nanojson.jar \
  "https://jitpack.io/com/github/TeamNewPipe/nanojson/e9d656ddb49a412a5a0a5d5ef20ca7ef09549996/nanojson-e9d656ddb49a412a5a0a5d5ef20ca7ef09549996.jar"
fetch_lib jsoup-1.24.1.jar \
  "https://repo1.maven.org/maven2/org/jsoup/jsoup/1.24.1/jsoup-1.24.1.jar"
fetch_lib jsr305-3.0.2.jar \
  "https://repo1.maven.org/maven2/com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2.jar"
fetch_lib protobuf-javalite-4.36.2.jar \
  "https://repo1.maven.org/maven2/com/google/protobuf/protobuf-javalite/4.36.2/protobuf-javalite-4.36.2.jar"
fetch_lib rhino-1.8.1.jar \
  "https://repo1.maven.org/maven2/org/mozilla/rhino/1.8.1/rhino-1.8.1.jar"
fetch_lib rhino-engine-1.8.1.jar \
  "https://repo1.maven.org/maven2/org/mozilla/rhino-engine/1.8.1/rhino-engine-1.8.1.jar"
fetch_lib desugar_jdk_libs_nio-2.1.5.jar \
  "https://dl.google.com/dl/android/maven2/com/android/tools/desugar_jdk_libs_nio/2.1.5/desugar_jdk_libs_nio-2.1.5.jar"
fetch_lib asm-9.7.1.jar \
  "https://repo1.maven.org/maven2/org/ow2/asm/asm/9.7.1/asm-9.7.1.jar"
fetch_lib desugar_jdk_libs_configuration_nio-2.1.5.jar \
  "https://dl.google.com/dl/android/maven2/com/android/tools/desugar_jdk_libs_configuration_nio/2.1.5/desugar_jdk_libs_configuration_nio-2.1.5.jar"

EXTRACTOR_JARS="libs/NewPipeExtractor-v0.27.1.jar:libs/nanojson.jar:libs/jsoup-1.24.1.jar:libs/jsr305-3.0.2.jar:libs/protobuf-javalite-4.36.2.jar:libs/rhino-1.8.1.jar:libs/rhino-engine-1.8.1.jar"
DESUGAR_JARS="libs/desugar_jdk_libs_nio-2.1.5.jar:libs/desugar_jdk_libs_configuration_nio-2.1.5.jar"

# --- d8 das build-tools 35 (o da 34 da NPE no Rhino 1.8.1) ---
D8="$SDK/build-tools/35.0.0/d8"
if [ ! -x "$D8" ]; then
  echo "baixando build-tools 35 (d8 compativel com Rhino 1.8.1)"
  TMP_BT="$(mktemp -d)"
  curl -fsSL -o "$TMP_BT/bt.zip" \
    "https://dl.google.com/android/repository/build-tools_r35_linux.zip"
  (cd "$TMP_BT" && unzip -q bt.zip)
  mkdir -p "$SDK/build-tools/35.0.0"
  cp -r "$TMP_BT"/android-15/* "$SDK/build-tools/35.0.0/"
  chmod +x "$SDK/build-tools/35.0.0/d8"
  rm -rf "$TMP_BT"
fi

BUILD="build/manual"
GEN="$BUILD/gen"
rm -rf "$BUILD"
mkdir -p "$GEN" "$BUILD/dex"

echo "== 0. patch Stream.toList do extractor (bug NPE do D8 no desugaring) =="
# NewPipeExtractor 0.27.1 (Java 17) usa Stream.toList() (API 34) em 2
# lugares; o D8 quebra com NPE ao desugar isso para min-api 26.
# Reescrevemos para collect(Collectors.toList()) num jar derivado;
# o jar original em libs/ fica intacto (kotlinc compila contra ele).
mkdir -p "$BUILD/patcher"
javac -encoding UTF-8 -cp libs/asm-9.7.1.jar -d "$BUILD/patcher" tools/PatchToList.java
java -cp "$BUILD/patcher:libs/asm-9.7.1.jar" PatchToList \
  libs/NewPipeExtractor-v0.27.1.jar "$BUILD/NewPipeExtractor-patched.jar"
# 2.0.0: jsr305 (só anotações) fora do dex; continua no classpath de compilação.
DEX_EXTRACTOR_JARS="$BUILD/NewPipeExtractor-patched.jar:libs/nanojson.jar:libs/jsoup-1.24.1.jar:libs/protobuf-javalite-4.36.2.jar:libs/rhino-1.8.1.jar:libs/rhino-engine-1.8.1.jar"

echo "== 1. aapt2 compile (recursos) =="
"$AAPT2" compile -o "$BUILD/compiled.zip" --dir app/src/main/res

# A tela Sobre mostra as novidades da própria versão.
cp version.json app/src/main/assets/version.json

echo "== 2. aapt2 link (APK + R.java) =="
"$AAPT2" link -o "$BUILD/app-unsigned.apk" \
  --manifest "$MANIFEST" \
  -I "$ANDROID_JAR" \
  -R "$BUILD/compiled.zip" \
  -A app/src/main/assets \
  --auto-add-overlay \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" "${RENAME[@]}" \
  --java "$GEN"

echo "== 3. kotlinc (fontes + R.java) =="
SOURCES=$(find app/src/main/java "$GEN" -name '*.kt' -o -name '*.java')
# shellcheck disable=SC2086
"$KOTLINC" -jvm-target 17 \
  -cp "$ANDROID_JAR:$LAME_JAR:$EXTRACTOR_JARS" -d "$BUILD/app.jar" \
  -Dkotlin.compiler.execution.strategy=in-process \
  $SOURCES

echo "== 4. d8 (dex com desugaring de core library) =="
unzip -o -q libs/desugar_jdk_libs_configuration_nio-2.1.5.jar \
  'META-INF/desugar/d8/desugar.json' -d "$BUILD"
# shellcheck disable=SC2086
"$D8" --lib "$ANDROID_JAR" --min-api 26 \
  --desugared-lib "$BUILD/META-INF/desugar/d8/desugar.json" \
  --output "$BUILD/dex" \
  "$BUILD/app.jar" "$KOTLIN_STDLIB" "$LAME_JAR" \
  $(echo "$DEX_EXTRACTOR_JARS:$DESUGAR_JARS" | tr ':' ' ')

echo "== 5. empacotar classes*.dex + libs nativas do LAME =="
python3 - "$BUILD/app-unsigned.apk" "$BUILD/dex" <<'PY'
import sys, zipfile, os, glob
apk, dexdir = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, 'a', zipfile.ZIP_DEFLATED) as z:
    for dex in sorted(glob.glob(os.path.join(dexdir, 'classes*.dex'))):
        z.write(dex, os.path.basename(dex))
        print('dex adicionado:', os.path.basename(dex), os.path.getsize(dex))
    # 2.6.0: sem x86/x86_64 (só emulador/ChromeOS; nenhum celular usa)
    # — APK ~237 KB menor. arm64 + armeabi-v7a cobrem os celulares.
    for abi in ('arm64-v8a', 'armeabi-v7a'):
        so = f'libs/aar/jni/{abi}/libandroidlame.so'
        if os.path.exists(so):
            z.write(so, f'lib/{abi}/libandroidlame.so')
            print('lib adicionada:', abi)
PY

echo "== 6. keystore debug (se nao existir) =="
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -v -keystore debug.keystore -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Sol Player, OU=Sol, O=Sol, L=Bahia, ST=BA, C=BR" >/dev/null 2>&1
fi

echo "== 7. zipalign + apksigner =="
"$ZIPALIGN" -f -p 4 "$BUILD/app-unsigned.apk" "$BUILD/app-aligned.apk"
# Assinatura oficial vem de variáveis de ambiente (segredos do GitHub);
# sem elas usa uma chave temporária, que só serve para testar.
"$APKSIGNER" sign --ks "${KEYSTORE_FILE:-debug.keystore}" \
  --ks-pass "pass:${KEYSTORE_PASS:-android}" \
  --key-pass "pass:${KEY_PASS:-${KEYSTORE_PASS:-android}}" \
  --ks-key-alias "${KEY_ALIAS:-androiddebugkey}" \
  --out app-debug.apk "$BUILD/app-aligned.apk"

cp app-debug.apk "$OUT_APK"

echo "== 8. verificacao =="
"$APKSIGNER" verify --verbose "$OUT_APK"
ls -lh "$OUT_APK"
sha256sum "$OUT_APK"
"$AAPT2" dump badging "$OUT_APK" | head -12
unzip -l "$OUT_APK"
echo "BUILD OK: $(pwd)/$OUT_APK"
