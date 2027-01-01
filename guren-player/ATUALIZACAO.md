# Como o app se atualiza (GitHub Releases)

## Publicar uma versão nova
1. Faça a mudança no código.
2. Em `version.json`, aumente `versionCode` (e `versionName`) e escreva as
   novidades em `notes` (uma por linha, no máximo 6).
3. Envie para a `main`.

O GitHub compila, testa, assina e cria a Release `v<versionCode>` com
`Guren-Player.apk` e `version.json`. O app instalado consulta
`releases/latest/download/version.json`, baixa o APK, confere tamanho,
SHA-256, pacote, versão e assinatura, e instala.

## Assinatura (obrigatória para publicar)
O Android só instala por cima se a chave for sempre a mesma. Ela **nunca**
entra no repositório (ele é público). Fica em
Settings → Secrets and variables → Actions:

| Segredo | Conteúdo |
|---|---|
| `GUREN_KEYSTORE_B64` | o arquivo da chave em base64 |
| `GUREN_KEYSTORE_PASS` | a senha |
| `GUREN_KEY_ALIAS` | o apelido da chave (ex.: `androiddebugkey`) |

Sem esses segredos o GitHub compila e testa, mas **não publica**.
A chave da instalação atual do Fabricio é a que veio com o app antigo
(`debug.keystore`). Com outra chave é preciso desinstalar antes.

## Versão de teste
`TESTE=1 ./build.sh` gera o "Guren TESTE" (`com.sol.player.teste`), que
instala ao lado do original. Ele não se atualiza sozinho.
