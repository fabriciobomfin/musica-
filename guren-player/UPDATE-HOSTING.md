# Atualização dentro do app — hospedagem no Google Drive (item 61)

Desde a 1.14.0 o aplicativo (Sol Player até a 1.16.0, Multi Play da 2.0.0 à 2.15.2, Guren Player da 2.16.0 em diante) se atualiza pelo próprio app. Os arquivos
ficam na pasta **“Sol Player”** do Google Drive do Fabricio, compartilhados
por link (anyone reader, `allowFileDiscovery=false` — discreto, só quem tem
o link). **Nunca criar arquivos novos**: a cada versão, substituir o
conteúdo mantendo o mesmo fileId, senão o app instalado não encontra.
Nas renomeações (2.0.0 Multi Play, 2.16.0 Guren Player), pasta e arquivos do Drive
continuam com os nomes antigos de propósito — renomear arriscaria
quebrar o atualizador de quem está na 1.16.0.

## Arquivos fixos

| Arquivo | fileId |
|---|---|
| Pasta “Sol Player” | `1eHODd9Cnpcji8lyQmVX_UQ1iEyN2VEqW` |
| `version.json` | `1RcZniTNQtZYeWQ4mUAw0AHz9f6569aXW` |
| `Sol-Player.apk` | `1Ax8XJcnob21FhWu49_t9dQ4ZO450BVwC` |

URLs que o app usa (constantes em `UpdateChecker.kt`):

- version.json: `https://drive.google.com/uc?export=download&id=1RcZniTNQtZYeWQ4mUAw0AHz9f6569aXW`
- APK: `https://drive.usercontent.google.com/download?id=1Ax8XJcnob21FhWu49_t9dQ4ZO450BVwC&export=download&confirm=t`
  (sem `confirm=t` o Drive devolve página HTML de confirmação; o app
  detecta HTML, tenta com `confirm=t` e nunca abre instalador inválido)

## Publicar uma versão nova (passo a passo)

1. Compilar e validar o APK (mesma keystore, versionCode maior).
2. Atualizar `version.json` na raiz do projeto:
   `versionCode`, `versionName`, `notes` curtas em pt-BR,
   `apkUrl` (a URL do APK acima), `sha256` e `size` do APK novo.
3. Substituir o conteúdo dos dois arquivos no Drive mantendo os IDs
   (conector Google Drive, `files update --upload <arquivo>` no fileId):
   primeiro o APK, depois o `version.json` — assim o app nunca anuncia
   uma versão cujo APK ainda é o antigo.
4. Conferir por fora: baixar as duas URLs com curl e comparar o
   SHA-256 do APK baixado com o do `version.json`.
5. Avisar o Fabricio: ele abre o app e o aviso de atualização aparece
   (checagem automática no máximo a cada 30 min; manual em
   Configurações → Verificar atualização mostra na hora, direto
   na versão mais recente).

## Como o app se comporta

- Checagem silenciosa ao abrir, no máximo a cada 30 min; sem internet ou
  sem versão nova, nada aparece. Desde a 2.7.1, aviso/APK pendente
  é reconsultado antes de mostrar/instalar quando o intervalo
  vence: se saiu uma versão mais nova, a antiga é descartada e
  a atualização vai direto para a última, sem intermediária.
  A verificação manual sempre consulta na hora e pula
  intermediárias, ignorando adiamento.
- Aviso com versão e notas: **Atualizar agora** baixa com progresso
  cancelável, valida tamanho/hash e abre o instalador do Android
  (permissão única de “instalar apps desconhecidos” pedida só nesse
  momento). **Depois** adia aquela versão; uma mais nova volta a avisar.
- Segurança: só aceita `apkUrl` https do Drive com o fileId conhecido e
  versionCode maior que o instalado. Nenhum token/senha no app.
- Erros ficam em Baixar → engrenagem → Último log.
