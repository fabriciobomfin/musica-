#!/bin/bash
# Roda dentro do emulador: instala, abre o app e checa se travou.
set -u
APK="guren-player/Guren-Player-2.16.3.apk"
PKG="com.sol.player"

adb install -r "$APK" || { echo "Falha ao instalar o APK"; exit 1; }
adb shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO 2>/dev/null || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb logcat -c
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1
sleep 25
adb shell screencap -p /sdcard/tela-inicial.png
adb pull /sdcard/tela-inicial.png tela-inicial.png

# Só conta travamento do próprio app (ignora outros apps do emulador, como o Gmail)
TRAVOU=$(adb logcat -d | grep -A3 "FATAL EXCEPTION" | grep -c "Process: $PKG")
if [ "$TRAVOU" -gt 0 ]; then
  echo "O APP TRAVOU. Erros encontrados:"
  adb logcat -d | grep -A 25 "Process: $PKG" | head -80
  exit 1
fi

PID=$(adb shell pidof "$PKG" | tr -d '\r')
if [ -z "$PID" ]; then
  echo "O app não está rodando (fechou sozinho)."
  exit 1
fi
echo "App abriu e continua rodando (pid $PID)."
