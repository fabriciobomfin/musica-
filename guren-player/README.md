# Guren Player — código-fonte 2.16.3

Player de música Android do Fabricio (antes Sol Player e Multi Play),
pacote `com.sol.player`, versionCode 72.

**Comece por [`docs/PROJETO.md`](docs/PROJETO.md)** — o que é o app, as
regras que não podem quebrar, arquitetura, como compilar, atualização
pelo Google Drive, histórico e defeitos mapeados. O histórico detalhado
versão a versão está em `README-HISTORICO.md`.

Compilar (JDK 17 + Android SDK 34 + kotlinc 1.9.22; detalhes no
documento do projeto):

```bash
./build.sh          # gera Guren-Player-2.16.3.apk
./test/run-tests.sh # 1.547 verificações JVM
```

A chave de assinatura original não está neste pacote: sem ela o build
gera uma chave debug própria, que serve para testar mas não atualiza por
cima a instalação existente.
