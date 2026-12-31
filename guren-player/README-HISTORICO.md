# Guren Player — player de música offline para Android (nativo)

Player de música **nativo em Kotlin** (sem PWA, sem site), inspirado no
Lark Player. Toca as músicas que já estão no celular, **100% offline**
(a área Baixar usa internet; a WebView interna só existe para o PO token
de reserva, ver 1.3.3).

- Pacote: `com.sol.player` — versão **2.16.3** (versionCode 72)
- minSdk 26 (Android 8.0) • targetSdk 34 (Android 14)
- Reprodução com `android.media.MediaPlayer`
- Biblioteca local via MediaStore, com capa do álbum quando houver
- Navegação no topo com quatro itens fixos, no estilo da antiga
  barra inferior: Músicas / Baixar / Playlists / Artistas
  (sem Álbuns/Pastas; Mix, Favoritas, Ouvidas e Novas primeiro
  são atalhos dentro de Músicas) + busca pela lupa
- Tela de reprodução completa: capa, play/pause, anterior/próximo,
  aleatório, repetir (tudo / uma / desligado), barra de progresso e volume
- Mini player na parte inferior da tela principal
- Reprodução em segundo plano com Foreground Service + notificação
  com controles (play/pause, anterior, próxima, parar)
- Playlists criadas no app e salvas no próprio celular
  (segure uma música na lista para adicioná-la a uma playlist)
- Tema escuro clean

## O que mudou na 2.16.3 — atualização não interrompe nada

Fabricio estava numa partida de jogo e o aviso de atualização
surgiu no meio da tela. Causa: os avisos (atualização pronta/
disponível/instalada/falhou e download concluído/falhou) saíam
num canal `IMPORTANCE_HIGH` com `PRIORITY_HIGH` — heads-up que
espia por cima de qualquer app. Correção, sem exceção:

- Canal antigo HIGH apagado e avisos num canal novo
  `IMPORTANCE_LOW`, sem som nem vibração: em outro app/jogo, no
  máximo notificação silenciosa na gaveta + registro na central
  com selo na engrenagem.
- Diálogo de atualização só dentro do app, ocioso, uma vez por
  versão ("Depois" adia; versão mais nova volta a avisar dentro
  do app). Regra pura em `NoticeIntrusionPolicy`, testada.
- Confirmação do sistema (Play Protect/instalador) nunca salta
  por cima de outro app: sem o Guren na frente, espera ele
  abrir o app e apresenta o diálogo de atualização.
- Vídeo novo dos canais também silencioso (canal DEFAULT
  apagado, novo LOW). Reprodução e progresso de download já
  eram LOW (controles na gaveta/tela de bloqueio).

## O que mudou na 2.16.2 — auditoria da família da mensagem falsa

Fabricio pediu verificar outros problemas como o da 2.16.1 em todo
o app. Varredura em reprodução, Baixar e biblioteca/sistema achou
e corrigiu, entre outros:

- **Reprodução**: notificação/widget roteiam para o streaming
  ativo (antes tocavam a biblioteca por cima — dois áudios);
  streaming pede foco de áudio e pausa ao tirar o fone;
  pausar na espera do retry do streaming não trava mais em
  "Carregando"; comandos externos do streaming idempotentes
  (play nunca pausa); falha com usuário pausado não mostra
  toast nem pula; ícone play/pause certo durante o preparo;
  `preparePaused` não deixa `isPreparing` travado; cascata de
  toasts vira um aviso só; tentativas do streaming zeram com
  progresso e conclusão prematura vira falha com nova
  tentativa; metadado do streaming não vaza para a biblioteca.
- **Baixar**: pausar e retomar rápido não apaga mais item nem
  parciais (intenção capturada no cancelamento); item
  enfileirado não fica parado por wakeup perdido; cancelar no
  fim não vira "concluído"; download automático respeita
  pausa/cancelamento e não baixa item removido; verificação de
  vídeos novos não consome o intervalo se a rede falhou toda
  nem marca avisado antes de registrar; armazenamento cheio
  avisa "sem espaço" sem cascata de re-extrações nem retry de
  rede; HTTP 429/5xx ganha nova tentativa; pulo por música
  equivalente usa duração real e fica registrado na central;
  prévia de busca funciona para canal não salvo; corrida na
  lista do canal tem geração; cache de registros não apaga
  registro novo; concluído/falhou sem aviso duplicado.
- **Biblioteca/sistema**: editar MP3 guarda cópia do original
  e só substitui conferido (falha não corrompe); backup
  automático grava em temporário validado e restaurar tenta o
  anterior; cursor nulo não é "música apagada" (não limpa
  fila/favoritas/playlists); backup de outro celular não casa
  música errada por ID e JSON estranho/parcial não reseta
  personalização; primeira leitura com erro tenta de novo em
  vez de biblioteca vazia definitiva; capa sem resultado
  expira em 60s; ZIP parcial anunciado como parcial;
  atualização ilegível agora não apaga o APK pronto e
  "Instalando…" só após a sessão aceitar.

1.538 verificações JVM. Sem aparelho real: corridas de tempo
real (pausar/retomar, fone, foco) só o Redmi confirma.

## O que mudou na 2.16.1 — fim da mensagem falsa de "não consegui tocar"

- **Causa**: qualquer erro do MediaPlayer — mesmo transitório
  (MediaStore reindexando download recente, decodificador
  tropeçando no meio da faixa, arquivo sendo gravado) — caía
  direto em "Não consegui tocar" + pulo para a próxima, sem
  nunca tentar de novo a mesma música. Por isso voltar para a
  música "quebrada" tocava normal.
- **Correção**: a mesma música ganha até 2 novas tentativas
  automáticas curtas (0,4s e 1s), retomando da posição do
  erro, sem mensagem e sem pular. Só depois de falhar em
  todas avisa e avança em ordem, com what/extra/rota/posição
  no Último log. Tocar/passar/voltar cancela a tentativa
  pendente (a última escolha vence); preparar não zera o
  contador (só tocar bem além do ponto da falha), para não
  entrar em laço. Player antigo é liberado sem listeners e
  callback de geração antiga nunca culpa a música atual;
  crossfade ganhou identidade nos listeners; fim prematuro
  também ganha nova tentativa. Streaming idem: re-resolve a
  URL (pode ter expirado) e retoma da posição antes de
  mostrar a mensagem.

## O que mudou na 2.16.0 — Guren Player, auditoria completa

- **Nome novo: Guren Player** (referência a Guren Lagann), em tudo
  que aparece: ícone/launcher, topo, widget, notificações, menu,
  sobre, ajudas e backup. Pacote `com.sol.player`, chave e ícone
  iguais — instala por cima preservando biblioteca, temas,
  personalização, foto de fundo, canais e playlists. Backup antigo
  (Sol/Multi) continua importando; arquivos de backup automático
  novos são `guren-player-backup*.json`, com rotação dos nomes
  antigos.
- **Erro ao voltar depois de ouvir por um tempo**: o player aberto
  após a morte do processo não restaurava a fila e abria quebrado
  ("Nenhuma música"); agora restaura pausado. Restauração não apaga
  mais o estado salvo se a biblioteca vier vazia/falhar, posição
  salva no fim da faixa não pula mais para a próxima, preparo
  pausado tem geração/erro, extras de intent são consumidos,
  progresso sincroniza ao voltar e o log de fechamento grava com
  commit desde o nascimento do processo.
- **Música pulando sozinha**: com transição suave e pular silêncio
  ligados juntos, o crossfade rodava com o player antigo no mesmo
  tick e pulava a música recém-começada — corrigido. Pular
  silêncio corta no máximo 5s finais (não 20s de trecho quieto),
  arquivo truncado que "completa" cedo é tratado como falha,
  listeners do player promovido pelo crossfade são reinstalados e
  toda transição fica registrada no Último log com o motivo.
- **Auditoria/compatibilidade com outro celular**: primeiro uso
  sem canal pré-adicionado (colega não herda o canal do Fabricio),
  permissão de áudio negada com botões de permitir/configurações,
  fone/notificação controlando o streaming aberto (sem dois
  áudios), folha da fila viva, remover música de playlist manual,
  letra na ficha da biblioteca, metadado em branco com fallback,
  IDs de notificação sem colisão em lote, widget mínimo maior,
  textos de atualização honestos sobre o Play Protect, ajuda sem
  "barra lateral" e backup do sistema sem estado transitório.

## O que mudou na 2.15.2 — auditoria dos controles

- **Streaming, próxima no fim**: apertar próxima no último
  resultado para o som de verdade (antes o áudio seguia
  tocando com a tela mostrando pausado).
- **Streaming, pausar carregando**: pausar enquanto a música
  do YouTube carrega agora vale — ela fica pausada em vez de
  começar sozinha quando termina de carregar.
- **Música que falha no fim da fila** não trava mais o play
  (app, notificação, widget e fone voltam a responder).
- **Tocar a seguir / repetir durante a transição suave**
  (crossfade) agora cancelam a transição, sem título/capa
  errados nem repetir a música já ouvida.
- **Pular silêncio no fim da última música** para o som de
  verdade, sem áudio tocando com tudo mostrando pausado.

## O que mudou na 2.15.1 — anterior volta de verdade

- **Botão anterior corrigido**: apertar anterior volta para a
  música anterior da fila em qualquer ponto da atual — antes,
  passados 3 segundos, só reiniciava a atual. Vale no player,
  no gesto na capa, na notificação, no widget e no fone de
  ouvido (MediaSession), pois todos passam pelo mesmo comando.
  Na primeira da fila gira para a última (como o próxima gira
  no fim); com aleatório, volta para a que tocou antes;
  repetir uma não segura o toque manual. Player de streaming
  corrigido igual.

## O que mudou na 2.15.0 — batida e transições refeitas

- **Visual da batida refeito do zero**: espectro de verdade (FFT da
  sessão do próprio player quando o aparelho aceita, sem microfone;
  reserva sintetizada do envelope do arquivo com bandas coerentes),
  barras arredondadas com gradiente, ataque rápido e queda macia.
  Cinco estilos com prévia animada e chave liga/desliga separada
  (Barras, Onda espelhada, Pontos que pulsam, Anel, Brilho atrás
  da capa), na Personalização e nas Configurações de reprodução,
  salvos em temas/backup.
- **Transições refeitas**: capa voa do cartão/mini player até o
  player e volta ao fechar (elemento compartilhado próprio com
  overlay, posição/tamanho/raio interpolados); abas com deslize
  direcional; Baixar com animação própria de seção; folhas sobem/
  descem sem fantasma; menu, Temas, Personalização, Configurações,
  grupo e busca na mesma linguagem de movimento. Interruptor de
  Animações e escala do sistema desligam tudo para troca limpa.

## O que mudou na 2.14.1 — hub antiga no topo + batida

- **Navegação**: a hub antiga de baixo voltou, na parte de cima,
  com exatamente quatro itens fixos (Músicas, Baixar, Playlists,
  Artistas), ícone + nome e selecionado preenchido. Sem chips
  deslizantes; Álbuns/Pastas saíram (só Artistas). Mix, Favoritas,
  Ouvidas e Novas primeiro viraram atalhos compactos em Músicas.
  Rolagem de cada aba preservada ao trocar e voltar.
- **Visual da batida**: o segundo pedido de envelope durante a
  decodificação era descartado e o player ficava sem dados
  (pontinhos parados); agora todos recebem, e enquanto o
  envelope não chega o visual pulsa estimado pela posição.
  Cinco estilos escolhíveis (Barras, Onda, Pontos que pulsam,
  Anel, Brilho atrás da capa) na Personalização e nas
  Configurações de reprodução, salvos em temas/backup.
- **Animação abrir/fechar música**: capa cresce do cartão/mini
  player até o player com cascata suave; voltar encolhe de
  volta. Baixar entra com deslize lateral próprio.
- **Folhas sem sobreposição** ao rolar (fundo opaco no conteúdo
  e cabeçalho) e botão "?" discreto no padrão Lark.

## O que mudou na 2.14.0 — auditoria completa

- **Músicas desaparecidas**: a leitura da biblioteca exigia
  IS_MUSIC e descartava duração 0 (metadado não extraído) e
  DATA nulo em silêncio; agora áudio por mime entra, duração
  0 fica, pasta deriva de RELATIVE_PATH, erro numa linha não
  aborta o resto, falha de leitura mantém a lista anterior e
  o Último log conta arquivos/lista/fora por motivo. Dedupe
  por caminho sensível a caixa e sem envenenar a próxima;
  grupo aberto (artista/álbum/pasta/manual/automática)
  recalcula; busca sem acento, incluindo pasta, e fechar a
  lupa limpa o filtro (nada de busca invisível).
- **Botões do player um por um**: topo 48dp, progresso com
  toque de ~48dp e bolinha visível, tempo não pula ao
  arrastar, gestos da capa sem a rolagem roubar (volume com
  indicador do sistema), aleatório/repetir com aviso e
  estado repintado ao voltar/mudar na fila, play durante o
  preparo pausa em vez de reiniciar, temporizador não marca
  "Desligado" com 14 min restantes, "?" com 48dp.
- **Auditoria do resto**: pausar a fila de downloads mantém
  os parciais; "Avisar vídeos novos" desligado para o
  automático; falha de download respeita o interruptor;
  apagar playlist pede confirmação; backup rejeita JSON
  estranho; salvar tema só confirma se salvou; atualizador
  com trava única de download e "Depois" cancelando o
  pendente.

## O que mudou na 2.13.1 — correção dos prints/vídeos do Fabricio

- **Player limpo**: saíram a barra Velocidade/Timer/Equalizador/
  Volume e o "A seguir"/"Ver fila" (pedido dele). Velocidade,
  temporizador, equalizador e volume moram na engrenagem de
  Configurações de reprodução; a fila, no botão Fila/ícone.
- **Capas alinhadas**: célula da grade com altura fixa medida
  pela fonte real (capa + 2 linhas de título reservadas +
  artista). Altura variável quebrava o GridView: colunas
  desalinhadas e capa invadindo título/artista da vizinha.
  Modo lista também com altura fixa por bind.
- **Folhas sem espremer nem sobrepor**: valor da linha vai
  embaixo do título (à direita espremia o texto até virar
  letra a letra: "Qualidade do vídeo", "Temporizad/or");
  altura máxima decidida antes de abrir (antes encolhia num
  post{} e parecia sobreposição); entrada só com fade, sem
  translação de 420dp vazando cabeçalho.
- **Crash da fila**: arrastar reconstruía a lista inteira a
  cada passo no meio do toque. Agora a linha só acompanha o
  dedo e a ordem muda uma vez ao soltar; redesenho de fila e
  configurações adiado para fora do evento, com rede de
  segurança (falha registra no Último log, não fecha o app).
- **Visual da batida** pausado vira onda baixa suave, sem
  pontinhos. Cascata de menu/temas só com fade.
- 1.386 verificações JVM. Mesmo pacote/assinatura, instala
  por cima preservando tudo; Drive byte a byte, sem link de
  reserva.

## O que mudou na 2.13.0 — player e ficha no nível do Lark

Pedidos do Fabricio com vídeos comparando com o Lark Player:

- **Engrenagem no player**: abre "Configurações de reprodução"
  em folha inferior agrupada (Som/Reprodução/Downloads):
  equalizador, crossfade, volume nivelado, pular silêncio,
  velocidade, timer, visual da batida, letra e qualidade de
  download — com "?" nas opções técnicas. Velocidade,
  equalizador, timer e volume continuam visíveis no player,
  agora identificados com legenda e sem toast cobrindo a tela.
- **Ficha da música nova** (sem as estrelinhas): folha Lark com
  capa, título/artista, ações em linhas com ícone (tocar,
  tocar a seguir, fila, favoritar, playlist, coleção, letra,
  editar, compartilhar, excluir com confirmação) e detalhes
  em grade discreta. Segurar uma música na biblioteca abre a
  mesma ficha.
- **Defeitos dos vídeos corrigidos**: capa do player cabe na
  tela sem virar faixa ao rolar e sem contorno vermelho;
  sem fantasma/sobreposição (troca de capa sem deslize,
  paleta não reconstrói "A seguir" por quadro); fila refeita
  em folha sem lista reciclada, textos inteiros com fonte
  grande, aleatório/repetir claros; timer, crossfade,
  velocidade, qualidade, letra, equalizador, ajuda, editar,
  salvar fila, playlist/coleção e confirmações destrutivas
  em folhas Lark — nada de caixinha com botão amarelo (o
  amarelo legado saiu do accent e dos desenhos antigos;
  âmbar continua só como opção de cor). Barrinhas da batida
  redesenhadas sobre linha de base. Trecho de letra saiu do
  player (letra abre pelo botão Letra) e "A seguir" mostra
  só a próxima.
- **Microanimações e toque**: folhas sobem com easing,
  botões principais com resposta visual e vibração leve,
  capa troca com fade/escala limpos — tudo curto, respeitando
  Animações e a escala do sistema. Gestos que já existiam
  (deslizar na capa, dois toques favorita, volume por gesto)
  continuam.

## O que mudou na 2.12.0 — foto de fundo, batida, equalizador, fila e navegação nova

Pedidos do Fabricio a partir dos vídeos/prints do Lark Player:

- **Fundo com sua foto**: Personalização geral → Fundo com foto.
  Seletor de fotos do sistema (sem permissão ampla), foto copiada
  para dentro do app (reduzida a 1440px, EXIF corrigido), slider
  de opacidade com prévia ao vivo e modo Holofote (foto no centro,
  bordas escurecidas). Véu adaptativo mantém textos legíveis.
  Vale no app inteiro (biblioteca, Baixar, player Clássico cheio;
  no Imersivo a paleta da capa manda e a foto sussurra por baixo
  do degradê), entra em temas salvos e no backup (bytes junto),
  tema/backup antigo sem foto não quebra nada. Foto corrompida/
  sumida volta ao fundo do tema com registro no Último log.
- **Visual que reage à batida**: barrinhas no player, mini player,
  fila e streaming, com energia real do áudio — sem microfone e
  sem permissão nova. Baixada: envelope medido do arquivo uma vez
  (janelas de 50ms, cache em disco). Streaming: tenta o Visualizer
  na sessão do próprio player; se o aparelho recusar, mede o
  envelope do stream. Opção na Personalização, respeita
  Animações, pausa junto, só anima tocando e visível.
- **Equalizador estilo Lark**: curva ligando as bandas, sliders
  verticais com Hz/dB, presets em chips (novos Rock/Pop/Jazz/
  Clássico/Dance + os antigos), interruptor liga/desliga sem
  apagar o ajuste, arrastar vira Personalizado, bandas reais do
  aparelho, vale para baixado e streaming.
- **Fila estilo Lark**: folha com capa quadrada, atual destacada
  com barrinhas, arrastar pela alça, deslizar/remover, limpar
  próximas mantendo a atual, aleatório/repetir e contagem.
  Aleatório agora embaralha as próximas na própria fila: a ordem
  exibida, o "A seguir" e a reprodução são a mesma; desligar
  restaura a ordem original (guardada no estado salvo).
- **Menu em tela inteira**: a barra lateral saiu. A engrenagem no
  topo abre o menu estilo configurações do Lark (Temas,
  Personalização geral, Configurações, Notificações, com selo de
  não lidas na engrenagem e no item). Voltar devolve exatamente
  à tela/aba anterior. No Baixar, "Opções do Baixar" virou item
  do menu (e toque longo na engrenagem).
- **Navegação nova no topo**: sem saudação, sem "O que você quer
  ouvir hoje?", sem "Para ouvir agora"/"Ver tudo" e sem barra
  inferior. Topo compacto: ícone animado (balança e solta fogo ao
  tocar, sem abrir tela), nome, lupa que expande a busca,
  ordenação e engrenagem. Chips deslizantes Músicas/Baixar/
  Playlists/Artistas/Álbuns/Pastas/Favoritas/Recentes (+ Mix e
  Novas primeiro), grade logo abaixo com capas quadradas grandes
  ocupando a coluna inteira. Embaixo, só o mini player.
- 1.356 verificações JVM. Mesmo pacote/assinatura, instala por
  cima preservando dados, configurações e temas. Play Protect
  pode pedir "Instalar assim mesmo" fora da Play Store.

## O que mudou na 2.11.1 — novo ícone do aplicativo

- **Ícone opção 2, escolhido pelo Fabricio**: ele achava o fundo
  marrom antigo feio e escolheu, entre 4 fundos mostrados, o
  degradê radial vermelho escuro para preto com efeito brasa,
  mantendo a chama/caveira vermelha. Aplicado fielmente em todos
  os tamanhos de launcher (mdpi–xxxhdpi, normal e redondo),
  ícone adaptativo (fundo degradê + arte reduzida a 64% do
  canvas para o símbolo caber na zona segura sem corte, bordas
  suavizadas para fundir no fundo), monocromático (silhueta com
  visor/nariz vazados), ícone dentro do app (topo/barra lateral,
  selo inteiro como antes) e widget. Fonte e gerador em
  `icon/multi-play-icon-opcao2.png` e
  `icon/make_multi_play_icon.py`; prévia dos recortes em
  `icon/multi-play-icon-preview.png`. Só troca de ícone: mesmo
  pacote/assinatura, instala por cima preservando tudo.

## O que mudou na 2.11.0 — letra sincronizada, toque certo, Cor musical no Baixar

- **Letra junto no download, de verdade**: a causa de "nenhuma
  letra aparece" era o casamento exigir artista = nome do canal;
  nos canais dark/UNIONZ e na busca, o artista real está no
  título ("Blxck - Agente do Caos", "Madara | Sonho Perfeito |
  AniRap") e todo candidato era recusado. Agora as identidades
  saem do título, a duração real do vídeo entra no casamento
  (quase exata também prova repost) e sincronizada ganha de
  simples entre os candidatos. Cobertura medida no LRCLIB:
  canal = artista 47/47 (40 sincronizadas); canal ≠ artista
  3/10 → 11/14 no conjunto de teste (8 sincronizadas; as que
  faltam não existem no LRCLIB). Sem sincronizada lá, a legenda
  do próprio vídeo (manual primeiro) vira letra sincronizada.
  Resultado de cada download vai ao Último log. Músicas antigas:
  letra simples tenta virar sincronizada ao abrir e
  Configurações → Biblioteca → "Buscar letras que faltam" faz o
  lote em segundo plano.
- **Tocar numa música toca nela**: erro do MediaPlayer sem
  listener virava "fim de faixa" e, com aleatório ligado,
  pulava para outra qualquer em silêncio; a posição do toque
  também era aplicada numa lista recalculada. Agora o toque
  resolve pelo item exibido, falha avisa e avança em ordem
  (nunca aleatório) e callback de toque antigo não troca a
  música do toque novo.
- **Cor musical no Baixar inteiro**: cor própria antiga do
  Baixar e o âmbar do fundo Claro escondiam a paleta, e a tela
  não ouvia troca de música. Agora a paleta manda no destaque
  (e tinge o fundo Vidro), recolore ao trocar de música sem
  perder rolagem/estado e volta à cor escolhida sem capa.
- **Revisão visual/funções**: cartões de Playlists/Artistas
  crescem com a fonte; ações do grupo abaixo do título (nome
  sem espremer); sem play decorativo sobre miniatura do Baixar;
  nome do canal em 2 linhas; crossfade visível no botão do
  equalizador; shuffle/repeat desligados legíveis; título da
  fila em 2 linhas; player sem música limpa capa/tempo; aviso
  de atualização não é silenciado pelo interruptor de download;
  banner interno morto removido de vez; interruptores na cor
  do app; texto sobre destaque com contraste calculado;
  "Seguir o aplicativo" segue raio/vidro de verdade; Estilo
  dos canais ganhou escolha; Configurações da barra lateral
  abre o mesmo destino a partir do Baixar.
- 1.323 verificações JVM; Drive byte a byte; sem link de
  reserva (regra dele de 20/12). Sem teste em aparelho real.

## O que mudou na 2.10.0 — Playlists/Artistas + auditoria completa

- **Capas dos grupos**: callback em cache respondia síncrono antes
  do addView e era descartado (parent null) — cartões escuros.
  Agora tag identifica o pedido; mosaico e artista circular
  aparecem, sem quadrado atrás do círculo.
- **Sem sobreposição**: altura fixa por tipo de cartão e entrada
  só com fade (translationY em item reciclado gerava fantasma).
- **Sem duplicação**: presets de regra que duplicavam automáticas
  removidos; canal automático de 1 música fora; artista com nome
  de título agrupa no canal; saudação só em Músicas, título
  compacto nas outras abas; Nova regra/coleção com um "?" só.
- **Auditoria de funções**: desligar avisos para download
  automático; link colado baixa na pasta do dono; opções mortas
  da Aparência do Baixar removidas; letra apagada não ressuscita;
  falha respeita interruptor de avisos; aleatório de 1 música e
  fim de fila corrigidos; MP3/MP4 explícito vence preferência.
- 1.298 verificações JVM; Drive byte a byte. Primeiro teste da
  instalação silenciosa a partir da 2.9.4.

## O que mudou na 2.9.4 — atualização realmente automática

- **Instala sozinho, sem toque**: com "Atualizar
  automaticamente no Wi-Fi" ligada, o app verifica, baixa,
  confere (tamanho/SHA-256/pacote/versão/assinatura) e
  **instala** a versão nova via PackageInstaller
  (`USER_ACTION_NOT_REQUIRED`, Android 12+, permissão de
  instalar apps desconhecidos liberada para o Multi Play e
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION` no manifesto) —
  sem diálogo, igual aos outros aplicativos. A 2.9.4 em si
  ainda chega pelo fluxo antigo; o silencioso vale das
  próximas em diante.
- **Nunca interrompe**: tocando música ou baixando mídia, a
  instalação espera ficar ocioso (pausar/terminar, fila
  esvaziar, abrir de novo, job periódico). Versão adiada
  (Depois) não instala sozinha; uma mais nova, sim. Manual
  (Atualizar/Instalar agora) usa a mesma sessão: silencioso
  se der, senão uma confirmação do sistema.
- **Reservas honestas**: sem a permissão liberada, explica
  uma vez por versão com atalho para a tela do Android;
  Android antes do 12 ou condições não atendidas
  (`STATUS_PENDING_USER_ACTION`/Play Protect) apresentam a
  confirmação do sistema; falha da sessão fica no Último
  log, avisa na central/celular e cai para o instalador
  manual. targetSdk continua 34 (subir p/ 35 força
  edge-to-edge no Android 15 sem teste em aparelho): piso do
  silencioso atendido até o Android 16; no 17 o sistema
  pediria confirmação.
- **Aviso depois**: como o processo morre na troca de
  versão, o marcador de instalação (gravado com commit)
  vira "Multi Play atualizado ✓" na central + notificação
  na próxima abertura, uma vez por versão.

## O que mudou na 2.9.3 — imersivo só com a paleta e mais animações

- **Imersivo sem capa esticada**: saiu a capa desfocada/
  esticada de fundo ("pincelado feio"); o fundo agora é
  degradê suave da paleta da capa, como o mini player, com a
  capa nítida no cartão e transição ao trocar de música.
  Rótulo virou "Imersivo (cores da capa)" e a prévia reflete.
- **Cor musical**: opção na seção de cor da Personalização
  geral; a paleta da capa da música atual espalha pelo app
  inteiro (destaques, chips, barra, Baixar, listas), sem
  música/sem capa volta à cor escolhida. Salva em temas/backup.
- **Filtros do Baixar**: fonte como dois cartões grandes com
  ícone (Meus canais / Buscar no YouTube), título e botão
  mostrando o modo, chips quebrando de linha sem cortar,
  Shorts e Buscas recentes em seções separadas com limpar.
- **Mais animações** (respeitando o interruptor e o sistema):
  capa com troca animada e leve escala no play/pause, botão
  de play/favorita/aleatório/repetir com pop, progresso do
  player e do mini player deslizando, indicador da música
  tocando pulsando, itens da barra lateral e cartões de
  Temas em cascata, fundo imersivo transitando com a paleta.

## O que mudou na 2.9.2 — aviso de atualização fora do Wi-Fi

- **Causa do amigo sem aviso**: com "Atualizar automaticamente
  no Wi-Fi" ligada (padrão, inclusive vindo da 1.11.3 sem a
  chave), fora do Wi-Fi o app nem consultava se saiu versão
  nova — retornava em silêncio esperando Wi-Fi, e o job
  periódico era só em rede não medida. Quem só usa dados
  móveis nunca era avisado.
- Agora consulta em qualquer rede ao abrir/voltar e pelo job
  periódico (arquivo pequeno): saiu versão nova, registra na
  central com selo (mesmo com permissão de notificação
  negada), avisa no celular se permitido e mostra o diálogo
  com o app aberto e ocioso. Baixar o APK sozinho continua
  só no Wi-Fi; "Atualizar agora" baixa na hora porque foi
  pedido. Versão adiada não insiste; mais nova volta a avisar.
- Consulta que falhou não queima mais o intervalo de 30 min
  (nova tentativa em 5 min). Toque no aviso da central abre
  a atualização mesmo se ainda não baixou. Sobre mostra se
  as notificações estão desligadas no celular, com atalho
  para ativar.

## O que mudou na 2.9.1 — capas arrumadas, regra/coleção compactos e paleta da capa

- **Capas**: grade decodifica em 480px (200px borrava nos 118dp),
  artista em 320px, nota de espera do player de streaming não
  estica mais pela capa inteira e pedidos simultâneos da mesma
  capa não criam duas listas de espera. Auditoria das demais
  superfícies (lista, Para ouvir agora, mosaico, álbuns/pastas,
  Baixar, player, mini player, A seguir, prévias, widget,
  notificação): capa embutida da própria música primeiro, recorte
  central proporcional de ponta a ponta, neutro enquanto carrega,
  arte de exemplo só sem capa de verdade.
- **Regra e coleção ocupando menos espaço**: os botões grandes
  "O que é regra"/"O que é coleção" viraram "?" ao lado de
  Nova regra/Nova coleção numa fileira só (112dp → 56dp);
  cartões de regra/coleção/automática compactos (92dp → 58dp,
  capa 44dp) e as playlists dele aparecem primeiro.
- **Imersivo com a paleta da capa**: fundo, véu, moldura, play,
  progresso, Letra/Fila, trecho da letra e A seguir nas cores
  extraídas da capa (dominante + vibrante, escurecidas para
  leitura), com transição suave ao trocar de música. Clássico
  continua nas cores do tema.
- **Mini player com a paleta da capa**: sempre que há música,
  fundo tingido e destaque da capa enquanto explora o app;
  contornos coloridos, se ligados, seguem a paleta. Sem capa,
  volta ao tema.

## O que mudou na 2.9.0 — animações, contornos opcionais, olho na prévia e sem duplicação

- **Animações gerais melhores**: entrada em cascata dos primeiros
  itens (uma vez por música, sem reanimar na rolagem), troca de
  aba suave, mini player surgindo, capa do player abrindo,
  barra lateral com easing, toque com resposta visual. Tudo
  curto (160–280ms) e respeitando o interruptor Animações e a
  escala de animação do sistema.
- **Contornos coloridos como opção** na Personalização geral
  (Cartões), desligado por padrão: linha em degradê da cor do
  tema ao redor de cartões, busca, chips, mini player, Baixar
  e capas. Entra nos temas salvos e no backup; tema antigo sem
  o campo = desligado.
- **Área Baixar por último** na Personalização geral, logo
  antes do botão Pronto.
- **Olho na prévia**: mostra/esconde a prévia da biblioteca e
  do player para liberar espaço; escolha salva.
- **Playlists e Artistas caprichados**: mosaico com até 4 capas
  distintas na playlist, capa circular do artista, nome em até
  2 linhas, contagem + duração, cabeçalho aberto com Tocar
  tudo e Aleatório.
- **Sem duplicação**: leitura dedupada por ID/caminho, artista/
  álbum agrupados por nome normalizado (BLXCK/blxck/<unknown>
  num grupo só), adicionar à playlist avisa "já está na
  playlist" sem duplicar, detector de duplicadas por título +
  artista + duração ±3s (excluir só com confirmação).

## O que mudou na 2.8.0 — visual de verdade, letra e sem duplicar aviso

- **Player imersivo x clássico**: o véu do imersivo apagava a
  capa (72–100% de preto) e o clássico também tinha brilho da
  capa — pareciam iguais. Agora imersivo = capa desfocada
  preenchendo o fundo com véu leve; clássico = fundo sólido do
  tema. A prévia da Personalização geral ganhou mini player que
  muda na hora ao trocar.
- **Estilos de cartão**: "mais quadrado" era raio 10dp e a capa
  era forçada a 16dp; "vidro" era transparência sutil sobre
  fundo quase preto. Agora quadrado = 4dp no cartão e na capa,
  vidro = translúcido com luz no topo (sem linha colorida).
- **Sem play sobre a capa** na grade (tocar no cartão já toca;
  indicador discreto só na tocando) e capa da grade maior
  (98 → 118dp).
- **Download sem aviso duplicado**: saiu o banner no topo do
  app (e a opção dele nas Configurações). Ficam a notificação
  do celular e o registro na central com selo.
- **Letra funcionando**: a busca usava o título cru do YouTube
  ("Blxck - Agente do Caos (Shadow)") e o LRCLIB devolvia
  vazio; agora limpa o título, tenta variantes, confere
  artista/duração e baixa a letra junto com o MP3 (cache por
  título+artista, edição manual tem prioridade). Erro nunca
  fecha a janela da letra em silêncio: fica registrado no
  Último log e a janela continua com Buscar de novo/Editar.
- **Novidades em tópicos**: o aviso de atualização mostra no
  máximo 6 tópicos curtos, um por linha; Play Protect vira uma
  linha curta separada. `version.json` traz uma novidade por
  linha.

## O que mudou na 2.7.1 — atualização direto para a última versão

- **Causa**: a checagem silenciosa era 1x/dia e, pior, um APK já
  baixado ("pronto", ex. 2.6.2) fazia o app parar de consultar —
  a 2.7.0 publicada no mesmo dia nunca era anunciada, e até a
  verificação manual devolvia a versão pronta antiga. Parecia
  que tinha que atualizar versão por versão.
- **Correção**: silenciosa no máximo a cada 30 min; aviso/APK
  pendente é reconsultado antes de mostrar/instalar quando o
  intervalo vence; se saiu uma mais nova, a antiga é descartada
  (arquivo apagado) e o aviso/download passa a ser só da mais
  recente. Vale para autoatualização no Wi-Fi (inclusive versão
  que sai durante o download), aviso pronto, volta da tela de
  permissão e "Atualizar agora".
- **Manual**: Configurações → Verificar atualização consulta na
  hora, ignora adiamento e vai direto para a última publicada,
  pulando intermediárias. Sem conseguir consultar (offline),
  oferece o APK já baixado como reserva.
- Versão adiada continua sem insistir; uma mais nova que a
  adiada volta a avisar. Segurança igual: https do Drive com
  fileId conhecido, tamanho/SHA-256/ZIP/pacote/versão/assinatura.

## O que mudou na 2.7.0 — sem linhas coloridas, Músicas arrumada

- **Contornos coloridos removidos** de cartões, chips, busca,
  mini player, barra inferior, player, Baixar, Temas e diálogos:
  superfície sólida limpa; cor do tema só onde significa algo
  (tocando, selecionado, botão principal, progresso, favorita).
  Estilo "Só contorno" do Baixar virou "Cartão discreto" (valor
  salvo mantido, sem linha). Menos passes de desenho por cartão.
- **Músicas**: Mix foi para a fileira de chips e o título
  "Para ouvir agora" não corta mais; artista = álbum não repete
  na meta (lista, grade, player, faxina); título em até 2 linhas;
  chips com esmaecimento na borda indicando rolagem.
- **Otimização**: releitura da biblioteca idêntica ao voltar ao
  app não remonta lista/playlists (baixou/editou, atualiza).

## O que mudou na 2.5.3 — capas perfeitas, ícone sem fundo e selo inteiro

Correção urgente a partir dos prints em vermelho/preto com
capas em faixa no meio do cartão:

- **Causa**: a combinação de preenchimento "Inteira" com
  formato de capa/cartão alto deixava a arte larga em tira no
  meio, com barras coloridas em cima e embaixo. A opção que
  permitia isso saiu.
- **Sem personalização que quebre a capa**: preenchimento da
  capa, formato das capas e tamanho/formato da miniatura do
  Baixar foram removidos da interface. Valores antigos salvos
  e temas salvos são ignorados nesses campos, sem apagar tema
  nem outra personalização.
- **Capa de ponta a ponta como antes**: grade de Músicas
  larga 16:9 fixa, arte preenchendo toda a área com recorte
  central proporcional, sem faixa, sem fundo de
  preenchimento, sem oval e sem esticar. Lista, Baixar,
  playlists/coleções, fila, ficha, prévia, player quadrado e
  mini player quadrado seguem o mesmo princípio.
- **Ícone sem fundo**: saiu o disco vermelho atrás da chama;
  a arte fica direto sobre o fundo preto, identificável, em
  Músicas, Baixar, barra lateral e prévias. Launcher intacto.
- **Selo perfeitinho**: número inteiro dentro da área
  reservada do ícone, acima e do ladinho, por cima de tudo e
  sem corte pelo topo ou pela lateral, sincronizado com a
  barra lateral e a central.
- Vermelho com fundo preto continua padrão; demais cores e
  multicolorido seguem opções e não recriam disco atrás do
  ícone nem quebram a capa.
- Conferência visual em `preview-2.5.3.png`: grade 16:9 e
  Baixar com arte de ponta a ponta, mini player quadrado,
  ícone sem fundo sobre preto e selo inteiro, fonte grande
  simulada. Sem aparelho real nesta entrega.

## O que mudou na 2.5.2 — capas proporcionais, selo e vermelho/preto

Correção a partir dos prints da grade em dourado com
preenchimento "Inteira":

- **Causa das capas cortadas**: o download gravava a capa já
  cortada quadrada do centro da thumbnail, perdendo as
  laterais da arte. No cartão largo da grade com "Inteira",
  essa capa quadrada aparecia no meio, com faixas pretas dos
  lados e o contorno oval do brilho interno do cartão por
  cima. Downloads novos guardam a arte inteira na proporção
  original (até 1280px no maior lado, sem esticar); cada tela
  recorta ou mostra inteira proporcionalmente.
- **Nenhuma capa esticada**: biblioteca em grade/lista, mini
  player, player, Baixar, playlists/coleções, fila, ficha,
  notificação e prévia usam recorte central proporcional ou
  imagem inteira proporcional. No modo "Inteira", o fundo
  atrás da imagem vem das cores das bordas da própria capa,
  escurecidas — sem faixa preta destoante, sem réplica
  desfocada e sem oval fantasma. Músicas já baixadas melhoram
  na exibição sem baixar de novo, na medida do arquivo que já
  existe (lateral já cortada na gravação antiga não volta).
- **Mini player sempre bonito**: fotinha quadrada fixa de
  56dp, cantos arredondados e recorte central proporcional,
  independente da proporção/formato/preenchimento escolhidos
  para a página inicial. As miniaturas quadradas de "A
  seguir" seguem a mesma regra.
- **Selo do ícone acima e do ladinho**: o número de
  notificações fica deslocado para cima e para o lado do
  ícone do aplicativo, com elevação acima do disco e sem
  corte pela área de toque ou pelo cabeçalho, em Músicas e
  no Baixar, sincronizado com a barra lateral e a central.
- **Vermelho com fundo preto é o padrão**: nesta atualização
  a cor padrão atual passa a ser vermelho sobre preto de
  verdade, mantendo layout, formato de capa/cartão e demais
  personalizações, com os temas salvos intactos para voltar
  quando quiser. Vinho, âmbar, magenta, multicolorido e as
  demais cores continuam como opções na Personalização
  geral, valendo para o aplicativo inteiro sem resíduo.
- Conferência visual em `preview-2.5.2.png`: grade com capa
  quadrada/vertical e capa larga, mini player com fotinha
  quadrada, ícone com selo acima/do lado e tela em vermelho
  com fundo preto, fonte grande simulada.

## O que mudou na 2.5.1 — ícone único, barra na ordem dele e canais certos

Correção a partir dos prints da aba Músicas e da aba Baixar:

- **Um ícone só do aplicativo**: acabou o ícone quadrado preto
  ao lado do nome e o perfil separado à direita. Ficou o ícone
  circular com fundo na cor selecionada e selo de notificações,
  à esquerda ao lado de "Multi Play" em Músicas e no mesmo
  lugar no Baixar; tocar abre a barra lateral, onde ele acessa
  as notificações se quiser. O mesmo componente vale para o
  cabeçalho da barra lateral e as prévias de tema; o ícone do
  launcher não muda. O selo mostra o mesmo número da central e
  do item Notificações da barra lateral, e some ao zerar.
- **Sino fora do Baixar**: desnecessário, porque o selo no
  ícone já avisa. A engrenagem ficou, porque guarda ferramentas
  próprias do Baixar (atualizar, fila, aparência, último log),
  sem duplicar sino nem notificação.
- **Barra inferior na ordem dele**: 1 Músicas, 2 Baixar,
  3 Playlists, 4 Artistas, em todas as telas e nas prévias de
  tema. O aplicativo continua abrindo em Músicas.
- **Canais do Baixar consertados**: foto/inicial recortada em
  círculo de verdade, centrada dentro do anel iluminado, sem
  vazar para fora; nome um pouco mais para baixo, com altura
  reservada e sem corte vertical (nome longo corta com
  reticências numa linha); "Canais/Ver todos" sem quebrar.
  Canal selecionado com destaque prático — anel mais forte,
  fundo suave em volta de avatar e nome e nome em destaque;
  no modo só nome, o destaque é a pílula em volta do nome. O
  destaque acompanha a troca de canal e some no escopo
  "Todos os canais". A fileira continua compacta e os filtros
  fechados por padrão; formato de capa/cartão dele não muda.
- Conferência visual em `preview-2.5.1.png`: topo de Músicas
  com um ícone só e selo, Baixar sem sino com canais certos e
  detalhe do canal selecionado, fonte grande simulada.

## O que mudou na 2.5.0 — barra lateral, perfil com selo e cor vinho

Reorganização a partir dos prints da barra lateral e da aba
Músicas, do jeito que o Fabricio pediu:

- **Barra lateral na ordem dele**: Temas, Personalização geral,
  Configurações e Notificações no topo (com selo numérico de
  não lidas); abaixo, Biblioteca, Baixar, Playlists e
  coleções, Armazenamento e Sobre, sem duplicar os de cima.
  Cabeçalho enxuto, sem conta/login, tudo salvo no celular.
- **Topo de Músicas livre**: sino e engrenagem saíram da aba
  Músicas e moram na barra lateral. Ficou um ícone de perfil
  só, circular de verdade com anel na cor do tema, sem o
  quadrado atrás nem círculo deslocado. O número de
  notificações não lidas aparece sobre o perfil; tocar no
  perfil abre a central, e o item Notificações da barra
  lateral mostra o mesmo número — os dois somem ao zerar.
- **Personalização geral**: área própria na barra lateral com
  cor do aplicativo, aparência principal e acesso à
  aparência do Baixar, prévia ao vivo e "?" nas opções
  técnicas, sem a tela subir ao alterar opção. Configurações
  continua com reprodução, downloads, biblioteca, dados/
  backup e sobre, com acesso simples à personalização.
- **Cor vinho padrão**: o multicolorido arco-íris deixou de
  ser o padrão e virou só uma opção de cor, como âmbar,
  magenta, roxo, azul, turquesa, verde, vermelho e laranja
  (mais cor personalizada). Em cor sólida, degradês, brilhos,
  contornos, pílulas, barra inferior e player usam só tons
  da cor escolhida — nada de arco-íris escondido. Nesta
  atualização o vinho entra como cor atual, mantendo layout,
  formato de capa/cartão e demais personalizações; trocar a
  cor vale para o aplicativo inteiro, Baixar incluído.
- **Temas só dele**: a seção de temas prontos foi removida.
  Temas guarda apenas a personalização que ele salvou —
  aplicar com um toque, atualizar, renomear, duplicar,
  excluir com confirmação, desfazer e aviso ao aplicar com
  alterações não salvas. Temas salvos (incluindo o "teste 1")
  e backup com temas continuam; tema salvo antes desta
  versão volta no visual multicolorido em que foi montado, e
  backup antigo é tolerado sem recriar seção de prontos.
- Conferência visual em `preview-2.5.0.png`: barra lateral na
  nova ordem, topo de Músicas com um perfil só e selo,
  Personalização geral com opções de cor, Temas sem prontos
  e tela em vinho, fonte grande simulada.

## O que mudou na 2.4.1 — parte de cima organizada, filtros fechados

Correção a partir do print do aparelho com fonte grande e do
esclarecimento dele: o problema não era o formato da capa ou
do cartão — isso é personalização dele e continua exatamente
como ele escolheu. O problema era a parte de cima
exageradamente espaçosa, com tudo aberto o tempo todo.

- **Topo enxuto**: uma linha só com ícone, voltar, "Baixar",
  sino e engrenagem; sem título gigante nem subtítulo. Busca
  em pílula mais baixa, sem respiro exagerado entre blocos.
- **Canais compactos**: avatares e nomes menores numa linha
  só, com "Canais/Ver todos" integrado ao lado, sem bloco
  alto — trocar de canal continua visível e direto.
- **Filtros fechados por padrão**: "Meus canais/Buscar no
  YouTube", "Canal atual/Todos os canais", Todos/Novos/Não
  baixados/Baixados, Sem Shorts, ordenação, buscas recentes
  e os "?" dessas opções saíram da tela e moram num painel
  aberto pelo botão compacto **Filtros**. O botão mostra o
  resumo do que está ativo (ex.: "Filtros • Não baixados");
  fechar o painel volta para a lista sem perder o filtro.
  Na tela fica uma fileira só: botão de filtros + status.
- **Capa e cartão intocados**: layout, tamanho e formato da
  miniatura, densidade e botões continuam sendo a
  personalização/tema dele, sem redução nem formato forçado.
  Estilo artístico da 2.4.0, temas no app inteiro e todas as
  ferramentas mantidos (Colar link, regras, fila, Baixar
  novos e pendências seguem acessíveis).
- **Biblioteca e player**: só cabeçalho/controles compactados
  (topo, saudação, busca, chips, seção e respiros menores;
  barra inferior mais baixa), sem mexer no formato de capa
  escolhido.
- Conferência visual em `preview-2.4.1.png`: Baixar com
  filtros fechados (capa grande no formato dele) e painel de
  filtros aberto, fonte grande simulada. A parte de cima cai
  de cerca de 490dp para 212dp numa altura útil de 800dp —
  de ~61% para ~27% da tela antes da lista. Testes travam
  esses tetos e provam que os formatos de capa dos temas
  continuam os mesmos.

## O que mudou na 2.4.0 — sistema visual dedicado das ilustrações

- **Componentes próprios, não recolor**: novo `NeoUi.kt` desenha
  fundo escuro profundo com brilho ambiente violeta e âmbar,
  superfície de vidro translúcida, contorno fino em degradê
  roxo→violeta→âmbar, glow contido, pílulas, anéis de avatar,
  play circular em degradê e progresso em degradê com bolinha.
  Fundo, cartões, botões, chips, busca, barra inferior,
  configurações, barra lateral, sino/central e diálogos usam
  esse sistema; tema continua valendo para o aplicativo inteiro,
  incluindo o Baixar, e os temas prontos diferem em estrutura,
  não só na paleta.
- **Biblioteca como na ilustração**: marca Multi Play com parte
  em degradê, sino em círculo, saudação grande com Fabricio em
  degradê, subtítulo "O que você quer ouvir hoje?", avatar com
  anel degradê, busca larga em pílula, chips com selecionado em
  degradê, seção com "Ver tudo", grade de capas 16:9 com play
  circular sobre a arte, título, artista e duração, mini player
  flutuante com contorno degradê e barra inferior flutuante.
- **Player como na ilustração**: "Tocando agora", capa quadrada
  grande em moldura degradê com glow e coração sobre a arte,
  título/artista à esquerda, ficha em círculo, progresso em
  degradê, play grande em degradê, Letra/Fila largos, trecho da
  letra, "A seguir" com "Ver fila" e próximas músicas.
  Velocidade, timer, equalizador e volume continuam acessíveis
  rolando, sem cortar com fonte grande.
- **Baixar como na ilustração**: título grande com sublinhado em
  degradê, busca larga, "Canais" com "Ver todos", avatares
  redondos grandes com anel degradê e nome, cartões horizontais
  com contorno degradê, miniatura com play e duração, canal,
  visualizações/idade e Ouvir em degradê com MP3/MP4 em pílula
  com contorno. Meus canais, Buscar no YouTube, Colar link,
  filtros, Sem Shorts, fila e regras continuam acessíveis.
- **Galeria como na ilustração**: Meus temas com cartão
  tracejado de salvar e cartões altos, Temas prontos em grade
  com prévias como miniaturas do novo visual, nome centralizado
  e selo verde no em uso. Salvar, aplicar, atualizar, renomear,
  duplicar, excluir, desfazer e backup com temas mantidos.
- Conferência visual renderizada em `preview-2.4.0.png`
  (biblioteca, player, Baixar e galeria), comparada às
  ilustrações aprovadas. Sem aparelho real nesta entrega: capas
  reais e fonte grande mudam proporções no celular.

## O que mudou na 2.3.0 — autoatualização no Wi-Fi e estilo das ilustrações

- **Atualizar automaticamente no Wi-Fi** (Configurações → Sobre,
  ligado por padrão, com "?"): no Wi-Fi o app verifica sozinho
  (ao abrir, quando o Wi-Fi volta e por job periódico em rede
  não medida), baixa o APK em segundo plano pela conexão Wi-Fi,
  confere tamanho, SHA-256, pacote, versão e assinatura e deixa
  pronto no sino/central. Com o app aberto e sem tocar música
  nem baixar mídia, apresenta direto a confirmação; tocando,
  baixando ou em segundo plano, não interrompe e deixa
  notificação. Sem Wi-Fi não usa dados móveis; download
  interrompido guarda o parcial e retoma; APK divergente é
  apagado e nunca oferecido; versão já instalada não baixa de
  novo; download de mídia em andamento faz a atualização
  esperar (registrado no Último log). Limite honesto: app fora
  da Play Store não instala 100% sozinho no Android comum — a
  confirmação final é do sistema.
- **Play Protect explicado no fluxo de atualização**: antes do
  instalador, o app explica que "App nocivo bloqueado" aparece
  porque o Multi Play é instalado fora da Play Store e se
  atualiza pelo Drive, que não é o app detectando vírus nele
  mesmo e que para continuar é tocar em "Instalar assim mesmo"
  na tela do Google. Auditoria removeu a permissão WAKE_LOCK,
  que nenhum código usava; nenhuma tentativa de burlar o Play
  Protect. O aviso só tende a sumir de vez com publicação/
  verificação na Play Store.
- **Estilo artístico das ilustrações, não só cor**: fundo
  profundo com brilho ambiente da cor do tema, cartões escuros
  translúcidos com contorno em degradê, cantos bem
  arredondados, chips/busca em pílula com contorno tingido e
  selecionado em degradê, barra inferior flutuante com destino
  em pílula degradê. Biblioteca com saudação grande, busca
  larga com ajustes, chips, seção com "Ver tudo", grade de
  capas sem caixa pesada com play/duração sobre a arte e mini
  player com contorno degradê e aleatório. Player rolável com
  "Tocando agora", capa quadrada em moldura degradê e coração
  sobre a arte, ficha ao lado do título, play grande em
  degradê, Letra/Fila largos, trecho da letra em cache e
  "A seguir" com próximas músicas e "Ver fila". Baixar com
  título/subtítulo, busca larga com Colar link dentro,
  "Canais" com "Ver todos", avatares com anel degradê e
  cartões horizontais com Ouvir/MP3/MP4 em pílula. Galeria sem
  o cartão grande "Em uso agora", prévias mais altas/largas
  parecendo miniaturas do app.
- **Tema não é só paleta**: os 14 temas prontos diferem também
  em estrutura (lista/grade, forma de capa/cartão, densidade,
  player, layout/ações/miniatura/canais do Baixar) — teste
  automatizado exige pelo menos 12 assinaturas estruturais
  distintas entre eles.
- Conferência visual renderizada das telas novas em
  `preview-2.3.0.png` (biblioteca, player, Baixar e galeria),
  comparada às ilustrações aprovadas. Sem aparelho real nesta
  entrega: validação por compilação, testes JVM e conferência
  renderizada.

## O que mudou na 2.2.0 — fidelidade visual dos temas

Correção a partir da reclamação de que o tema mudava a cor do
aplicativo inteiro, menos do Baixar, e de que a galeria/telas não
estavam como nas ilustrações aprovadas.

- **Causa raiz corrigida**: temas estruturais preservavam a cor
  atual e o Baixar podia guardar cor/fundo próprios antigos (ex.:
  magenta), que sobreviviam à troca de tema e de cor. Agora cada
  um dos 14 temas prontos tem identidade de cor própria (Neon
  geek vira roxo/violeta, como na ilustração), aplicar tema
  limpa cor/fundo próprios do Baixar para ele seguir o
  aplicativo, e trocar paleta/cor/fundo na Aparência também
  limpa a cor antiga do Baixar. Só diverge de novo se ele
  personalizar depois, virando personalizado.
- **Migração**: quem estava num tema aplicado na 2.1.0 com o
  Baixar divergente tem só as cores reaplicadas ao abrir a
  2.2.0, sem apagar outra personalização. Visual personalizado
  sem tema fica exatamente como estava.
- **Galeria como na ilustração**: topo "Temas" + "Valem para o
  aplicativo inteiro" + ícone de paleta; "Meus temas" com "Ver
  todos", cartão tracejado "+ Salvar meu tema" e cartões altos
  com nome, "Personalizado" e botão ⋯; "Temas prontos" com
  contagem, grade de duas colunas de prévias largas, nome
  centralizado e selo verde de check no tema em uso. Prévias
  são miniaturas do aplicativo naquele tema — busca, avatares de
  canais com nome, capas coloridas de exemplo, cartões, botões
  Ouvir/MP3/MP4 e a barra inferior real — geradas das opções
  reais do tema.
- **Telas como na ilustração**: biblioteca com saudação com o
  nome dele, busca e chips com contorno/gradiente do tema,
  grade de capas com play e duração sobre a capa e mini player
  coerente; player com capa grande com contorno colorido do
  tema, título/artista à esquerda, botões Letra/Fila/Ficha e
  cartão "A seguir" com a próxima música real da fila; Baixar
  com canais em avatares redondos com nome e cartões com
  contorno tingido pela cor do tema. Contorno tingido vale
  para cartões do app inteiro, com contenção para leitura com
  fonte grande e rolagem leve.
- Testes automatizados provam, para os 14 temas prontos a
  partir de um visual magenta simulado, que cor/fundo da
  biblioteca e do Baixar são os do tema, sem resíduo; migração
  de tema pronto/salvo divergente e preservação do
  personalizado sem tema também são testadas.

## O que mudou na 2.1.0 — temas do aplicativo inteiro

- **Temas valem para o app todo**: biblioteca, player e área
  Baixar. Um tema captura paleta, fundo, Aparência principal
  (cartões, capas, densidade, lista/grade, letra, player,
  animações) e a Aparência do Baixar completa. Os 14 temas
  prontos (Clássico, Lista elegante, Banner e cards grandes,
  Grade de capas, Limpo, Compacto, Foco na capa, Cinema,
  Editorial, Galeria mínima, Claro, Neon geek, Pôster e Vidro)
  agora definem também o restante do aplicativo de forma
  coerente — Claro deixa o app claro de verdade, Neon geek é
  escuro com contorno turquesa, Compacto é denso também na
  biblioteca, Foco na capa valoriza capas e Vidro usa fundo
  gradiente com cartões translúcidos. Temas estruturais preservam
  a cor dele e todos preservam o tamanho da letra configurado.
- **Barra lateral pelo ícone do app**: tocar no ícone do Multi
  Play no canto superior esquerdo (biblioteca e Baixar) abre a
  barra lateral, com Temas em destaque como área própria — sem
  conta e sem login, tudo salvo no celular — além de Biblioteca,
  Baixar, Playlists e coleções, Configurações, Armazenamento e
  Sobre. Voltar ou tocar fora fecha.
- **Galeria de temas com prévia viva**: barra lateral → Temas
  (Configurações, Aparência e Aparência do Baixar só apontam para
  essa área; "Atalhos prontos" virou **Temas prontos**). Grade de duas
  colunas como a galeria do celular, miniatura grande renderizada
  na hora a partir das opções do tema, nome embaixo e selo de
  aplicado no tema em uso.
- **Temas personalizados dele**: "Salvar meu tema" guarda o visual
  atual com o nome que ele escolher (até 40 temas). Dá para
  aplicar, atualizar com o visual atual, renomear, duplicar e
  excluir com confirmação; tema pronto pode ser duplicado para
  personalizar. Nome repetido nunca apaga o existente em
  silêncio. Aplicar um tema com visual personalizado não salvo
  oferece salvar antes, e a galeria guarda o visual anterior
  para desfazer a troca.
- **Migração sem susto**: atualizar da 2.0.0 não muda o visual —
  ele abre exatamente como deixou, como personalizado em uso.
  Temas salvos persistem e entram no backup/exportação; backup
  antigo sem temas continua importando e tema danificado no
  backup é pulado sem falhar a restauração. Nenhum tema fecha o
  app: falha ao aplicar volta ao visual anterior e registra no
  Último log.

## O que mudou na 2.0.0 — Sol Player vira Multi Play

- **Nome e ícone novos, mesmo aplicativo**: o Sol Player agora se
  chama **Multi Play**, com a caveira de chama vermelha de visor
  preto enviada pelo Fabricio como ícone (fundo quadriculado
  removido, margem de segurança para máscara adaptativa,
  monocromático temático, mipmaps em todas as densidades e a
  mesma arte no widget). Pacote (`com.sol.player`), chave de
  assinatura e mecanismo de atualização pelo Drive são os mesmos:
  instala por cima da 1.16.0 preservando biblioteca, canais,
  playlists, coleções, favoritas, histórico, fila de downloads,
  central de notificações, configurações, Aparência principal e
  do Baixar (14 atalhos e personalizações), regras por canal e
  backup. Nome novo em tudo que ele vê: launcher, Sobre/versão,
  notificações, widget, atualizador, ajudas e mensagens; chaves
  internas, canais de notificação e fileIds do Drive ficam como
  estavam de propósito, para nada se perder.
- **Backup com o nome novo sem quebrar o antigo**: exportação e
  backup automático gravam `multi-play-backup.json` (e
  `-anterior`), o JSON leva `"app": "Multi Play"` e backup da
  época Sol Player continua importando e restaurando — a rotação
  reconhece os nomes antigos, rotaciona o conteúdo e limpa a
  pasta, mantendo no máximo 2 arquivos.
- **Otimização completa auditada** (sem tirar ferramenta nenhuma):
  equivalência "já tem essa música" sem re-normalizar a
  biblioteca por célula (regex constantes, títulos normalizados
  do índice e resultado memoizado por vídeo); Aparência em cache
  na memória em vez de reler ~30 preferências por capa/item;
  biblioteca sem carregar duas vezes na abertura; busca da tela
  inicial com debounce e sem cópias em minúsculas por música;
  aba Playlists sem parsear contagens duas vezes e coleções sem
  recalcular palavras-chave por música; capa da notificação só
  do cache (nada de decodificar na thread principal), cache
  negativo de capa e pasta da capa sem listar o diretório
  inteiro; miniaturas do Baixar no tamanho do layout, cache
  maior e entrega para todas as células que pediram a mesma
  imagem; listener da fila sem parsear JSON a cada por cento;
  selo de baixado com índice em memória e reconciliação só
  gravando quando algo muda; `formatDuration` sem
  `String.format`; jsr305 (só anotações) fora do dex; drawables
  e código mortos removidos. R8/minify ficou de fora de
  propósito: ganho grande, mas exige keep-rules e teste
  completo do extrator — spike separado, não junto da troca de
  nome.

## O que mudou na 1.16.0 — Aparência do Baixar do seu jeito

- **Customização granular da área Baixar** (engrenagem da tela
  Baixar → Aparência do Baixar, continua fora da Aparência
  principal): em vez de depender de temas prontos, ele monta o
  visual com opções como as da tela principal — layout da lista
  (lista limpa, cards grandes, grade de capas), tamanho da
  miniatura (pequena/média/grande/enorme), formato (retangular
  16:9, quadrada, arredondada, redonda, pôster/retrato, sem
  réplica desfocada), estilo do cartão (seguir o aplicativo, sem cartão, sólido, só
  contorno, vidro/gradiente), densidade (compacta/normal/
  espaçosa), botões de ação (Ouvir/MP3/MP4 separados, botão
  redondo que abre a escolha, ou enxuto ▶/MP3/MP4 — Ouvir, MP3 e
  MP4 alcançáveis em qualquer combinação), mostrar/ocultar
  visualizações e data, duração, selos (NOVO/SHORT/✓ MP3/Já tem),
  canal em destaque, título sobre a miniatura, título grande,
  seta de voltar e busca no topo, canais no topo (pílulas,
  avatares grandes ou só o nome), abas sublinhadas ou em pílulas,
  linhas do título (1/2/3) e cor de destaque/fundo próprios da
  área (seguindo o aplicativo por padrão, inclusive fundo claro
  com texto escuro só no Baixar). Tamanho da letra e animações
  seguem o global. **Voltar ao padrão da área Baixar** restaura o
  Clássico sem mexer na Aparência principal nem nos dados.
- **Quatorze atalhos prontos** que só preenchem as opções: os quatro
  de sempre (Clássico, Lista elegante, Banner e cards grandes,
  Grade de capas) mais Limpo (streaming), Compacto (baixar
  rápido), Foco na capa, Cinema (título sobre a arte), Editorial,
  Galeria mínima, Claro, Neon geek, Pôster (capas verticais
  estilo pôster, título sobre o degradê da arte) e Vidro
  (fundo gradiente colorido suave com cartões translúcidos;
  sem desfoque real do conteúdo atrás do cartão). Depois de
  aplicar um atalho, ajustar qualquer opção vira **Personalizado** e fica do jeito
  dele, sem voltar sozinho.
- **Migração sem susto**: quem estava num tema abre a 1.16.0 com
  o mesmo visual, convertido para as opções equivalentes; nada
  muda sem ele pedir. Opções persistem ao sair/voltar e atualizar
  por cima e entram no backup (backup antigo continua importando,
  e versão antiga lendo backup novo usa o tema salvo).
- **Prévia fixa no topo** da Aparência do Baixar, com itens de
  exemplo (miniatura, título, meta, selos, botões, banner e
  canais), atualizando na hora; alterar uma opção não sobe a tela
  ao topo nem perde a rolagem. Botões "?" nas opções técnicas,
  explicando sem acionar. Nenhuma combinação fecha o app: se
  montar o visual falhar, volta ao padrão (Clássico) registrando
  no Último log.

## O que mudou na 1.15.1 — crash dos temas + Aparência do Baixar separada

- **Crash corrigido**: Lista elegante e Grade de capas fechavam o
  app ao abrir o Baixar. Causa: o botão MP3 era colocado na
  fileira de ações (Clássico/Banner) e depois de novo na célula
  como botão redondo — o Android derruba com "child already has
  a parent". Agora a fileira só é montada nos temas que a usam.
- **Rede de segurança**: se montar qualquer tema falhar no
  aparelho, o app registra no Último log, volta para o Clássico
  (gravando como tema salvo), avisa na tela e abre o Baixar —
  inclusive com tema quebrado já salvo da 1.15.0, sem ficar
  trancado fora da seção. Vale para montar a tela, os canais e
  as células da lista.

- O tema da área Baixar saiu da Aparência principal (que estava
  sobrecarregada, com duas prévias fixas) e mora só nas
  configurações da seção de downloads: tela Baixar → engrenagem →
  **Aparência do Baixar** (seção Aparência no topo das Opções de
  download), tela própria com mini-prévia e os quatro temas
  (Clássico, Lista elegante, Banner e cards grandes, Grade de
  capas). Tocar aplica na hora e a prévia atualiza sem sair.
  Tema escolhido, persistência e backup inalterados; cores,
  fundo e letra continuam na Aparência principal valendo no app
  todo, e "Voltar ao padrão" de lá não reseta mais o tema do
  Baixar.

## O que mudou na 1.15.0 — três temas da área Baixar + fila + backup portátil

- **Tema da área Baixar** (engrenagem da tela Baixar →
  Aparência do Baixar; na 1.15.0 também estava na Aparência
  principal, removido na 1.15.1): os três designs aprovados viraram
  temas selecionáveis — **Lista elegante** (busca grande, abas
  sublinhadas, canais em avatares redondos, lista limpa com botão
  redondo), **Banner e cards grandes** (título grande, canal em
  destaque, cards largos Ouvir/MP3/MP4) e **Grade de capas**
  (duas colunas, capa alta, botão flutuante) — mais o **Clássico**
  (layout de sempre, padrão: atualizar não muda nada até ele
  trocar). Só a estrutura muda; cores/fundo/letra dele valem nos
  quatro, com mini-prévia na Aparência. Nos temas de botão
  redondo, tocar abre a escolha MP3/MP4. Trocar de tema preserva
  modo, busca, resultados, canal e rolagem.
- **63 Fila de downloads visível**: toque na faixa de progresso,
  na barra de pendentes (Ver fila) ou engrenagem → Fila de
  downloads. Mostra baixando agora (%), esperando e falhas;
  pausar/continuar a fila (pausa interrompe o atual de forma
  limpa, guarda parciais e retoma de onde parou; pausa persiste
  ao fechar o app), cancelar item, mandar para a frente (vira o
  próximo, sem interromper o atual) e tentar de novo/descartar
  falhas (guardadas, máx. 30).
- **60 Backup que encaixa em outro celular** (backupVersion 3):
  playlists/favoritas guardam título/artista/álbum/duração além
  do ID. Importar encaixa por ID e, se não achar, por
  nome+artista (duração ±3s); o relatório diz quantas encaixaram
  e quantas ficaram pendentes — pendentes entram sozinhas quando
  a música aparecer no aparelho. Backups v1/v2 continuam
  importando; entradas danificadas são ignoradas sem quebrar.

## O que mudou na 1.14.0 — atualização dentro do app (item 61)

- **Atualizar pelo próprio Sol Player**, via Google Drive discreto
  (pasta "Sol Player", arquivos compartilhados por link, sem
  descoberta): checagem silenciosa ao abrir (1x/dia) e manual em
  Configurações → Verificar atualização.
- Aviso com versão e notas, **Atualizar agora / Depois** (Depois
  adia aquela versão). Download com progresso cancelável, validação
  de tamanho/hash, detecção de página HTML do Drive e instalador do
  Android (permissão única de instalar apps desconhecidos).
- Só aceita APK https do Drive com o fileId conhecido e versionCode
  maior. Publicação de cada versão: ver `UPDATE-HOSTING.md`.

## O que mudou na 1.13.1 — barra enxuta + histórico sob controle

- **Pastas fora da barra inferior** (Artistas e Pastas são
  basicamente a mesma coisa): barra com **Baixar, Playlists,
  Músicas, Artistas**, abrindo em Músicas. A visão Pastas continua
  acessível pelo chip dentro de Músicas.
- **Histórico de busca só ao apertar procurar** no teclado (ou
  tocar num chip, que sobe o termo): digitar continua buscando ao
  vivo, mas termo parcial não entra mais no histórico. **Segurar
  um chip** abre Excluir do histórico / Limpar histórico inteiro.
- Correções: o termo da busca do YouTube não vaza mais para o
  filtro dos canais ao trocar de modo (cada modo guarda o seu);
  status em linha própria de altura fixa, sem sobrepor os chips;
  **Sem Shorts fixo à esquerda** na busca, com os recentes
  rolando ao lado.

## O que mudou na 1.13.0 — navegação inferior + player da busca

- **Barra inferior fixa** nas telas principais, na ordem do vídeo
  de referência: **Baixar, Playlists, Músicas, Artistas, Pastas**
  (ícone + rótulo, destino atual na cor do tema). O app continua
  **abrindo em Músicas** (baixadas no celular).
- Álbuns, Favoritas e Ouvidas moram nos chips dentro de Músicas;
  nada foi removido. Mini player fica acima da barra. Voltar de
  outro destino retorna a Músicas antes de sair; trocar de destino
  preserva rolagem, busca, resultados e canal selecionado.
- **Player completo a partir da busca**: tocar num resultado (ou
  em Ouvir) abre o streaming com capa grande, progresso
  arrastável, shuffle/anterior/play/próxima/repetir sobre os
  resultados e **Baixar MP3/MP4 sem sair do player** (segundo
  plano, sino/aviso, sem adicionar o canal). Não entra no
  histórico nem mexe na fila das músicas baixadas.

## O que mudou na 1.12.1 — busca em cascata + Sem Shorts

- **Busca no YouTube corrigida**: a 1.12.0 dependia só do
  NewPipeExtractor e falhou no aparelho nas duas fontes. Agora a
  busca tenta em cascata, parando na primeira fonte com
  resultados: (1) Innertube próprio — YouTube Music (WEB_REMIX,
  filtro Músicas) + vídeos (WEB), mesmo cliente/sessão da
  listagem de canais; (2) extractor (music_songs + vídeos);
  (3) página HTML de resultados (ytInitialData). Paginação pela
  fonte que respondeu. Cada tentativa e a causa real da falha
  (rede/bot/inesperado, com classe e HTTP) ficam no **Último
  log** (engrenagem), sem tokens/cookies; a mensagem na tela
  diferencia sem rede, bot check e erro inesperado.
- **Sem Shorts**: chip liga/desliga na lista de download
  (canais salvos, Todos os canais e busca no YouTube), ligado
  por padrão e guardado. Esconde os Shorts (marca do
  extractor/RSS ou duração até 60s), o status mostra quantos
  foram ocultados, e Baixar novos/seleção em lote respeitam o
  que está visível.

## O que mudou na 1.12.0 — busca no YouTube com preferência por músicas

- **Buscar no YouTube**: na área Baixar, botão "Buscar no YouTube"
  ao lado de "Meus canais" (a tela continua abrindo nos canais e a
  inicial nas músicas baixadas). Pesquisa no YouTube inteiro com
  preferência por músicas: junta o filtro "Músicas" do YouTube
  Music com a busca de vídeos, deduplica e ordena música primeiro
  (áudio/clipe oficial, canal Topic/VEVO, duração típica), sem
  esconder o resto. Botão "?" explica a busca.
- Resultados nos mesmos cards: miniatura, título, canal,
  visualizações/idade, duração, selos ✓ MP3/MP4 e "Já tem", botões
  Ouvir (prévia), MP3 e MP4 baixando em segundo plano com
  sino/aviso, na pasta do canal dono, sem adicionar o canal à
  coleção (mesmo caminho do Colar link). Seleção em lote também
  funciona nos resultados.
- Paginação ao rolar até o fim, buscas recentes em chips, estado
  vazio/erro com mensagem clara e Só Wi-Fi respeitado (sem Wi-Fi,
  a busca espera e avisa). Busca com debounce, sem rajada de
  requisições. Use para conteúdo seu ou autorizado.

## O que mudou na 1.11.3 — Aparência sem salto, com prévia fixa

- **Sem salto de rolagem**: mudar qualquer opção de Aparência
  (tema, cor, fundo, cartões, capas, densidade, lista/grade, letra,
  player) não fecha/reabre mais a tela — o conteúdo atualiza no
  mesmo diálogo e a linha alterada volta ao mesmo lugar da tela.
  Configurações e Opções de download também restauram a rolagem
  antes do desenho, sem piscar no topo.
- **Prévia fixa da biblioteca**: miniatura com 3 músicas de exemplo
  fixa abaixo do cabeçalho da Aparência, refletindo na hora estilo
  dos cartões, formato e preenchimento das capas, densidade,
  biblioteca em lista ou grade, tema/cor personalizada, cor do
  fundo e tamanho da letra — sem sair das configurações.

## O que mudou na 1.11.2 — área de download repaginada

- **Topo enxuto**: saíram o título "Baixar pelos canais" e o
  subtítulo da área de download. Só voltar, sino e engrenagem
  numa linha; busca e Colar link dividem a mesma linha. O espaço
  vai para os vídeos.
- **Cards de vídeo refeitos**: miniatura 16:9 maior com selos
  sobre ela (NOVO, SHORT, duração), título em até duas linhas,
  meta curto ("2,4 mi views • há 2 anos") e ações Ouvir / MP3 /
  MP4 no próprio card, sem abrir diálogo para baixar. MP3 é a
  ação principal; já baixado mostra ✓ e o toque abre as opções
  (baixar de novo continua possível). Na fila/baixando aparece
  no botão. Card mais baixo: mais vídeos por tela.
- **Filtro rápido + ordenação** (novo): Todos / Novos / Não
  baixados / Baixados e Recentes / Mais vistos, guardados para
  a próxima abertura, com botão "?" explicando. Não baixados
  esconde também o selo Já tem. O status mostra "Chrono • 12 de
  39 vídeos" quando o filtro está ativo, e a seleção em lote
  marca só o que está visível.

## O que mudou na 1.11.1 — topo limpo, Configurações refeitas e "?"

Só design, nenhum padrão ou comportamento mudou.

- **Topo da tela inicial**: saíram o ícone do sol e o nome "Sol"
  do cabeçalho (ícone do app e widget intactos). Saudação à
  esquerda, sino com badge e engrenagem à direita (48dp de toque),
  resumo "32 músicas · 2 h 33 min" e botão Baixar na linha de
  baixo. Textos quebram de linha com fonte grande, sem corte.
  Cabeçalho da tela Baixar no mesmo padrão.
- **Configurações em tela cheia**: seções Aparência, Reprodução,
  Downloads e canais, Biblioteca, Dados e backup e Sobre, em
  cartões com respiro. Título quebra de linha, valor atual vai
  abaixo como texto secundário, interruptor ou seta claros —
  acabou o diálogo apertado com rótulo cortado em "...".
  Aparência e Opções de download seguem o mesmo padrão.
  Equalizador, timer de sono e Só Wi-Fi também aparecem nas
  Configurações (mesmas opções que já existiam no player/Baixar).
- **Botão "?" de ajuda**: nas opções técnicas (crossfade, volume
  nivelado, pular silêncio, equalizador, timer de sono, qualidade
  de áudio/vídeo, Só Wi-Fi, regras do canal, ignorar Shorts,
  download automático, letra automática, armazenamento,
  duplicadas, faxina, coleções, playlists inteligentes, backup,
  aviso no topo/central, painel dos canais etc.), tocar no "?"
  abre explicação curta em português simples, com efeito
  colateral e limite conhecido. Tocar no "?" não aciona a opção
  nem muda o interruptor. Textos explicativos longos saíram das
  listas e foram para o "?" correspondente.

## O que mudou na 1.11.0 — baixar e escutar, sem trabalho

Visão: app para baixar e escutar músicas, com opção de baixar vídeo.
Itens 46–50, 52, 54, 56–59 escolhidos pelo Fabricio.

- **46 Ouvir antes de baixar**: ação Ouvir na lista do canal toca o
  áudio em streaming sem baixar, com barra de prévia (play/pause,
  fechar, Baixar MP3). Não entra na biblioteca/recentes/estatísticas.
- **47 Qualidade e formato**: Configurações de download com MP3
  alta (320 kbps), média (192), leve (128) ou áudio original sem
  converter (M4A/Opus, com capa), e vídeo 360p/720p/1080p quando
  houver, com fallback honesto. A escolha fica gravada no item da
  fila ao enfileirar.
- **48 Playlist pelo link**: colar link de playlist busca os vídeos,
  mostra quantos são (e quantos indisponíveis/fora do teto de 200),
  confirma MP3/MP4 e enfileira em lote em segundo plano pulando
  duplicadas, com resumo na central de notificações.
- **49 Regras por canal + Shorts**: por canal, formato preferido,
  duração máxima, palavras para ignorar e ignorar Shorts (ligado por
  padrão, selo SHORT na lista). Valem para automático, Baixar novos
  e lote; download manual individual continua permitido. Persiste
  e entra no backup.
- **50 Retomar download**: parciais persistentes com retomada por
  Range, tentativas automáticas com espera crescente em falha de
  rede e reaproveitamento da parte completa para só refazer a
  conversão. Cancelar limpa o temporário daquele item.
- **52 Letra no player**: letra salva, .lrc ao lado ou embutida, ou
  busca sincronizada no LRCLIB ao abrir a letra (título/artista
  enviados só nessa hora, se a busca automática estiver ligada),
  com cache offline, destaque da linha atual, toque para pular e
  edição manual. Sem letra encontrada, nada é inventado.
- **54 Fila de verdade**: tocar a seguir, adicionar à fila,
  reordenar as próximas, remover, limpar próximas e salvar a fila
  como playlist (ordem preservada).
- **56 Playlists inteligentes**: presets e regras próprias (canal/
  artista, favoritas, vezes ouvida, baixadas nos últimos dias,
  duração máxima) que atualizam sozinhas, além das automáticas e
  do mix que já existiam.
- **57 Armazenamento**: total e por canal/pasta separando áudio e
  vídeo, maiores arquivos, apagar vídeo mantendo o áudio e
  duplicados exatos por tamanho+hash, sempre com confirmação.
- **58 Coleções por tema**: coleções por palavras-chave + manual,
  com remoção manual prevalecendo sobre a regra; renomear/excluir
  sem apagar músicas. Persiste e entra no backup.
- **59 Ficha da música**: canal, link original, data do download,
  tamanho, formato/qualidade, duração, pasta, vezes ouvida e
  última vez, com ações úteis. Campo sem dado mostra
  "não registrado".

## O que mudou na 1.10.0 — download em segundo plano e sino

- **Baixar sem ficar olhando**: apertar baixar (individual, lote,
  Baixar novos, colar link/vários links) só enfileira e volta na
  hora — acabou o diálogo modal com porcentagem. Um serviço em
  primeiro plano (tipo `dataSync`) baixa um por vez em segundo
  plano, com notificação persistente de progresso (música atual,
  %, quantas faltam) e ações Cancelar esta/Cancelar fila. Dá para
  navegar na biblioteca, tocar música, trocar de canal, sair da
  tela Baixar e deixar o app em segundo plano enquanto baixa.
  Faixa discreta de progresso na tela Baixar, com toque para a
  central e X para cancelar o atual.
- **Fila que não some**: a fila continua persistida; se o app for
  fechado/morto no meio, o que faltou retoma ao reabrir (ou ao
  enfileirar de novo), respeitando Só Wi-Fi (pausa entre itens e
  retoma quando o Wi-Fi volta) e o pulo de duplicadas/equivalentes
  (quem confirmou "baixar mesmo assim" baixa de verdade). Limite
  do Android: forçar a parada do app nas configurações impede
  retomar sozinho até reabrir — a fila fica guardada.
- **Sino + central de notificações**: sino simples no cabeçalho da
  biblioteca e da tela Baixar, com badge de não lidas. A central
  guarda (até 100, recentes primeiro, persiste ao sair e voltar)
  download concluído, download falhou e vídeo novo dos canais —
  inclusive com permissão de notificação negada ou aviso do
  celular dispensado, sem duplicar o mesmo vídeo novo e sem
  consumir o selo NOVO. Toque marca como lida e navega (concluído
  busca a música na biblioteca, vídeo novo abre o canal, falha
  oferece tentar de novo). Marcar todas como lidas e limpar tudo
  com confirmação; downloads em andamento/na fila aparecem no topo
  da central com cancelar um a um ou a fila toda.
- **Aviso rápido no topo + celular**: ao concluir (e ao falhar),
  notificação do celular em destaque com o nome da música e cartão
  rápido no topo do app, estilo notificação, que some sozinho e
  abre a central no toque. Configurações → Canais ganhou
  "Avisar download concluído" e "Aviso rápido no topo" (ligados
  por padrão), ao lado do "Avisar vídeos novos" que já existia.
  Permissão de notificação negada não bloqueia download, aviso
  interno nem central.

## O que mudou na 1.9.1 — capa sem efeito e sem autoplay

- **Capa normal, sem bandas**: até a 1.9.0 o download gravava a capa
  quadrada com a thumbnail 16:9 no meio e bandas desfocadas em
  cima/embaixo (réplica do meio). Agora o download grava a capa já
  cortada quadrada do centro da thumbnail, e a exibição corta as
  bandas das músicas já baixadas (detecção pelo padrão: imagem
  quadrada com faixas lisas/desfocadas nas bordas esperadas; capa
  quadrada de verdade não é cortada). Vale para player, mini player,
  lista, grade, álbuns, notificação e widget.
- **Configurações → Aparência → Preenchimento da capa**: **Cortar
  (sem efeito)** é o padrão; **Desfocado** mantém o efeito antigo;
  **Inteira** mostra a imagem toda sobre o fundo do tema. Com prévia
  ao vivo, persistido e incluído no backup.
- **Redondo é círculo**: o contêiner da capa do player agora é
  quadrado de verdade (antes ocupava a altura que sobrava e o
  formato redondo virava oval).
- **Não toca sozinho ao abrir**: a restauração do estado preparava o
  player pausado, mas aplicava a velocidade de reprodução —
  `setPlaybackParams` com velocidade > 0 retoma um MediaPlayer
  pausado, então reabrir o app começava a tocar. A velocidade agora
  só entra no play explícito, e uma guarda de intenção explícita
  garante que abrir/restaurar, trocar aparência, ganhar foco de
  áudio ou reconectar fone nunca inicia reprodução; só o play do
  usuário (botões, tocar numa música, mix, notificação/widget/fone).
  A retomada após interrupção de outro app continua valendo na mesma
  sessão, sem quebrar a correção de foco da 1.6.1.

## O que mudou na 1.9.0 — sol do avatar, repaginada e Aparência

- **Ícone novo**: o sol do avatar do Sol no Muse (esfera dourada
  texturizada + raios ondulados laranja), com o fundo branco removido
  e fundo escuro quente com brilho dourado atrás — valoriza o dourado
  na tela inicial e conversa com o tema escuro do app. Foreground
  adaptativo com margem para a máscara não cortar os raios, mipmaps,
  round icon e a mesma marca no cabeçalho/widget.
  (`icon/make_avatar_icon.py` gera tudo a partir do avatar;
  `icon/sol-player-icon-avatar.png` é o ícone final 1024px.)
- **Repaginada visual**: fundo com gradiente do tema + brilho da cor
  de destaque no topo, cartões com gradiente diagonal e borda fina,
  mini player com contorno na cor do tema, player imersivo com a capa
  desfocada no fundo. Telas continuam limpas, opções atrás da
  engrenagem, regra anti-quebra mantida.
- **Configurações → Aparência e personalização**, com **prévia ao
  vivo** de um cartão de música no topo: tema (paleta ampliada:
  dourado do sol, laranja, turquesa, coral, lavanda, menta),
  **cor personalizada** por amostras, cor do fundo, estilo dos
  cartões (arredondado / mais quadrado / vidro), formato das capas
  (arredondada / quadrada / redonda), densidade da lista
  (confortável / compacta), biblioteca em lista ou **grade de
  capas**, tamanho da letra do app (pequena / normal / grande, sobre
  a fonte do sistema), visual do player (imersivo / clássico),
  animações liga/desliga e **Voltar ao padrão**. Tudo persistido,
  aplicado ao fechar o painel e incluído no backup (backup antigo
  continua importando; atualizar não reseta tema/fundo já escolhidos).

## O que mudou na 1.8.0 — já tem, painel, novas primeiro, vídeo novo e mix

Cinco itens (38, 44, 45, 17 e 18):

- **38) "Você já tem essa música"**: o selo ✓ MP3/MP4 (reconciliado com
  os arquivos reais) já existia, mas só reconhecia o mesmo vídeo já
  baixado. Agora a lista de vídeos também mostra o selo **"Já tem"**
  quando a biblioteca já tem a mesma música vinda de outro canal ou
  com nome um pouco diferente (título normalizado sem acento/caixa/
  embalagem tipo "(Clipe Oficial)", duração próxima; duração muito
  divergente não marca). Tocar para baixar avisa "Você já tem essa
  música na biblioteca" com **Baixar mesmo assim / Cancelar**; no
  lote, as equivalentes são puladas e contadas no resumo.
- **44) Painel dos canais** (engrenagem de Baixar pelos canais →
  Painel dos canais, ou Configurações → Canais): um cartão por canal
  com avatar, vídeos novos, quantos MP3/MP4 já baixou, espaço ocupado
  e última vez que ouviu algo do canal, ordenado por novidades/uso.
  Tocar no cartão abre o canal; o interruptor do cartão liga o
  download automático daquele canal. Abrir o painel não dispara rede.
- **45) Filtro "Novas primeiro"**: botão visível na tela inicial que
  ordena com as baixadas/adicionadas mais recentes no topo (a
  ordenação já existia escondida nas Configurações; agora está na
  frente e **persiste entre aberturas**, junto das outras ordenações:
  título, artista, maior/menor tempo). A aba de últimas tocadas foi
  renomeada para **Ouvidas** para não confundir com o filtro.
- **17) Vídeo novo sem trabalho**: o app verifica os canais salvos ao
  abrir (com trava de intervalo) e periodicamente em segundo plano
  (JobScheduler, 6 em 6 horas). Vídeo novo gera notificação com ações
  de abrir/baixar MP3, sem repetir aviso do mesmo vídeo e sem inundar
  na primeira verificação. Segurar o canal (ou o interruptor no
  painel) marca **"baixar novos automaticamente"**: no Wi-Fi baixa o
  MP3 sozinho pela fila pendente; sem Wi-Fi, espera nela. Desligado
  por padrão por canal; avisos têm liga/desliga geral em
  Configurações → Canais. Notificação negada não quebra nada.
- **18) Mix inteligente + playlists automáticas**: botão **▶ Tocar
  mix** na tela inicial monta uma fila sem repetição misturando mais
  tocadas, baixadas novas e esquecidas (cada toque, um mix novo). Na
  aba Playlists aparecem as automáticas marcadas com ✨ —
  **Baixadas esta semana**, **Mais tocadas**, **Nunca tocadas** e uma
  por canal — tocáveis e compartilháveis, sem misturar com as
  playlists manuais (e sem opção de apagar).

## O que mudou na 1.7.2 — novo ícone

- **Ícone novo do aplicativo**, escolhido pelo Fabricio: sol dourado
  com play branco no centro, raios, órbitas finas e notas musicais
  orbitando, sobre fundo preto sólido. Adaptive icon com fundo preto
  e desenho com margem de segurança (a máscara do Android não corta
  as notas), mais os mipmaps legados em todas as densidades. Nenhuma
  outra mudança — a correção de permissão da 1.7.1 continua intacta.

## O que mudou na 1.7.1 — permissão de áudio x notificações

- **Bug corrigido (músicas sumiam ao trocar o tema):** a permissão de
  áudio e a de notificações eram pedidas juntas e o resultado olhava
  só o primeiro item. Se o áudio estava permitido mas as notificações
  negadas, o `recreate()` da troca de tema/fundo pedia só notificações
  e tratava a negação delas como negação de áudio: lista vazia e o
  aviso "precisa da permissão de áudio", mesmo com o áudio permitido
  nas configurações. Agora as duas são independentes: com o áudio
  concedido a biblioteca carrega na hora, o resultado é mapeado por
  nome de permissão, o aviso de áudio só aparece se o áudio for
  negado, e o `onResume()` reconfere a permissão real.

## O que mudou na 1.7.0 — vários links, faxina e backup automático

Três itens escolhidos pelo Fabricio (26, 27 e 31):

- **26) Colar vários links de uma vez** (Baixar pelos canais → Colar
  link): o campo aceita vários links — um por linha ou misturados em
  texto (watch, youtu.be, shorts, live, embed, music.youtube.com, com
  ou sem https). O app mostra quantos links reconheceu enquanto cola,
  remove repetidos, lista os não reconhecidos e, ao confirmar, baixa
  um a um em MP3 ou MP4 reaproveitando a fila pendente e o Só Wi-Fi.
  Cada música salva na pasta do canal dono, identificado na hora,
  **sem adicionar canal nenhum à coleção**. Um link só continua
  baixando direto, como antes. Falha num item não derruba o lote;
  o resumo final mostra baixados/pulados/falharam.
- **27) Faxina da biblioteca** (Configurações → Biblioteca → Faxina
  da biblioteca): varredura que agrupa músicas **sem capa**, com
  **artista/álbum genérico** ("Início", "<unknown>", vazio), com
  **título bagunçado** (caixa alta total, espaços duplos, sufixo
  "(1)") e **muito curtas** (menos de 30s). Cada grupo tem seleção;
  tocar numa música abre o Editar. Nomes bagunçados podem ser
  corrigidos em lote com antes/depois ("AMOR DE MÃE" → "Amor de
  Mãe"), gravando no arquivo/MediaStore pelo mesmo caminho do Editar
  (com consentimento do sistema quando exigido). Excluir selecionadas
  reusa a exclusão real em lote. Nada muda sem confirmação, e a
  Faxina não substitui o detector de Duplicadas.
- **31) Backup automático bem feito** (Configurações → Dados →
  Backup automático): liga/desliga + pasta escolhida uma vez (SAF,
  permissão persistente). Um **arquivo único rotativo**
  (`sol-player-backup.json`, com `sol-player-backup-anterior.json`
  como rede de segurança — **no máximo 2 arquivos**, duplicados
  homônimos são limpos). Conteúdo: canais com nomes personalizados,
  playlists, favoritas e ajustes (tema, fundo, crossfade, volume
  nivelado, pular silêncio, só-Wi-Fi). Roda **1x por semana** ao
  abrir o app, em segundo plano; tem "Fazer backup agora", mostra a
  data do último e avisa falha no máximo 1x por dia. "Restaurar do
  backup automático" mescla sem apagar nada. O formato virou
  backupVersion 2 (com `settings`); backups antigos v1 continuam
  importando, sem mexer nos ajustes atuais.

## O que mudou na 1.6.1 — play que pausava sozinho + Configurações

- **Bug crítico corrigido (play pausava sozinho ~1s depois):** a causa
  era o foco de áudio introduzido na 1.6.0. Cada play criava um
  `OnAudioFocusChangeListener` e um `AudioFocusRequest` novos; no
  Android, pedir foco de novo faz o listener anterior receber
  `AUDIOFOCUS_LOSS`, e o handler antigo respondia com
  `togglePlayPause()` — pausando a música que tinha acabado de
  começar, em qualquer música, na biblioteca e no player.
  Correção (`AudioFocusPolicy`, lógica pura testada): um único
  listener e um único request reutilizados, só pede foco se ainda
  não tiver, perda de foco pausa de forma explícita e idempotente
  (`pause()`/`resume()`, nunca toggle cego — inclusive no callback
  da MediaSession e no receiver de fone), perda transitória retoma
  no GAIN só se foi o foco que pausou (pausa do usuário nunca religa
  sozinha), duck sem pausar e abandono do foco só no stop de vez.
- **Configurações de verdade:** o ••• do cabeçalho virou uma
  **engrenagem** que abre o painel "Configurações" por seções —
  Aparência (tema de cor de destaque e **cor do fundo**: grafite,
  preto puro, azulado, roxo escuro, verde escuro), Reprodução
  (crossfade, volume nivelado e pular silêncio com interruptores),
  Biblioteca (ordenar, duplicadas, estatísticas) e Dados (exportar/
  importar backup, verificar atualização). Nenhum item do menu
  antigo se perdeu.
- **Baixar pelos canais limpo:** visível só título + engrenagem,
  chips de canais, "Canal atual / Todos os canais" **acima** da
  barra de pesquisa, pesquisa, **Colar link** e a lista (Baixar
  novos e fila pendente continuam aparecendo só quando existem).
  Atualizar, Selecionar vários, Testar conexão, Último log e
  Baixar só no Wi-Fi (interruptor) moram no painel da engrenagem.

## O que mudou na 1.6.0 — notificação estilo Spotify + itens 1, 3, 5, 11, 13 e 14

- **Notificação / tela de bloqueio estilo Spotify**: agora existe uma
  `MediaSession` de verdade (`MediaSessionManager`), ativa durante a
  reprodução, com metadados (título, artista, álbum, duração), capa
  512px, estado (tocando/pausado, posição, velocidade) e ações
  play/pause/anterior/próxima/seek/parar — inclusive fone Bluetooth e
  botões de mídia. A notificação usa `Notification.MediaStyle` com o
  token da sessão, visibilidade pública, categoria transport, capa
  grande, ações compactas e cor do tema; o serviço em primeiro plano
  é do tipo `mediaPlayback`. Pausado, o cartão continua controlável na
  tela de bloqueio; parar de vez remove notificação e sessão.
  Foco de áudio e pausa ao tirar o fone também entraram.
- **1) Editar música** (segurar a música → "Editar"): título, artista,
  álbum e capa (galeria, recorte quadrado). Grava nas colunas do
  MediaStore e, em MP3, reescreve o ID3 no arquivo preservando o
  áudio; capa escolhida vira override privado e vale para qualquer
  formato. Sem permissão de escrita, pede o consentimento do sistema.
- **3) Buscar em todos os canais** (Baixar pelos canais → "Todos os
  canais"): procura o termo em todos os canais salvos, usando cache e
  atualizando canal a canal com progresso, respeitando o só-Wi-Fi.
  Resultados etiquetados com o canal, selos corretos, tocar baixa e
  segurar seleciona (lote pode misturar canais).
- **5) Volume nivelado + pular silêncio** (menu •••; **desligados por
  padrão**): análise de cada faixa uma vez, fora da UI, com cache —
  ganho para igualar o volume médio com teto de segurança e pulo do
  silêncio do início/fim. Sem análise ainda, toca normal.
- **11) Compartilhar** (segurar a música → "Compartilhar"; segurar a
  playlist → compartilhar músicas ou exportar ZIP): manda o arquivo
  pelo seletor do Android (WhatsApp etc.) com permissão de leitura.
- **13) Gestos no player** (na capa): deslizar esquerda/direita troca
  de música, dois toques favorita com coração animado, deslizar
  vertical mexe no volume.
- **14) Temas de cor** (menu ••• → "Tema"): Âmbar (padrão), Roxo,
  Azul, Verde, Vermelho e Rosa sobre o fundo escuro, persistido;
  widget e notificação acompanham a cor. O ícone continua o sol âmbar.

## O que mudou na 1.5.0 — duplicadas, só-Wi-Fi, continuar, widget e crossfade

Cinco itens escolhidos pelo Fabricio:

- **Duplicadas** (menu ••• da biblioteca → "Duplicadas"): agrupa músicas
  com o mesmo título normalizado (sem acento/caixa/sufixo "(1)") e
  duração a até 2s. Cada grupo mostra capa, cópias com pasta/tamanho/
  data; a melhor cópia (metadados mais completos; empate, a mais
  antiga) vem marcada "manter" e as outras pré-marcadas para apagar.
  Dá para trocar a seleção, mas nunca apaga todas as cópias. A exclusão
  é real (arquivo do celular), com um consentimento do sistema para o
  lote no Android 11+ e limpeza de favoritas/playlists/fila/selos.
- **Baixar só no Wi-Fi + fila que continua** (botão "Só Wi-Fi" em
  Baixar pelos canais; **desligado por padrão**): ligado e sem Wi-Fi,
  o lote/Baixar novos não começa — fica guardado na fila pendente com
  aviso; download avulso (colar link/toque) avisa e não baixa. Se o
  Wi-Fi cair no meio do lote, pausa entre itens (ou no item, sem
  marcar falha) e o que faltou fica pendente. A fila pendente é
  persistente: fechar o app ou cair a internet não perde o lote; ao
  reabrir Baixar pelos canais aparece "N downloads pendentes" com
  Continuar/Cancelar. Continuar retoma do que faltava, sem rebaixar
  os concluídos. Cancelar limpa a fila.
- **Continuar de onde parou**: fila, música atual, posição, aleatório,
  repetição e velocidade são salvos durante a reprodução. Ao abrir o
  app, o mini player volta pausado na mesma música/posição — play
  continua dali. Nunca toca sozinho ao abrir. Música excluída no meio
  do caminho é pulada para a próxima existente.
- **Widget** na tela inicial: capa, título, artista,
  anterior/play-pause/próxima; toque no corpo abre o app. Os botões
  controlam mesmo com o app em segundo plano (e restauram a fila se o
  processo tiver morrido). Redimensionável (4x1/4x2).
- **Crossfade** (menu ••• → "Crossfade", ou segurar o botão do
  equalizador no player; **desligado por padrão**): desligado/3s/5s/8s.
  Dois MediaPlayers alternando com volumes em potência igual;
  respeita aleatório e repetição (repetir uma não troca de música);
  próxima/anterior/seek/pause cancelam o fade sem volume preso.

## O que mudou na 1.4.4 — capas próprias + selo reconciliado

Dois bugs relatados com prints:

- **Capas repetidas em download em lote.** Causa raiz: a exibição
  buscava primeiro o `albumart` do sistema
  (`content://media/external/audio/albumart/<albumId>`), que é arte
  **por álbum** — e como todo download do mesmo canal grava
  álbum = nome do canal, o Android agrupa as músicas num álbum só e
  devolve a mesma capa para todas. O download em si estava certo:
  thumbnail buscada por `videoId`, pasta temporária por vídeo, APIC
  gravado com a capa daquele vídeo (o log agora registra tamanho+hash
  da capa de cada item do lote). Correção: a capa **embutida no
  arquivo da própria música** (`embeddedPicture`) vem primeiro;
  albumart do sistema, thumbnail e `cover.jpg` da pasta ficam como
  reserva (sem regredir a 1.2.1: se a embutida falhar, as outras
  fontes ainda tentam). Cache de capa chaveado por música
  (id + URI + tamanho + modificação), nunca só por álbum/canal.
  Músicas já baixadas com APIC certo passam a mostrar a capa certa
  sem rebaixar; se alguma tiver APIC errado no arquivo, só rebaixando.
- **Selo ✓ MP3/MP4 não sumia ao excluir a música.** Causa raiz: o
  registro de baixados era só um conjunto de `videoId`s, nunca
  conferido contra os arquivos reais. Correção: registro v2 guarda
  nome do arquivo, caminho relativo (`Music/<canal>` /
  `Movies/<canal>`), título, canal e URI; registros antigos são
  migrados e localizados por título/pasta a partir dos caches de
  canal. Ao abrir **Baixar pelos canais**, ao voltar para a tela e
  depois de baixar, o app consulta o inventário do MediaStore
  (áudio e vídeo) e desmarca o que não existe mais no aparelho — o
  selo some e o lote baixa de novo em vez de pular. Excluir pelo app
  desmarca na hora. Se a consulta de um formato falhar, nada daquele
  formato é desmarcado. Renomear/mover o arquivo fora do app pode
  perder o selo (aceitável); selo sem arquivo, não. A reconciliação
  nunca apaga arquivo, só a marca.

Instala por cima da 1.4.3 preservando todos os dados.

## O que mudou na 1.4.3 — Baixar pelos canais + excluir do celular

- A área de download foi renomeada para **Baixar pelos canais**.
- **Barra de seleção refeita em grade 2×2** (MP3 / MP4 em cima,
  Todos / Cancelar embaixo). Numa linha só, a 360dp com fonte do
  sistema a ~1.3x, sobravam 12–44dp de texto por botão e tudo virava
  reticências ("✓ T…", "⬇ …", "✕ Ca…"). Em duas colunas cada botão
  tem ~142dp, com ~105dp livres para o texto — os quatro rótulos
  cabem inteiros.
- **Excluir do celular:** segurar uma música na biblioteca ganhou
  **Excluir do celular**, com confirmação mostrando título/artista e
  avisando que apaga o arquivo do aparelho, não só do app. A exclusão
  é real, via MediaStore pelo URI da música: Android 11+ usa
  `MediaStore.createDeleteRequest` quando o arquivo é de outro app,
  Android 10 trata `RecoverableSecurityException` com o consentimento
  do sistema, Android 8/9 pede permissão de escrita e apaga direto.
  Se o consentimento for negado, nada some. Depois de excluir, a
  música sai da biblioteca, favoritas, recentes, playlists, mais
  tocadas e da fila; se era a que estava tocando, pula para a próxima
  (ou para, se não houver). Estatísticas e cabeçalho atualizam.

Instala por cima da 1.4.2 preservando todos os dados.

## O que mudou na 1.4.2 — layouts à prova de fonte grande + ícone novo

Correção a partir dos prints reais do Fabricio (fonte do sistema
grande, ~1.3x), sem mexer em nenhuma função:

- **Área Baixar:** botões reorganizados — linha 1 **Atualizar** +
  **Colar link** largos; **Baixar novos** em linha própria de largura
  total quando aparece; linha 2 **Selecionar** + **Testar** + **Log**
  (rótulos curtos, 1 toque). Ícones dos botões fixos em 18dp. Nenhuma
  palavra quebra no meio ("Atuali/zar", "Cola/r link" acabaram): todo
  botão/chip do app agora é 1 linha com reticências, sem largura
  mínima do tema (`SolTheme.noBreak` + estilos XML).
- **Barra de seleção:** contador + **Todos / MP3 / MP4 / Cancelar**
  com pesos que respeitam o texto — legível com fonte grande.
- **Rodapé removido:** o texto "Use só para vídeos seus ou
  autorizados…" saiu da tela Baixar (ocupava espaço); a linha curta
  dentro do diálogo Colar link continua.
- Cabeçalho do Baixar compactado (título/subtítulo em 1 linha) e
  status em 1 linha ("BLXCK • 30 vídeos").
- **Tela inicial:** cabeçalho refeito e compacto — novo sol +
  "Sol Player" numa linha, subtítulo ("Boa tarde • 24 músicas •
  2 h 2 min") numa linha embaixo, **Baixar** e **•••** alinhados;
  busca logo abaixo, sem o espaço morto de antes.
- **Ícone do app novo:** sol âmbar detalhado (disco com gradiente,
  12 raios, brilho suave) em **PNG com fundo transparente**
  (`icon/sol-icon.png`, 1024×1024, gerado por `icon/make_icon.py`),
  para mesclar com o papel de parede — sem o fundo preto. Adaptive
  icon com background transparente e foreground PNG com margem
  segura; mipmaps PNG 48–192 (+ round) e `roundIcon` no manifest.
  O cabeçalho da biblioteca usa o mesmo sol.
- Auditoria do mesmo defeito em player, mini player, fila,
  estatísticas e diálogos: rótulos longos encurtados ("Baixar MP3",
  "É meu, adicionar"), selos "✓ MP3/✓ MP4", textos de item em
  1 linha com reticências.

Instala por cima da 1.4.1 preservando todos os dados.

## O que mudou na 1.4.1 — Colar link baixa direto

**Colar link** agora baixa só aquele vídeo/música, direto, **sem
adicionar o canal à coleção** e sem diálogo de confirmação: colar →
MP3 ou MP4 → baixa. O canal dono entra apenas numa lista efêmera
daquele download (`ephemeralChannels`, função pura testada) — nada é
persistido no `DownloadStore`, nenhum chip novo aparece e o canal
ativo não muda. O arquivo continua salvando em
`Música/<nome do canal>/` ou `Filmes/<nome do canal>/` com capa e
metadados, usando o nome real do dono mesmo sem ele estar salvo, e o
selo de baixado reconhece o vídeo se o canal for adicionado depois.
Adicionar canal continua existindo só no fluxo explícito **+ Canal**.
Texto do diálogo atualizado: "Baixa só esse vídeo/música, sem
adicionar o canal à sua lista. Use só para conteúdo seu ou
autorizado." Instala por cima da 1.4.0 preservando todos os dados.

## O que mudou na 1.4.0 — visual profissional + ferramentas

Melhoria visual completa mantendo a identidade âmbar "sol" sobre escuro,
sem mexer no motor de download/extractor nem nos dados salvos (instala
por cima da 1.3.4 preservando canais, nomes, playlists e favoritas).

**Design system** (`Theme.kt` — `SolTheme`): tokens únicos de cor
(fundo `#0B0B10` com gradiente até grafite quente `#17130C`, superfícies
`#15151D/#1D1D27/#262633`, acento `#FFC24B`), raios consistentes
(cards 18dp, chips/botões pill, capas 14dp), tipografia (título 24–28
bold, seção 17, corpo 15, legenda 12–13), margens de 20dp, alvos de
toque ≥48dp, ripple âmbar, ícones vetoriais novos e diálogos/menus no
visual do app (sem o cinza padrão do sistema).

- **Biblioteca:** cabeçalho com marca do sol, saudação + contagem de
  músicas e tempo total, busca pill com ícone, abas como chips
  refinados, cards de música com capa arredondada, indicador de
  "tocando agora" (título âmbar + ícone), coração de favorita, cards de
  álbuns/artistas/pastas/playlists com capa grande, contagem e tempo
  total, estados vazios com ícone e texto útil por aba, botão Baixar
  pill âmbar com ícone e menu **•••** (ordenar, estatísticas, backup,
  atualização).
- **Mini player:** card flutuante arredondado com capa, título/artista,
  play/pause circular âmbar, próxima e barrinha de progresso fina âmbar
  na base.
- **Player:** cabeçalho "Tocando agora" com voltar e fila, capa grande
  arredondada com sombra, fundo com brilho derivado da cor dominante da
  capa (escurecida; fallback âmbar), seekbar fina âmbar com thumb
  discreto, controles grandes equilibrados e linha secundária em card
  (favorita, velocidade, timer, equalizador) com estado ativo âmbar.
- **Baixar:** cabeçalho consistente, chips de canal com avatar/inicial
  e selecionado âmbar, busca pill, ações com ícones sem apertar
  (Atualizar / Colar link / Selecionar / Baixar novos / Testar conexão /
  Último log), cards de vídeo com thumbnail 16:9 arredondada maior,
  selos (✨ NOVO, Short, duração, ✓ MP3/MP4 baixado), barra de seleção
  fixa embaixo com contador + Baixar MP3s/MP4s, progresso com barra
  âmbar e estados vazios claros.
- **Ícone:** sol âmbar minimalista refinado (halo suave, raios
  arredondados) sobre escuro, adaptive icon mantido.

**Ferramentas novas**

- **Fila de reprodução:** segurar uma música → Tocar agora / Tocar a
  seguir / Adicionar à fila / Favoritar / Adicionar à playlist. No
  player, botão de fila mostra atual + próximas; tocar pula, ✕ remove.
- **Novos dos meus canais:** vídeos ainda não baixados e não vistos
  desde a última visita ganham selo **✨ NOVO**; botão **Baixar novos
  (N)** baixa os MP3s novos do canal ativo em lote. Primeira visita não
  marca o canal inteiro.
- **Estatísticas** (menu •••): total de músicas e tempo, favoritas,
  playlists, canais, áudios/vídeos baixados, mais tocadas (contador de
  reproduções persistido) e espaço da biblioteca.
- **Equalizador** com presets (Normal, Grave+, Agudo+, Vocal, Festa,
  Suave) via `android.media.audiofx.Equalizer` na sessão do player;
  qualquer falha é ignorada e nunca quebra a reprodução.
- **Backup:** exportar/importar canais + playlists + favoritas em JSON
  pelo seletor de arquivos do Android; importação mescla sem apagar
  nada e preserva nome personalizado local.

**Otimizações:** capas com pool limitado (3 threads) e deduplicação de
pedidos simultâneos (antes: uma thread por capa), miniaturas com decode
amostrado (~320px) e cache limitado de 12 MB, avatares de canal com
cache, ViewHolders corretos e IDs estáveis nas listas, menos alocações
e rebinds (capa só recarrega quando a música muda).

Validação: suíte JVM com **243 checks** (206 anteriores + 37 novos:
cor dominante, fila, novos vídeos, estatísticas/formatação, backup,
equalizador). Sem emulador: o visual final só confirma no celular.

## O que mudou na 1.3.4 — nome dos canais

Na 1.3.3 o download voltou a funcionar, mas canal salvo ficava com nome
"Início": o `og:title` da página inicial/consentimento do YouTube era
aceito como nome válido ao completar os dados do canal.

- Título genérico ("Início", "Home", "YouTube", "Página inicial",
  "Canal", vazio — com/sem acento) nunca é nome de canal, em nenhum
  caminho (página, oEmbed, extractor, merge).
- Nome real buscado em ordem: RSS do canal (autor do feed) → página
  `/channel/ID` (channelMetadataRenderer / c4TabbedHeaderRenderer /
  pageHeaderRenderer, og:title só se não-genérico) → extractor →
  @handle como nome de exibição.
- Canais já salvos como "Início" se corrigem sozinhos em background ao
  abrir a área **Baixar** (sem apagar nada).
- **Editar nome:** segure o chip do canal → **Editar nome** (ou
  **Remover canal**). Nome editado fica salvo (`customName`), não é
  sobrescrito pela correção automática e é o nome usado nas pastas
  `Música/<nome>` e `Filmes/<nome>` dos próximos downloads. Apagar o
  nome editado volta ao nome real do canal.

## O que mudou na 1.3.3 — correção completa (auditoria da 1.3.2)

Na 1.3.2 o download continuou falhando com bot check e ainda regrediu:
não dava mais para adicionar canal. A auditoria + pesquisa
(`research/REPORT.md`) acharam as causas:

- **Causa raiz do bot check:** o NewPipeExtractor **0.26.5** tentava o
  cliente **ANDROID primeiro** e lançava "Faça login para confirmar que
  você não é um bot" **antes de chegar ao VISIONOS**. Na **0.27.1**
  ANDROID/IOS foram removidos e os streams vêm **só do VISIONOS** — o
  bump do extractor (com jsoup 1.24.1 e protobuf-javalite 4.36.2, deps
  do POM) é a correção principal. `ServiceList.YouTube` no lugar de
  `getService(0)`.
- **PO token como plano B:** o provedor WebView/BotGuard do NewPipe foi
  portado (pacote `com.sol.player.potoken`, asset `po_token.html`, sem
  RxJava/AndroidX/Okio, timeouts e retorno `null` gracioso em qualquer
  falha) e registrado via `setPoTokenProvider`. **Na 0.27.1 isso é
  no-op documentado** (só WEB, aguardando SABR): nada depende dele; o
  status aparece no diagnóstico como "registrado, extractor 0.27.1
  ainda não usa". Fica pronto para um extractor futuro com SABR.
- **Downloader do extractor alinhado ao NewPipe:** UA padrão Firefox 153
  desktop, `Accept-Language: pt-BR`, sem injetar `CONSENT/SOCS` (o
  extractor gera o dele; no máximo `PREF=f2=8000000` em host YouTube),
  HTTP 429 → `ReCaptchaException`, redirects manuais incluindo POST
  (301/302/303 viram GET, 307/308 preservam), headers de **resposta em
  minúsculas** (o extractor busca `set-cookie` minúsculo), gzip só
  quando é gzip de fato, sem `br`, `disconnect` em `finally`.
- **UA de download certo:** URLs `c=VISIONOS` baixam com o UA nativo
  `com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS
  26_6_0 like Mac OS X; BR)` (o que gerou a URL). O cliente VISIONOS do
  fallback próprio subiu para 1.04/`26.6.0.23O770` com esse UA, e a
  rotação virou VISIONOS → TVHTML5 → (últimos recursos) ANDROID_MUSIC,
  ANDROID_VR, IOS, ANDROID, parando após 2 bot checks seguidos, com
  backoff curto + jitter.
- **Adicionar canal multi-caminho** (a regressão): `getText` **sem
  cookie de sessão** por padrão (a sessão persistida sem TTL da 1.3.2
  envenenava a página do canal) e host validado antes de qualquer
  cookie. `@handle`/URL tenta, em ordem: Innertube
  `navigation/resolve_url`, página `www` (Firefox desktop), página
  `m.youtube.com` (UA mobile) e `ChannelInfo` do extractor; link de
  vídeo tenta oEmbed, extractor e clientes próprios; nome/handle/avatar
  são completados pela página `/channel/ID` ou extractor (placeholder
  "Canal" só como último recurso). Página de consentimento/bot conta
  como falha daquele caminho, e o erro final **lista tentativas e
  causas** (HTTP/classe), com retry quando é bloqueio temporário.
- **Sessão fallback saneada:** chaves antigas `yt_visitor_data`/
  `yt_cookies` apagadas na primeira abertura; novas chaves `yt2_*` com
  **TTL de 6h**, snapshot atômico, sem token genérico como visitorData,
  sem Cookie web para clientes mobile/VISIONOS/TV, re-bootstrap no
  máximo 1x por download.
- **Robustez:** `catch Throwable` nas fronteiras (extractor, canal,
  download, lote, colar link) virando erro com a classe; UI sempre
  resetada em `finally`; guard `isFinishing/isDestroyed` antes de
  diálogos; cancelamento checado entre clientes; walk do browse com
  limite de profundidade/nós.
- **Download sem corrupção:** `RandomAccessFile` com truncar/seek no
  retry de chunk (bytes parciais nunca são anexados), validação de
  `Content-Range`, probe de vídeo **e** áudio no MP4, offline (-1)
  distinto de 403, URL fresca só retoma do mesmo ponto com o mesmo
  tamanho (senão reinicia do zero), 1 extração por chamada do
  refresher, erro de conversão/salvamento não rebaixa tudo
  (`retryable=false`), faixa dublada evitada quando há alternativa e
  muxado aceito como último recurso para MP3.
- **Diagnóstico no app:** botões **Testar conexão** e **Último log** na
  área Baixar. O teste roda em background, passo a passo com OK/erro +
  causa, texto selecionável e botão **Copiar**: (1) resolver
  `@unionzgeekmusic`, (2) listar vídeos, (3) extrair o Geek Aleatório
  `566t18zsoC8` pelo extractor mostrando o status do PO token (sem
  expor token), (4) probe de 1 byte além de 1 MiB no áudio. O log da
  última tentativa fica salvo, sanitizado (sem tokens/cookies/query do
  googlevideo) e copiável.
- Canais salvos: remover todos **não** ressuscita a UNIONZ (primeiro uso
  ≠ lista vazia salva); adicionar/remover usa `commit()`. Instala por
  cima da 1.3.2 preservando canais, músicas, playlists e capas.

### Como testar a 1.3.3

1. Instale por cima (mesmo pacote/assinatura) e abra **Baixar**.
2. Toque em **Testar conexão** e espere os 4 passos. O esperado é
   OK nos 4 (o passo 3 mostra o status do PO token como registrado/não
   usado na 0.27.1 — isso é normal).
3. Se algo der ERRO, toque em **Copiar** e mande o texto pro Sol; o
   **Último log** guarda a última tentativa de download/canal.
4. Teste adicionar um canal seu pelo `@` e baixar 1 MP3 e 1 MP4.

### Bibliotecas embutidas e licenças (1.3.3)

- **NewPipeExtractor** v0.27.1 — GPL-3.0
  (https://github.com/TeamNewPipe/NewPipeExtractor)
- **Código de PO token + `po_token.html`** portados do app **NewPipe**
  (`org.schabi.newpipe.util.potoken`) — GPL-3.0
  (https://github.com/TeamNewPipe/NewPipe); adaptações sem
  RxJava/AndroidX/Okio documentadas nos arquivos.
- **nanojson** (TeamNewPipe) — MIT
- **jsoup** 1.24.1 — MIT
- **protobuf-javalite** 4.36.2 — BSD-3-Clause
- **Rhino** / **rhino-engine** 1.8.1 — MPL-2.0
- **jsr305** 3.0.2 — BSD-3-Clause
- **desugar_jdk_libs_nio** 2.1.5 — GPL-2.0 com Classpath Exception
- **AndroidLame** (MP3) — ver `libs/aar`

Testes JVM (sem rede): `./test/run-tests.sh`.

> Build: o extractor 0.27.1 (Java 17) usa `Stream.toList()` (Android
> API 34) em 2 lugares e o D8 quebra com NPE ao desugar isso para
> minSdk 26 (confirmado nas build-tools 35/36.1 e no R8 9.6.1). O
> `build.sh` reescreve essas chamadas para
> `collect(Collectors.toList())` num jar derivado
> (`tools/PatchToList.java` + ASM 9.7.1, BSD-3-Clause, só em tempo de
> build); o jar original em `libs/` fica intacto.

## O que mudou na 1.3.2 — motor de extração de verdade (NewPipeExtractor)

Na 1.3.1 o download caiu no bot check do YouTube (“Faça login para
confirmar que você não é um bot”, lote 0 baixados): as requisições
anônimas do nosso cliente Innertube, sem sessão, são recusadas com
`LOGIN_REQUIRED`, e a mensagem final só mostrava o último cliente.

- **Primário: NewPipeExtractor v0.26.5 embutido** — o motor mantido do
  NewPipe, que extrai streams sustentáveis sem PO token (via VISIONOS) e
  já cuida de sessão/visitorData, assinatura e parâmetro “n”. Downloader
  próprio sobre `HttpURLConnection` (UA móvel + cookie de consentimento),
  mapeamento para os formatos existentes, UA certo por stream (parâmetro
  `c=` da URL do googlevideo) e a mesma validação de canal adicionado,
  probe anti-403 e download em chunks.
- **Fallback: cliente Innertube próprio com sessão** — bootstrap de
  `visitorData` + cookies (`sw.js_data`/homepage, cache em
  SharedPreferences, renovação automática se voltar `LOGIN_REQUIRED`),
  enviados no contexto, no header `X-Goog-Visitor-Id` e no `Cookie`,
  mantendo a rotação de 6 clientes e o probe.
- **Diagnóstico agregado:** se tudo falhar, a mensagem lista o resultado
  de cada tentativa (ex.: “Extrator: bot check • VISIONOS: bot check •
  ANDROID_MUSIC: 403 • TVHTML5: sem formatos…”) e o resumo do lote mostra
  a causa do primeiro erro, em vez de só o último.
- Build: jars em `libs/` (baixados pelo `build.sh` se faltarem), core
  library desugaring (`desugar_jdk_libs_nio` 2.1.5) e d8 das build-tools
  35 (o d8 da 34 quebra com NPE no Rhino 1.8.1). O APK ficou maior
  (~4 MB) por embutir o extractor e suas dependências.
- Instala por cima da 1.3.1 preservando canais, músicas e playlists.

### Bibliotecas embutidas e licenças

- **NewPipeExtractor** v0.26.5 — GPL-3.0
  (https://github.com/TeamNewPipe/NewPipeExtractor)
- **nanojson** (TeamNewPipe) — MIT
- **jsoup** 1.22.2 — MIT
- **protobuf-javalite** 4.35.1 — BSD-3-Clause
- **Rhino** / **rhino-engine** 1.8.1 — MPL-2.0
- **jsr305** 3.0.2 — BSD-3-Clause
- **desugar_jdk_libs_nio** 2.1.5 — GPL-2.0 com Classpath Exception
- **AndroidLame** (MP3) — ver `libs/aar`

## O que mudou na 1.3.1 — correção do erro 403 no download

Na 1.3.0 todo download (MP3 e MP4) falhava com “O servidor recusou o
download (erro 403)”: os clientes ANDROID/IOS usados exigem PO token e o
YouTube só servia o primeiro trecho (~1 MiB) antes de recusar.

- **Rotação de clientes**, nesta ordem: **VISIONOS** (sem PO token; é o
  caminho atual do yt-dlp/NewPipe), ANDROID_MUSIC, TVHTML5, ANDROID_VR,
  IOS e ANDROID (versões atualizadas).
- **Probe anti-403:** antes de baixar, o app testa 1 byte além de 1 MiB;
  se o servidor recusar, troca de cliente sem baixar nada.
- Se uma URL for recusada no meio, o download retoma do mesmo ponto
  buscando o mesmo formato nos clientes seguintes da rotação.
- A mensagem de erro final agora diz o código HTTP e os clientes
  tentados, para o print mostrar onde parou.
- Instala por cima da 1.3.0 preservando canais, músicas e playlists.

## O que mudou na 1.3.0 — player + baixador num app só

O UNIONZ Baixador foi fundido ao Sol Player. Um app só: ouvir e baixar.

- Botão **⬇ Baixar** na tela principal abre a área de download; ao voltar,
  a biblioteca recarrega e os MP3 novos já aparecem no player.
- **Vários canais, sem fricção:** a UNIONZ GEEK já vem adicionada. Para
  adicionar outro canal seu, toque em **+ Canal**, cole o `@`, o link do
  canal ou o link de um vídeo, e confirme **“Este canal é meu — adicionar”**.
  Sem código na descrição, sem print, sem espera. Segure um canal na lista
  para removê-lo. Só baixa vídeos dos canais adicionados (sem busca geral).
- **Colar link:** se o vídeo for de um canal ainda não adicionado, o app
  oferece adicionar aquele canal na hora e continua o download.
- **Download em lote:** toque em **Selecionar** (ou segure um vídeo),
  marque vários, **Selecionar todos** se quiser, e baixe **MP3s** ou
  **MP4s** em fila, com progresso geral, cancelamento, pulando os já
  baixados e resumo no final.
- MP3 256 kbps com capa ID3 vai para **Música/<Nome do Canal>** (artista e
  álbum = nome do canal); MP4 720p vai para **Filmes/<Nome do Canal>**.
- Instala **por cima do Sol Player atual** (mesmo pacote e assinatura),
  preservando músicas, favoritas, playlists e recentes. Depois de
  instalar, o app antigo **UNIONZ Baixador** pode ser desinstalado.

## O que mudou na 1.2.1

- **Correção das capas:** removido o `android:tint` dos ImageView de capa (ele pintava o bitmap de cinza e `clearColorFilter()` não limpa `imageTintList`), restaurada como primeira fonte a URI `content://media/external/audio/albumart/<albumId>` da v1.0, capa embutida tentando Uri e path sempre, e `LruCache.sizeOf()` corrigido. As capas voltaram a aparecer na lista, no player e na notificação.

## O que mudou na 1.2.0

### Capas corrigidas de verdade
O problema era o método antigo: ele só lia `content://media/external/audio/albumart`,
que é deprecated desde o Android 10 e falha na maioria dos aparelhos — por isso
algumas músicas com capa não mostravam nada. Além disso a capa era carregada
sincronamente dentro da lista, travando a rolagem.

Agora o `AlbumArtLoader` tenta, nesta ordem, até achar uma capa:
1. **Capa do sistema** — `MediaStore.loadThumbnail` (Android 10+).
2. **Capa embutida no arquivo MP3** — lida com `MediaMetadataRetriever`.
3. **Arquivo de capa na pasta da música** — `cover.jpg`, `cover.jpeg`,
   `folder.jpg`, `album.jpg`, `cover.png` ou `folder.png`.

O carregamento é assíncrono (nunca trava a lista) e com cache em memória
(~1/8 da memória do app), com proteção contra reciclagem de view (a capa
só é aplicada se a linha ainda for da mesma música). A capa aparece na
lista, no mini player, na tela do player em tamanho grande, na capa do
álbum na aba Álbuns e na notificação.

> Músicas sem capa embutida e sem arquivo `cover.jpg` na pasta continuam
> sem capa (mostram o ícone de nota musical). Para resolver, embuta a
> capa no MP3 (em apps como o próprio Musicolet, Mp3tag no PC etc.) ou
> coloque um arquivo `cover.jpg` na pasta da música.

### Novidades
- **Favoritas:** coração na tela do player; nova aba **Favoritas**. Também
  dá para favoritar segurando uma música na lista.
- **Recentes:** nova aba **Recentes** com as últimas 20 músicas tocadas,
  da mais recente para a mais antiga.
- **Timer de sono:** botão de relógio na tela do player — 15 / 30 / 45 /
  60 min ou desligado. Ao expirar, a música para sozinha.
- **Ordenação:** botão de ordenar no topo da tela principal — Título A–Z,
  Artista A–Z, Duração (maior/menor) e Mais recentes.
- **Velocidade:** botão `1x` na tela do player alterna 0.75x / 1x / 1.25x /
  1.5x / 2x.

## O que mudou na 1.1.0 (redesign)

Visual refeito do zero, estilo Spotify / Lark moderno:

- Paleta sóbria: fundo `#0E0E12`, superfícies `#17171D` / `#1E1E26`,
  texto `#F5F5F7` / `#9C9CA6`, acento âmbar suave `#FFC24B` (o sol).
- Busca em pílula arredondada, abas em chips (selecionada: âmbar com
  texto preto; demais: superfície escura com texto cinza claro).
- Lista com capas de 52dp e cantos arredondados, sem divisórias grossas.
- Mini player flutuante arredondado, com botão play circular âmbar.
- Tela do player com capa grande de 300dp, SeekBar customizada
  (trilho fino cinza, progresso âmbar) e controles redesenhados.
- Ícones próprios em vetor (play, pause, avançar, voltar, shuffle,
  repeat, busca, nota musical etc.) — nenhum ícone padrão do Android.
- Novo ícone do app: sol âmbar minimalista sobre fundo escuro.
- Empty state com ícone de nota musical, sem cara de erro.

## Atualização dentro do app (novo na 1.1.0)

A partir desta versão você **não precisa mais baixar o APK manualmente
a cada atualização**:

- Ao abrir o app, ele verifica silenciosamente se há versão nova
  (só se houver internet; sem rede ou com o servidor fora, nada
  acontece e o app abre normalmente, sem erro).
- Se houver versão nova, aparece um diálogo "Nova versão 1.x
  disponível" com as novidades e os botões **Atualizar agora** / **Depois**.
- "Atualizar agora" baixa o APK com o DownloadManager para
  `Downloads/SolPlayer/` e abre o instalador do sistema sozinho.
- Também dá para verificar manualmente: toque no botão de atualizar
  (ícone de seta circular) no topo da tela principal. Se já estiver
  na versão mais recente, aparece "Você já está na versão mais
  recente".

> ⚠️ **Esta v1.2.0 ainda precisa ser instalada manualmente**, porque a
> URL de atualização (`UPDATE_JSON_URL` em `UpdateChecker.kt`) continua
> como placeholder (`example.com`, que não existe). Quando o Sol publicar
> o `version.json` + APK num endereço real e trocar a constante, as
> próximas versões chegam dentro do app, como na 1.1.0.

### Como publicar uma nova versão (para o Sol)

1. Suba o novo APK e um `version.json` para um endereço público
   (ex.: hospedagem estática) com este formato:
   ```json
   {"versionCode": 3, "versionName": "1.2.0", "apkUrl": "https://SEU-SERVIDOR/sol-player/app-debug.apk", "notes": "O que mudou..."}
   ```
2. Troque a constante `UPDATE_JSON_URL` em
   `app/src/main/java/com/sol/player/UpdateChecker.kt` para a URL real
   do `version.json` e gere um novo build. O `version.json` deste
   repositório (`~/workspace/sol-player/version.json`) é o modelo,
   hoje com URL de exemplo (`example.com`) que **não existe** — enquanto
   ela não for trocada, a verificação falha silenciosamente e o app
   segue normal.
3. O app compara o `versionCode` do JSON com o instalado e só avisa
   quando o do servidor for maior.

Detalhe técnico: sem AndroidX não existe `FileProvider` no framework
puro, então a instalação usa a URI de conteúdo do próprio
DownloadManager (`getUriForDownloadedFile`), que o instalador do
sistema consegue ler. Se o download falhar, o app abre o navegador
no link do APK como fallback.

## Permissões novas e por quê

- `INTERNET` e `ACCESS_NETWORK_STATE`: **só** para verificar e baixar
  atualizações. A música continua 100% offline — nenhum áudio, capa
  ou dado sai do celular.
- `REQUEST_INSTALL_PACKAGES`: permite que o app abra o instalador do
  sistema quando há atualização baixada (o Android ainda pede sua
  confirmação para instalar).

## Como instalar no celular (esta v1.2.0)

1. Copie primeiro suas músicas (MP3 etc.) para o celular, por exemplo
   na pasta **Música** — o app só toca arquivos que já estão no aparelho.
2. Baixe o arquivo **`app-debug.apk`** (nesta mesma pasta) para o celular.
3. Abra o APK no celular e toque em **Instalar**. Se o Android perguntar,
   permita **"Instalar apps desconhecidos"** para o app que está abrindo
   o arquivo (Chrome, gerenciador de arquivos etc.).
4. Abra o **Sol Player** e toque em **Permitir** quando ele pedir acesso
   a **"Música e áudio"** (e a notificações, para os controles na
   barra de notificações).
5. Pronto. Depois da instalação **não precisa de internet** para ouvir
   música — só para receber atualizações.

> Este é um APK de depuração (`debug`), assinado com chave de depuração.
> Serve para uso pessoal; para publicar na Play Store seria preciso
> assinar com uma chave de release.

## O que foi validado aqui

- `aapt2 dump badging`: pacote `com.sol.player`, versionCode 3,
  versionName 1.2.0, sdkVersion 26, targetSdkVersion 34, atividade
  inicial `com.sol.player.MainActivity`.
- `apksigner verify`: assinatura v2/v3 válida.
- `dexdump`: `AlbumArtLoader`, `FavoritesStore`, `RecentStore`,
  `MainActivity$Sort`, `PlayerManager$setSleepTimer$runnable` e as demais
  classes estão no `classes.dex`.
- Tamanho do APK: ~744 KB.

Não foi possível testar o app num celular físico ou emulador neste
ambiente (só a compilação e a validação estrutural do APK). O fluxo
de atualização (diálogo → DownloadManager → instalador) foi
implementado com as APIs do framework, mas **não foi testado num
celular real** — vale confirmar na primeira atualização publicada.

## Como reconstruir (para desenvolvedores)

O Gradle **não funciona neste ambiente**: o sandbox bloqueia conexões
TCP de processos Java e o daemon do Gradle se comunica por TCP em
127.0.0.1. Por isso o build é manual, com ferramentas locais:

```bash
./build.sh
```

O script usa `aapt2` (recursos + link), `kotlinc` (compilação Kotlin),
`d8` (dex), `zipalign` e `apksigner`. Pré-requisitos:

- OpenJDK 17 (`/usr/lib/jvm/java-17-openjdk-amd64`) — instalado via
  apt; se sumir após troca de VM, reinstale com
  `apt-get install -y openjdk-17-jdk-headless`
- Android SDK em `~/Android/sdk` (platforms;android-34,
  build-tools;34.0.0, platform-tools, cmdline-tools)
- Kotlin 1.9.22 em `~/kotlinc`

Os arquivos do projeto Gradle (`build.gradle`, `settings.gradle`,
`gradle.properties`) estão mantidos como referência — num ambiente
normal com Gradle funcionando, `./gradlew assembleDebug` deve compilar
o mesmo código (o app não tem dependências externas, só framework
Android + Kotlin stdlib).

## Estrutura do projeto

```
app/src/main/
  AndroidManifest.xml
  java/com/sol/player/
    MainActivity.kt        tela principal, abas, busca, mini player, update
    PlayerActivity.kt      tela de reprodução completa
    PlayerManager.kt       MediaPlayer, fila, shuffle, repeat
    MusicRepository.kt     leitura de áudios via MediaStore (inclui DATE_ADDED)
    AlbumArtLoader.kt      capas: thumbnail, embutida no MP3, cover.jpg — async + cache
    FavoritesStore.kt      favoritas locais (SharedPreferences)
    RecentStore.kt         últimas 20 tocadas (SharedPreferences)
    MusicService.kt        Foreground Service (reprodução em 2º plano)
    NotificationHelper.kt  notificação com controles
    PlayerActionReceiver.kt ações da notificação
    PlaylistStore.kt       playlists salvas localmente
    UpdateChecker.kt       verificação/download/instalação de updates
    Song.kt / SongAdapter.kt / GroupAdapter.kt
  res/  layouts, cores, tema escuro, strings, ícones próprios
build.sh                   build manual (aapt2 + kotlinc + d8)
version.json               modelo do version.json de atualização (v1.2.0)
app-debug.apk              APK instalável gerado (v1.2.0)
```
