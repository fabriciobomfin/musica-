#!/bin/bash
# Publica uma atualização: assina o APK com a chave oficial (que fica
# fora do repositório) e o coloca em apk/, de onde o app busca.
#
#   CHAVE=/caminho/guren.keystore SENHA=/caminho/senha.txt \
#     ./ferramentas/publicar.sh /caminho/Guren-Player-<versão>.apk
set -euo pipefail
: "${CHAVE:?aponte para o arquivo da chave}"
: "${SENHA:?aponte para o arquivo com a senha}"
APK="$(realpath "$1")"
cd "$(dirname "$0")/.."
VERSAO=$(python3 -c 'import json;print(json.load(open("version.json"))["versionName"])')
APKSIGNER="${APKSIGNER:-apksigner}"
mkdir -p ../apk
SAIDA="../apk/Guren-Player-$VERSAO.apk"
"$APKSIGNER" sign --ks "$CHAVE" --ks-key-alias "${APELIDO:-guren}" \
  --ks-pass "file:$SENHA" --key-pass "file:$SENHA" --out "$SAIDA" "$APK"
rm -f "$SAIDA.idsig"
"$APKSIGNER" verify --print-certs "$SAIDA" | grep -i "SHA-256"
# Só a versão atual fica na pasta.
find ../apk -name 'Guren-Player-*.apk' ! -name "Guren-Player-$VERSAO.apk" -delete
SAIDA="$SAIDA" VERSAO="$VERSAO" python3 - <<'PY'
import hashlib, json, os
v = json.load(open("version.json"))
apk = open(os.environ["SAIDA"], "rb").read()
v["apkUrl"] = ("https://raw.githubusercontent.com/fabriciobomfin/musica-/main/apk/"
               "Guren-Player-%s.apk" % os.environ["VERSAO"])
v["sha256"] = hashlib.sha256(apk).hexdigest()
v["size"] = len(apk)
json.dump(v, open("../apk/version.json", "w"), ensure_ascii=False, indent=2)
PY
echo "Pronto: apk/. Falta só commit e push na main."
