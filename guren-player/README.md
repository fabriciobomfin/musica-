# Guren Player — código-fonte

Player de música Android do Fabricio (antes Sol Player e Multi Play),
pacote `com.sol.player`, versão em `version.json`.

**Comece por [`docs/PROJETO.md`](docs/PROJETO.md)** — o que é o app, as
regras que não podem quebrar, arquitetura, como compilar, atualização
pelo GitHub, histórico e defeitos mapeados. O histórico detalhado
versão a versão está em `README-HISTORICO.md`.

Compilar (JDK 17 + Android SDK 34 + kotlinc 1.9.22; detalhes no
documento do projeto):

```bash
./build.sh          # gera o APK (TESTE=1 para o app separado de teste)
./test/run-tests.sh # 1.547 verificações JVM
```

A chave de assinatura oficial não está no repositório (fica com o
Fabricio). Como publicar uma versão: `ATUALIZACAO.md`.