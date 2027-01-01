#!/bin/bash
# Reproduz o erro do celular dele: um com.sol.player "desinstalado" mas com
# resto guardado, assinado com outra chave. Depois instala o app novo.
NOVO="$1"
VELHO="$(ls apk/Guren-Player-*.apk 2>/dev/null | head -1)"
[ -n "$VELHO" ] || exit 0
mkdir -p resultado
SAIDA=resultado/instalacao.txt
SIGNER="$ANDROID_HOME/build-tools/34.0.0/apksigner"
keytool -genkeypair -keystore /tmp/antiga.ks -storepass android -keypass android \
  -alias antiga -keyalg RSA -keysize 2048 -validity 100 -dname CN=antiga
"$SIGNER" sign --ks /tmp/antiga.ks --ks-pass pass:android --out /tmp/antigo.apk "$VELHO"
adb uninstall com.multiplayer.app >/dev/null 2>&1
adb uninstall com.sol.player >/dev/null 2>&1
{
  echo "1) instala o antigo (chave antiga):"; adb install /tmp/antigo.apk 2>&1
  echo "2) desinstala deixando o resto guardado:"; adb shell pm uninstall -k com.sol.player 2>&1
  echo "3) tenta o 2.18.0 (chave nova):"; adb install -r "$VELHO" 2>&1
  echo "4) instala o Multiplayer:"; adb install "$NOVO" 2>&1
  echo "5) abre:"; adb shell am start -W -n com.multiplayer.app/com.sol.player.MainActivity 2>&1
  sleep 5; echo "processo: $(adb shell pidof com.multiplayer.app)"
} | tee "$SAIDA"
