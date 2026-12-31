#!/bin/bash
# Testes JVM do Multi Play (sem rede, sem aparelho).
# Compila as fontes do app + test/TestMain.kt com kotlinc e roda na JVM.
# org.json real vem ANTES do android.jar no classpath de execução
# (o org.json do android.jar é stub e lança "Stub!").
set -e
cd "$(dirname "$0")/.."

SDK="$HOME/Android/sdk"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KOTLINC="$HOME/kotlinc/bin/kotlinc"
KOTLIN_STDLIB="$HOME/kotlinc/lib/kotlin-stdlib.jar"
EXTRACTOR_JARS="libs/NewPipeExtractor-v0.27.1.jar:libs/nanojson.jar:libs/jsoup-1.24.1.jar:libs/jsr305-3.0.2.jar:libs/protobuf-javalite-4.36.2.jar:libs/rhino-1.8.1.jar:libs/rhino-engine-1.8.1.jar"
LAME_JAR="libs/aar/classes.jar"

mkdir -p test/.cache
if [ ! -f test/.cache/org.json.jar ]; then
  echo "baixando org.json (só para os testes JVM)"
  curl -fsSL -o test/.cache/org.json.jar \
    "https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar"
fi
for jar in $(echo "$EXTRACTOR_JARS" | tr ':' ' '); do
  if [ ! -f "$jar" ]; then
    echo "Falta $jar — rode ./build.sh uma vez para baixar as libs." >&2
    exit 1
  fi
done

# R.java gerado pelo build manual (se não existir, gera um mínimo via aapt2)
GEN="build/manual/gen"
if [ ! -f "$GEN/com/sol/player/R.java" ] || \
   [ -n "$(find app/src/main/res app/src/main/AndroidManifest.xml \
       -newer "$GEN/com/sol/player/R.java" -print -quit)" ]; then
  echo "gerando R.java via aapt2"
  mkdir -p "$GEN" build/manual
  "$SDK/build-tools/34.0.0/aapt2" compile -o build/manual/compiled.zip \
    --dir app/src/main/res
  "$SDK/build-tools/34.0.0/aapt2" link -o build/manual/app-unsigned.apk \
    --manifest app/src/main/AndroidManifest.xml \
    -I "$ANDROID_JAR" -R build/manual/compiled.zip \
    -A app/src/main/assets --auto-add-overlay \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code 64 --version-name 2.14.0 --java "$GEN"
fi

SOURCES=$(find app/src/main/java "$GEN" -name '*.kt' -o -name '*.java')
echo "== compilando app + testes =="
# shellcheck disable=SC2086
"$KOTLINC" -jvm-target 17 \
  -cp "$ANDROID_JAR:$LAME_JAR:$EXTRACTOR_JARS:test/.cache/org.json.jar" \
  -d test/.cache/test.jar \
  -Dkotlin.compiler.execution.strategy=in-process \
  $SOURCES test/TestMain.kt

echo "== rodando testes =="
java -cp "test/.cache/test.jar:test/.cache/org.json.jar:$KOTLIN_STDLIB:$EXTRACTOR_JARS:$LAME_JAR:$ANDROID_JAR" \
  com.sol.player.TestMainKt
