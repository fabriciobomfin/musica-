# Como o app se atualiza (pasta `apk/` do GitHub)

Mesmo molde do Lagann Emulator: o APK pronto fica no repositório e o app
busca na `main`:

- `apk/version.json` (versionCode, versionName, notes, apkUrl, sha256, size)
- `apk/Multiplayer-<versão>.apk`

O app baixa, confere tamanho, SHA-256, pacote, versão e assinatura, e instala.

## Publicar uma versão nova
1. Faça a mudança, aumente `versionCode`/`versionName` e escreva `notes`
   (no máximo 6 linhas) em `guren-player/version.json`.
2. Envie para a `main`. O GitHub compila e testa (`.github/workflows/app.yml`)
   e deixa o APK no ramo `capturas`.
3. Teste por cima da versão publicada: no ramo `candidata` (criado a partir da
   `main`), ponha `antigo.apk` (o de `apk/`) e `novo.apk` (o do passo 2 já
   assinado com a chave oficial). O `atualizacao.yml` confere que músicas,
   canais, playlists, favoritas, temas e ajustes continuam lá.
4. Assine e coloque na pasta:
   `CHAVE=... SENHA=... guren-player/ferramentas/publicar.sh Multiplayer-<versão>.apk`
5. Commit de `apk/` e push na `main`. Os celulares recebem dali.

## Assinatura
O Android só instala por cima se a chave for sempre a mesma. A chave oficial
(criada em 01/01/2027, apelido `guren`) **fica só com o Fabricio** e nunca
entra no repositório, que é público. Peça a ele os arquivos `guren.keystore`
e a senha; nunca gere outra como substituta.

## Versão de teste
`TESTE=1 ./build.sh` gera o "Multiplayer TESTE" (`com.sol.player.teste`), que
instala ao lado do original. Ele não se atualiza sozinho.
