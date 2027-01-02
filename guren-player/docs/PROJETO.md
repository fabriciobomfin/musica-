# Guren Player — documento do projeto

Pacote de código-fonte da versão **2.16.3 (versionCode 72)**, montado em
31/12/2026 para o Fabricio enviar a outra IA (Claude) e ela retomar o
projeto sem contexto. Leia este arquivo inteiro antes de mexer no código.
O histórico detalhado versão a versão está em `README-HISTORICO.md`.

## Estado em 02/01/2027 (2.20.1) — leia primeiro

- **Nome que aparece:** Multi Music (pedido dele em 02/01/2027; antes
  Multiplayer, Guren Player). Só o nome mudou: arquivos do APK seguem
  `Multiplayer-<versão>.apk` e o backup aceita todos os nomes antigos.
- **Identidade:** `applicationId` `com.multiplayer.app` (o código
  segue no pacote Java `com.sol.player`; o `build.sh` renomeia o manifesto).
  Nunca trocar o id nem a chave de assinatura: a atualização por cima quebra.
- **Atualização** pela pasta `apk/` do repositório: ver `ATUALIZACAO.md`.
  Versão e novidades moram só em `version.json` (a tela Sobre lê o mesmo texto).
- **Chave oficial** (01/01/2027) fica com o Fabricio; nunca no repositório.
- **Menu:** a engrenagem abre "Configurações gerais" (`AppMenu.kt`), que fica
  aberta por baixo do destino; o voltar de cada tela cai nela. Sem botões
  repetidos: Temas mora em Personalização geral. `AboutUi.kt` e `StorageUi.kt`
  são as telas de Sobre e Armazenamento.
- **Visual da batida** (`BeatVisualizer.kt`): o som vem do próprio arquivo,
  medido uma vez (quadros de 50 ms) e lido na posição tocada. `BeatDynamics`
  compara cada faixa com o piso/teto recentes e acha os golpes do grave. Ao
  salvar aparência, chamar `SolTheme.applyAppearance`, senão nada muda na hora.
- **Barra do player** desenha o volume da música (`WaveformProgress`).
- **Grade** (`SongAdapter.kt`): capa = largura real da coluna; 2 colunas em pé,
  mais com ele deitado. No `getView`, mudar a altura no MESMO LayoutParams:
  trocar o objeto deixa a primeira célula solta da janela.
- **Play durante a restauração** (`preparePaused`) vale assim que a música
  fica pronta; sem toque, continua pausada.

### Testes automáticos
- `app.yml`: compila, testes JVM e dois robôs em paralelo — `robo.py` (telas,
  em lista) e `uso.py` (grade, batida com música de verdade, nada toca sozinho,
  fone, comandos do widget, silêncio). Resultados no ramo `capturas`.
- `atualizacao.yml`: ramo `candidata`, instala a versão nova por cima da
  publicada, as duas com a chave oficial, e confere todos os dados.
- O YouTube bloqueia os servidores do GitHub ("Faça login"): download real só
  dá para testar num celular.

### Só o celular dele confirma
Download de canal, botões de fone Bluetooth de verdade, widget na tela inicial,
fluidez das animações e a atualização baixada pelo próprio app.
Pendência: registrar `com.multiplayer.app` no Android Developer Console
(verificação de desenvolvedor do Google).

## O que é

Player de música Android pessoal do Fabricio (Salvador/BA, português
brasileiro), com área de download de áudios/vídeos dos canais do YouTube
que ele adiciona (ele é cantor da equipe UNIONZ GEEK e cria canais dark;
baixa os próprios canais em lote), busca no YouTube dentro do app,
playlists, artistas, temas salvos, personalização profunda, letra
sincronizada, visual que reage à batida, equalizador, widget, notificação
de reprodução e atualização dentro do próprio app pelo GitHub.

Nomes anteriores: Sol Player (até 1.16.0) → Multi Play (2.0.0–2.15.2) →
**Guren Player** (2.16.0 em diante, referência a Gurren Lagann). O nome
mudou; pacote, chave e dados nunca mudaram.

## Regras que não podem quebrar

1. **`applicationId` `com.multiplayer.app` e chave de assinatura nunca mudam.** Toda
   versão instala por cima preservando biblioteca, canais, playlists,
   favoritas, histórico, temas, foto de fundo e configurações. O pacote
   está registrado no Android Developer Console (conta limitada gratuita).
2. **A chave de assinatura NÃO está no repositório** (fica com o Fabricio:
   `guren.keystore` + senha). O `build.sh` sozinho assina com uma chave
   descartável, que serve para testar mas não atualiza por cima. Para
   publicar, peça a chave a ele e use `ferramentas/publicar.sh`; nunca
   invente outra como substituta.
3. Navegação no topo com **exatamente quatro itens fixos**, no estilo da
   antiga barra inferior (ícone + nome, selecionado preenchido):
   **Músicas · Baixar · Playlists · Artistas**. Sem fileira de chips, sem
   Álbuns/Pastas (para ele são a mesma coisa que Artistas), sem barra
   inferior/lateral, sem saudação, sem "Para ouvir agora"/"Ver tudo".
   Mix/Favoritas/Ouvidas/Novas primeiro são atalhos compactos dentro de
   Músicas. Só o mini player fica embaixo. Abre em Músicas.
4. **Capa intocável**: só a capa, perfeita, preenchendo toda a área ponta
   a ponta, recorte central proporcional, sem faixa/barra/corte feio, sem
   réplica desfocada, sem esticar e **sem play sobre a capa**. Nenhuma
   configuração pode permitir capa mal cortada. Arte de exemplo só em
   música sem capa de verdade, nunca piscando.
5. **Nada toca sozinho** ao abrir/reabrir/restaurar. Tocar numa música
   toca **aquela** primeiro, mesmo com aleatório ligado. **Anterior
   sempre volta** para a música anterior de verdade (app, notificação,
   widget e fone/Bluetooth), nunca só reinicia a atual.
6. Falha transitória de reprodução ganha nova tentativa automática na
   mesma música antes de pular; mensagem "não consegui tocar" em música
   boa é defeito. Toda transição/pulo fica registrado no Último log.
7. **Nenhum aviso interrompe outro app**: atualização, download concluído
   e vídeo novo de canal são notificação silenciosa na gaveta + central
   de notificações do app com selo na engrenagem. Diálogo de atualização
   só dentro do app, ocioso, uma vez por versão. Confirmação do sistema
   espera ele abrir o app.
8. Padrão visual: **vermelho e fundo preto**; contornos coloridos só como
   opção desligada por padrão. Temas são só as personalizações salvas
   dele (nomeadas, editáveis, locais, sem conta) — sem galeria de temas
   prontos. Opções visuais precisam ser visivelmente diferentes
   (Imersivo × Clássico, cartões Arredondado/Mais quadrado/Vidro);
   opção igual à outra é defeito.
9. Busca só pela lupa que expande; engrenagem abre menu em tela inteira
   (Temas, Personalização geral, Configurações, Notificações, nessa
   ordem) com o selo de não lidas nela; tocar no ícone do app só faz
   animaçãozinha. Botões "?" discretos em funções técnicas, explicando
   sem acionar a opção. Telas sem título inútil.
10. Fonte do sistema dele é grande (~1,3×, Redmi Note 14 4G): conferir
    toda tela com fonte grande e deitado; rótulo essencial não quebra nem
    trunca até ficar inútil; alvos de toque generosos (48dp).
11. Novidades de atualização em **tópicos curtos** (máx. 6 linhas), nunca
    paredão de texto.
12. **Play Protect pode pedir "Instalar assim mesmo"** em qualquer
    instalação fora da Play Store. Nunca prometer atualização 100%
    silenciosa; ele mandou esquecer contestação/Play Store em 20/12/2026.
13. Primeiro uso limpo (celular de um colega) tem que funcionar igual:
    sem herdar canal/biblioteca/avisos do Fabricio, telas vazias
    explicativas, permissões pedidas na hora certa com saída se negadas.

## Arquitetura

Kotlin puro, sem AndroidX no caminho principal, UI construída em código
(sem layouts XML complexos), minSdk 26, targetSdk 34, JVM target 17.
Cerca de 62 mil linhas em `app/src/main/java/com/sol/player/`.

Arquivos principais:

- `MainActivity.kt` — tela principal, abas do topo, busca interna,
  mini player, atualização.
- `TopNav.kt` — barra de quatro itens. `AppMenu.kt` — menu tela inteira
  da engrenagem. `Anim.kt` — transições (capa voa do cartão ao player,
  abas, folhas).
- `PlayerActivity.kt` / `PlayerSheets.kt` / `QueueUi.kt` — player
  completo, folhas (fila, ficha, configurações de reprodução),
  equalizador em `EqualizerUi.kt`, visual da batida em
  `BeatVisualizer.kt` + `AudioAnalysis.kt`.
- `PlayerManager.kt` — MediaPlayer, fila, aleatório/repetir, crossfade,
  pular silêncio, novas tentativas em falha. `StreamPlayer.kt` —
  reprodução por streaming da busca. `MusicService.kt`,
  `MediaSessionManager.kt`, `NotificationHelper.kt`,
  `PlayerActionReceiver.kt`, `SolWidgetProvider.kt` — serviço,
  sessão de mídia (fone/Bluetooth), notificação, widget.
- `DownloadActivity.kt` — área Baixar. `Downloader.kt`,
  `DownloadService.kt`, `DownloadStore.kt`, `NewVideoChecker.kt` —
  fila de downloads em segundo plano, vídeos novos dos canais.
  `YouTubeClient.kt`, `YouTubeSearch.kt`, `AllChannelSearch.kt`,
  `NewPipeSupport.kt`, pacote `potoken/` — extração/busca (NewPipeExtractor
  0.27.1 como motor principal com PO token via WebView; Innertube própria
  de reserva). `Converter.kt` + `Id3.kt` — MP3 256 kbps via AndroidLame
  com ID3v2.4/APIC; MP4 AVC+AAC via MediaMuxer.
- `MusicRepository.kt`, `LibraryOps.kt`, `AlbumArtLoader.kt`,
  `CoverPalette.kt` — leitura da biblioteca via MediaStore (cuidado:
  música baixada nunca pode sumir da lista em silêncio), capas, paleta.
- `Theme.kt`, `AppThemes.kt`, `Appearance.kt`, `AppearanceUi.kt`,
  `ThemesUi.kt`, `DownloadAppearance.kt`, `Wallpaper.kt`, `NeoUi.kt`,
  `SettingsUi.kt` — personalização, temas salvos, foto de fundo com
  opacidade/holofote.
- `PlaylistStore.kt`, `FavoritesStore.kt`, `RecentStore.kt`,
  `Notifications.kt`, `NotificationsActivity.kt`, `Tools.kt` (backup
  JSON), `SongEditor.kt`, `Features*.kt` (funções por leva),
  `UpdateChecker.kt` (atualizador), `GurenApp.kt` (Application + handler
  global que grava causa de fechamento no Último log).
- `test/TestMain.kt` — testes JVM (1.547 verificações na 2.16.3), rodam
  com `test/run-tests.sh`, sem rede e sem aparelho.
- `tools/PatchToList.java` — patch no jar do NewPipeExtractor durante o
  build (Stream.toList quebra o D8 no desugaring).
- `libs/aar/` — AndroidLame (classes.jar + .so arm64/armeabi-v7a), única
  dependência binária embutida; as demais libs o `build.sh` baixa.
- `icon/` — arte do ícone atual (chama/caveira vermelha sobre degradê
  vermelho escuro→preto, escolhida por ele) e geradores.

Downloads salvam via MediaStore: MP3 em `Music/<canal>/`, MP4 em
`Movies/<canal>/`. Letra é buscada junto com o MP3 (LRCLIB + legenda do
vídeo como reserva sincronizada), com edição manual preservada.

## Como compilar

Build manual sem Gradle (o ambiente original bloqueava o daemon do
Gradle). Pré-requisitos:

- **JDK 17** (Temurin ou OpenJDK) no PATH (`java`, `javac`, `keytool`).
- **Android SDK** em `~/Android/sdk` com `platforms;android-34` e
  `build-tools;34.0.0` (o script baixa as build-tools 35 sozinho para o
  d8, porque o d8 da 34 quebra no Rhino 1.8.1). Se o SDK estiver em outro
  lugar, ajuste `SDK=` no topo do `build.sh`.
- **Kotlin 1.9.22** em `~/kotlinc` (`bin/kotlinc` e
  `lib/kotlin-stdlib.jar`). Se estiver em outro lugar, ajuste
  `KOTLINC=`/`KOTLIN_STDLIB=` no `build.sh`.
- Internet na primeira compilação: o script baixa as dependências para
  `libs/` (NewPipeExtractor 0.27.1 e deps do POM dele: nanojson, jsoup
  1.24.1, jsr305, protobuf-javalite, rhino; desugaring
  desugar_jdk_libs_nio 2.1.5; asm para o patch).

Comando:

```bash
./build.sh
```

Se o kotlinc estourar a memória (`OutOfMemoryError`), rode com
`JAVA_OPTS=-Xmx2g ./build.sh` — foi assim que o pacote foi conferido.

Saída: `Guren-Player-2.16.3.apk` na raiz (e `app-debug.apk`, mesmo
arquivo), com verificação de assinatura, badging e listagem no fim.
Passos internos: patch do extractor → aapt2 compile/link (gera R.java) →
kotlinc → d8 com desugaring → empacota dex + .so do LAME → zipalign →
apksigner. Versão fica em dois lugares do `build.sh` (`--version-code 72
--version-name 2.16.3` e `OUT_APK`): ao subir versão, mude os dois e o
`app/build.gradle`.

Testes:

```bash
./test/run-tests.sh
```

Compila app + testes e roda na JVM (baixa org.json na primeira vez).
Esperado na 2.16.3: **1.547 verificações aprovadas**.

Os arquivos Gradle (`build.gradle`, `settings.gradle`,
`gradle.properties`, `app/build.gradle`) são referência para um ambiente
com Gradle funcionando; o caminho provado é o `build.sh`. Não há
`gradlew` no pacote.

**Assinatura**: sem `debug.keystore`, o script gera uma chave debug nova
(senha padrão `android`). Compila e instala para teste, mas **não
atualiza por cima** a instalação assinada com a chave original do
Fabricio. Nunca coloque a chave original em repositório ou pacote.

## Atualização dentro do app

Ver `../ATUALIZACAO.md`. O app só aceita APK da pasta `apk/` deste
repositório, com versionCode maior, e confere tamanho, SHA-256, pacote e
assinatura.

## Histórico resumido

- 1.x (11–17/12/2026): Sol Player, player offline + baixador de canais,
  busca no YouTube, atualização pelo Drive (1.14.0), temas do Baixar,
  backup portátil, fila visível.
- 2.0.0–2.5.3 (17–18/12): renomeia Multi Play com ícone dele, temas
  salvos nomeados, capa perfeita ponta a ponta, vermelho/preto padrão.
- 2.6–2.9.4 (19/12): otimização, paleta da capa, Cor musical, instalação
  silenciosa via PackageInstaller (sujeita a Play Protect).
- 2.10–2.11.1 (20/12): Playlists/Artistas corrigidos, registro de
  desenvolvedor, letra sincronizada junto no download, ícone novo
  (fundo brasa escolhido por ele).
- 2.12–2.14.1 (20–21/12): redesenho nível Lark Player — foto de fundo,
  visual da batida, equalizador e fila Lark, menu tela inteira, barra de
  quatro itens no topo, auditoria de músicas desaparecidas e botões.
- 2.15.0–2.15.2 (21–22/12): visual da batida e transições refeitos
  (espectro, capa voando), anterior sempre volta, defeitos vizinhos.
- 2.16.0 (24/12): renomeia **Guren Player**, auditoria completa, erro ao
  voltar após tempo ouvindo e música pulando sozinha corrigidos.
- 2.16.1 (25/12): fim da mensagem falsa "não consegui tocar" (novas
  tentativas automáticas).
- 2.16.2 (25/12): auditoria profunda da mesma família, 31 problemas
  corrigidos (streaming × notificação, downloads, backup, edição de MP3).
- **2.16.3 (25/12, código 72)**: nenhum aviso espia no meio da tela de
  outro app/jogo; tudo silencioso fora do app.

## Defeitos mapeados ainda abertos

- `currentSong` velha durante o preparo (favoritar/excluir podem mirar a
  música anterior); ações da fila por posição sem identidade (toque duplo
  no ✕ remove duas); prévia do Baixar sem nova tentativa automática e sem
  MP4/progresso; lista parcial de canal (só RSS) sobrescrevendo cache
  maior; letra junto sem distinguir falha transitória de "não existe";
  operações pendentes perdidas na morte do processo; duplicados exatos
  com hash velho; JSON corrompido de temas/regras virando vazio.
- Mini player dentro do Baixar; backup ainda não inclui letras salvas,
  equalizador e estatísticas; rotação perde aba/grupo/rolagem da
  biblioteca; diálogos de duplicadas/faxina inflam tudo em biblioteca
  gigante.

## Limites conhecidos

- Sem aparelho real nos testes daqui: compilação, testes JVM e leitura de
  código são o verificável; fluidez, sincronia da batida, gestos e
  comportamento no Redmi dele (e no celular do colega) só o aparelho
  confirma. Não anuncie "corrigido" como fato sem ele testar.
- YouTube/Innertube bloqueia IP de datacenter com frequência: teste de
  rede em VM/servidor não prova o comportamento no celular dele. Clientes
  ANDROID/IOS exigem PO token e falham após ~1 MiB; sondagem além de
  1 MiB e downloads em pedaços com Range são essenciais — não simplifique.
- R8/shrink do dex foi adiado de propósito (risco nos caminhos de
  reflexão do extractor sem teste em aparelho).
