package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * 1.11.1: design das Configurações + ajuda contextual ("?").
 *
 * O catálogo de ajudas é dado puro (testável na JVM): cada opção
 * técnica tem título e explicação curta em português simples, com
 * efeito colateral e limite conhecido quando existe. O botão "?"
 * é um componente reutilizável com alvo de toque de 48dp que nunca
 * aciona a opção ao lado — tocar nele só abre a explicação.
 */
data class HelpEntry(val key: String, val title: String, val body: String)

object HelpCatalog {

    val entries: List<HelpEntry> = listOf(
        HelpEntry(
            "aparencia", "Personalização geral",
            "Muda a cara do app inteiro num lugar só: cor do " +
                "aplicativo (vermelho com fundo preto é o padrão; " +
                "vinho, âmbar, magenta e multicolorido são só " +
                "opções), fundo, cartões, " +
                "densidade, " +
                "tamanho da letra, visual do player e aparência da " +
                "área Baixar. Não muda suas músicas nem os " +
                "downloads. Para guardar um visual e voltar a ele " +
                "depois, salve em Temas, no menu da engrenagem no topo."
        ),
        HelpEntry(
            "temas_app", "Temas do aplicativo",
            "No menu em tela inteira (engrenagem no canto " +
                "superior direito), Temas é uma área própria. " +
                "Um tema muda o aplicativo inteiro de uma vez: " +
                "biblioteca, player e área Baixar. Na galeria, cada " +
                "tema mostra uma prévia de como fica antes de " +
                "aplicar. \"Salvar meu tema\" guarda seu visual " +
                "atual com o nome que você escolher; depois dá " +
                "para aplicar, atualizar com o visual atual, " +
                "renomear, duplicar ou excluir. Temas guarda só " +
                "as personalizações que você salvou. " +
                "Aplicar tema não apaga música, canal nem download, " +
                "e dá para voltar ao visual anterior na galeria."
        ),
        HelpEntry(
            "tamanho_letra", "Tamanho da letra",
            "Aumenta ou diminui a letra só dentro do Guren Player, por " +
                "cima do tamanho de fonte do celular. Se algum texto " +
                "ficar apertado, diminua aqui sem mexer no sistema."
        ),
        HelpEntry(
            "contornos", "Contornos coloridos",
            "Liga a linha na cor do tema ao redor dos cartões, " +
                "da busca, da barra de navegação do topo e do " +
                "mini player. Desligado, " +
                "o visual fica limpo, só com a cor onde ela " +
                "significa alguma coisa. A escolha entra nos " +
                "temas que você salvar."
        ),
        HelpEntry(
            "fundo_foto", "Fundo com sua foto",
            "Escolha uma foto da galeria e ela vira o fundo do " +
                "aplicativo inteiro: biblioteca, Baixar, player, " +
                "menu e configurações. A foto é copiada " +
                "para dentro do Guren Player (reduzida para a tela), " +
                "então continua valendo mesmo se você apagar a " +
                "original da galeria. A opacidade deixa a foto " +
                "mais forte ou mais apagada atrás das músicas, " +
                "com prévia ao vivo; um véu da cor do fundo " +
                "mantém os textos legíveis. Remover volta ao " +
                "fundo normal do tema. A foto entra nos temas que " +
                "você salvar e no backup."
        ),
        HelpEntry(
            "holofote", "Holofote",
            "Com o holofote ligado, a foto de fundo fica " +
                "concentrada atrás da área central da tela e as " +
                "bordas escurecem com uma vinheta suave, como um " +
                "foco de luz atrás da lista. Desligado, a foto " +
                "cobre a tela toda por igual. A opacidade continua " +
                "valendo nos dois jeitos."
        ),
        HelpEntry(
            "visual_batida", "Visual que reage à batida",
            "Um visual no player (e discreto no mini player) que " +
                "se mexe com a energia real da música tocando, " +
                "em cinco estilos: Barras, Onda, Pontos que " +
                "pulsam, Anel e Brilho atrás da capa. A energia é " +
                "medida do próprio arquivo — sem microfone e sem " +
                "nenhuma permissão nova. Na primeira vez que uma " +
                "música toca, a análise leva alguns segundos e " +
                "fica guardada; pausar para o visual junto. Se o " +
                "interruptor de Animações estiver desligado, o " +
                "visual também fica parado."
        ),
        HelpEntry(
            "animacoes", "Animações",
            "Liga os movimentos suaves da interface. Desligar deixa o " +
                "app mais direto e pode ajudar em celular mais fraco; " +
                "não muda som nem download."
        ),
        HelpEntry(
            "crossfade", "Crossfade",
            "Mistura o fim de uma música com o começo da próxima " +
                "durante os segundos escolhidos, sem aquele corte seco " +
                "entre elas. Desligado, a próxima só começa quando a " +
                "atual termina. Com repetir uma música, vale a " +
                "repetição normal."
        ),
        HelpEntry(
            "volume_nivelado", "Volume nivelado",
            "Analisa cada música e ajusta o volume para uma não tocar " +
                "baixinho e a próxima estourar no fone. A análise fica " +
                "guardada no aparelho; na primeira vez que uma música " +
                "toca, o ajuste pode levar alguns segundos para entrar."
        ),
        HelpEntry(
            "pular_silencio", "Pular silêncio",
            "Pula o silêncio do começo e do fim da música, quando a " +
                "análise encontra esse trecho vazio. Se a música " +
                "começa baixinho de propósito, um pedaço pode ser " +
                "cortado — nesse caso, desligue."
        ),
        HelpEntry(
            "equalizador", "Equalizador",
            "Ajusta graves, médios e agudos: escolha um perfil " +
                "pronto (Normal, Rock, Pop, Jazz, Clássico, " +
                "Dance...) ou arraste as bandas na tela — arrastar " +
                "vira o ajuste Personalizado e fica salvo. O " +
                "interruptor liga e desliga sem apagar seu ajuste. " +
                "Vale para músicas baixadas e para ouvir do " +
                "YouTube, sem alterar o arquivo. Normal é o som " +
                "sem mudança."
        ),
        HelpEntry(
            "velocidade", "Velocidade",
            "Toca a música mais rápido ou mais devagar " +
                "(0.75x até 2x) sem mudar o tom da voz. Vale na " +
                "hora e continua nas próximas músicas até você " +
                "voltar para 1x. Trocar com a música pausada não " +
                "faz ela começar a tocar sozinha."
        ),
        HelpEntry(
            "timer_sono", "Timer de sono",
            "Para a reprodução sozinho depois dos minutos escolhidos, " +
                "para você dormir ouvindo sem o app tocar a noite " +
                "toda. Ele não desliga o celular nem apaga nada; ao " +
                "abrir o app de novo, nada toca sozinho."
        ),
        HelpEntry(
            "avisos_videos_novos", "Avisar vídeos novos",
            "De tempos em tempos o app confere seus canais e avisa " +
                "quando sai vídeo novo, com o aviso guardado na central (menu da engrenagem). " +
                "Isso usa internet na conferência. Desligar para os " +
                "avisos e também o download automático dos canais."
        ),
        HelpEntry(
            "aviso_download", "Avisar download concluído",
            "Quando um download termina ou falha, chega a notificação " +
                "do celular com o nome da música, e o registro fica " +
                "guardado na central dentro do app. Desligar aqui não " +
                "para download nenhum, só o aviso."
        ),
        HelpEntry(
            "aviso_topo_central", "Central de notificações",
            "A central fica no menu da engrenagem no topo: guarda downloads concluídos, " +
                "falhas e vídeos novos para você olhar depois, mesmo " +
                "se dispensar a notificação do celular. Quando um " +
                "download termina, chega só a notificação do celular " +
                "com o nome da música — sem aviso duplicado no topo " +
                "do aplicativo."
        ),
        HelpEntry(
            "qualidade_audio", "Qualidade do áudio",
            "Vale para os próximos downloads de áudio. MP3 alta " +
                "(320 kbps) é a melhor qualidade e o maior arquivo; " +
                "média (192) equilibra; leve (128) ocupa menos espaço. " +
                "Original baixa o áudio como o YouTube entrega " +
                "(M4A/Opus), sem converter: costuma ser mais rápido, " +
                "mas alguns aparelhos podem não mostrar a capa do " +
                "Opus na biblioteca."
        ),
        HelpEntry(
            "qualidade_video", "Qualidade do vídeo",
            "Vale para os próximos downloads de vídeo. 720p é o " +
                "padrão. 1080p só sai em 1080p quando o vídeo tem esse " +
                "formato compatível; se não tiver, o app baixa a maior " +
                "qualidade disponível abaixo disso e registra a real. " +
                "Qualidade maior = arquivo bem maior."
        ),
        HelpEntry(
            "wifi", "Baixar só no Wi-Fi",
            "Com isso ligado, nenhum download usa os dados móveis: a " +
                "fila fica guardada e baixa quando o Wi-Fi voltar e " +
                "você abrir o app ou enfileirar de novo. Bom para não " +
                "gastar o pacote de dados sem perceber."
        ),
        HelpEntry(
            "atualizacao_automatica", UpdateTexts.AUTO_TITLE,
            UpdateTexts.AUTO_HELP + "\n\n" +
                UpdateTexts.PLAY_PROTECT_TITLE + ": " +
                UpdateTexts.PLAY_PROTECT_BODY
        ),
        HelpEntry(
            "regras_canal", "Regras do canal",
            "Valem para Baixar novos, lote e download automático " +
                "daquele canal: formato preferido, duração máxima e " +
                "palavras para ignorar no título. Baixar um vídeo " +
                "sozinho, tocando nele, continua sempre liberado — a " +
                "regra nunca bloqueia sua escolha manual."
        ),
        HelpEntry(
            "ignorar_shorts", "Ignorar Shorts",
            "Shorts ficam fora do Baixar novos, do lote e do " +
                "automático, com selo SHORT na lista. O app reconhece " +
                "Short pela marca do YouTube ou por duração de até 60 " +
                "segundos, então um vídeo curto que não é Short pode " +
                "ser pulado no automático — mas continua baixável " +
                "tocando nele."
        ),
        HelpEntry(
            "download_automatico", "Download automático",
            "Vídeo novo daquele canal baixa sozinho quando o app " +
                "conferir e estiver no Wi-Fi, respeitando as regras " +
                "do canal (Shorts, duração e palavras ignoradas). " +
                "Depende de \"Avisar vídeos novos\" estar ligado. Se o " +
                "app for forçado a parar, ele só retoma ao abrir de novo."
        ),
        HelpEntry(
            "painel_canais", "Painel dos canais",
            "Resumo de cada canal: vídeos novos, quantos já baixou, " +
                "espaço ocupado e última música ouvida, com o " +
                "interruptor do download automático. Abrir o painel " +
                "não baixa nada nem usa internet."
        ),
        HelpEntry(
            "testar_conexao", "Testar conexão",
            "Confere se o app consegue falar com o YouTube agora, " +
                "para separar problema de internet de problema do " +
                "canal. Não baixa música nenhuma."
        ),
        HelpEntry(
            "ultimo_log", "Último log",
            "Mostra o registro técnico da última tentativa de " +
                "download ou de abrir canal. Serve para diagnosticar " +
                "erro (por exemplo, bloqueio temporário do YouTube) " +
                "quando algo falha."
        ),
        HelpEntry(
            "letra_automatica", "Buscar letra automaticamente",
            "Com isso ligado, a letra vem junto no download e " +
                "também é procurada ao abrir a letra de uma música " +
                "sem letra. O app envia título, artista/canal e " +
                "duração ao LRCLIB (lrclib.net) e, se não houver " +
                "letra sincronizada lá, usa a legenda do próprio " +
                "vídeo quando ela existe. A letra encontrada fica " +
                "guardada para usar offline. Desligado, a letra " +
                "só vem do aparelho, do arquivo ou colada por você. " +
                "Se não encontrar, o app avisa e não inventa letra."
        ),
        HelpEntry(
            "armazenamento", "Armazenamento",
            "Mostra quanto espaço suas músicas e vídeos ocupam, por " +
                "canal/pasta, e os maiores arquivos. Apagar aqui " +
                "apaga o arquivo do celular, sempre com confirmação. " +
                "Em vídeo, dá para extrair o MP3 antes de apagar o " +
                "MP4. Vídeo baixado por outro app pode não aparecer " +
                "sem a permissão de vídeo."
        ),
        HelpEntry(
            "duplicadas", "Duplicadas",
            "Procura músicas repetidas pelo nome e duração (e, no " +
                "armazenamento, arquivos idênticos por conteúdo). " +
                "Você escolhe as cópias e confirma antes: apagar " +
                "remove o arquivo do celular, e sempre sobra pelo " +
                "menos uma cópia."
        ),
        HelpEntry(
            "faxina", "Faxina da biblioteca",
            "Procura músicas sem capa, títulos bagunçados e arquivos " +
                "curtinhos, e propõe o que arrumar para você aprovar. " +
                "Nada muda sem sua confirmação."
        ),
        HelpEntry(
            "ordenar", "Ordenar músicas",
            "Define a ordem da biblioteca: título, artista, álbum, " +
                "duração ou mais recentes. O botão \"Novas primeiro\" " +
                "da tela inicial é um atalho para as baixadas recentes " +
                "ficarem no topo."
        ),
        HelpEntry(
            "playlists_inteligentes", "Regra ou coleção?",
            "Regra monta a lista sozinha pelos critérios que você " +
                "define (canal/artista, favoritas, vezes ouvidas, " +
                "baixadas nos últimos dias, duração máxima) e atualiza " +
                "quando a biblioteca muda. Coleção junta por tema " +
                "(palavras-chave no título/canal) mais o que você " +
                "adiciona na mão. Campo vazio = qualquer valor. " +
                "Excluir regra ou coleção não apaga música nenhuma."
        ),
        HelpEntry(
            "colecoes", "Coleções por tema",
            "Coleção junta músicas por tema (um anime, um jogo) de " +
                "canais diferentes: entram sozinhas as que casam com " +
                "as palavras-chave no título, artista, canal ou " +
                "pasta, mais as que você adiciona na mão segurando " +
                "nelas. Remover uma música na mão prevalece sobre a " +
                "palavra-chave. Diferente da playlist, que só tem o " +
                "que você colocou. Excluir a coleção não apaga músicas."
        ),
        HelpEntry(
            "backup", "Backup: exportar e importar",
            "Exportar guarda canais, playlists, favoritas, coleções, " +
                "regras e ajustes num arquivo — as músicas em si não " +
                "vão no backup. Importar mistura o arquivo com o que " +
                "já existe, sem apagar o atual. Em outro celular, " +
                "playlists e favoritas encaixam pelo nome e artista " +
                "da música, mesmo em outro celular; as que ainda " +
                "não estiverem no aparelho entram sozinhas quando " +
                "você baixar."
        ),
        HelpEntry(
            "filtro_download", "Filtro da lista de download",
            "Mostra só uma parte dos vídeos do canal: Novos são os " +
                "que saíram desde a sua última visita e ainda não " +
                "foram baixados; Não baixados esconde o que você já " +
                "tem em MP3 (inclusive a mesma música de outro " +
                "canal, do selo Já tem), para achar o que falta; " +
                "Baixados mostra só o que já está no celular. " +
                "Sem Shorts esconde os vídeos curtos da lista " +
                "(vem ligado; toque para mostrar de novo) e vale " +
                "também na busca no YouTube. Filtrar não baixa " +
                "nem apaga nada, e a escolha fica guardada para a " +
                "próxima vez que você abrir a tela."
        ),
        HelpEntry(
            "ordenacao_download", "Ordenar a lista de download",
            "Recentes deixa os vídeos mais novos no topo, como no " +
                "canal. Mais vistos coloca na frente os vídeos com " +
                "mais visualizações, bom para achar os sucessos do " +
                "canal e baixar primeiro. Vídeo sem número de " +
                "visualizações conhecido vai para o fim da lista. " +
                "Ordenar não baixa nem apaga nada."
        ),
        HelpEntry(
            "busca_youtube", "Buscar no YouTube",
            "Pesquisa no YouTube inteiro, com preferência por " +
                "músicas: primeiro vêm os resultados de música " +
                "(YouTube Music, áudio/clipe oficial), depois os " +
                "outros vídeos relacionados. Dá para ouvir a prévia " +
                "e baixar MP3/MP4 direto do resultado, sem adicionar " +
                "o canal à sua lista — o arquivo vai para a pasta do " +
                "canal dono. Role até o fim para carregar mais. " +
                "O botão Sem Shorts esconde os vídeos curtos dos " +
                "resultados. O histórico só guarda o termo quando " +
                "você aperta procurar no teclado; segure um termo " +
                "do histórico para excluir. Use para conteúdo seu " +
                "ou autorizado."
        ),
        HelpEntry(
            "fila_downloads", "Fila de downloads",
            "Mostra o que está baixando agora (com a porcentagem), " +
                "o que está esperando e o que falhou. Dá para " +
                "pausar a fila (o download atual para e continua " +
                "de onde parou ao retomar), cancelar um item, " +
                "mandar um item para a frente e tentar de novo o " +
                "que falhou. A fila fica guardada se você fechar " +
                "o app."
        ),
        HelpEntry(
            "tema_baixar", "Aparência do Baixar",
            "Fica na engrenagem da tela Baixar, em \"Aparência " +
                "do Baixar\". Você monta o visual da área de " +
                "downloads do seu jeito: layout, miniatura, " +
                "cartão, espaçamento, botões e o que aparece em " +
                "cada vídeo, com prévia fixa no topo. A cor do " +
                "aplicativo fica na Personalização geral (engrenagem " +
                "→ Personalização geral) e vale também para o " +
                "Baixar. Para guardar " +
                "um visual inteiro e voltar a ele depois, salve em " +
                "Temas. Nenhuma função some " +
                "em nenhuma combinação: Ouvir, MP3 e MP4 " +
                "continuam alcançáveis."
        ),
        HelpEntry(
            "baixar_layout", "Layout da lista",
            "Lista limpa mostra os vídeos um embaixo do outro, com " +
                "a miniatura ao lado do título. Cards grandes põem " +
                "a miniatura larga no topo de cada card. Grade de " +
                "capas mostra dois vídeos por linha. É só o visual: " +
                "busca, filtros e downloads funcionam igual nos três."
        ),
        HelpEntry(
            "baixar_cartao", "Estilo do cartão",
            "Como cada vídeo é emoldurado: sem cartão é a lista " +
                "limpa, só com a miniatura e os textos; sólido é o " +
                "cartão cheio; discreto é quase transparente, " +
                "deixando o fundo aparecer; " +
                "vidro é translúcido com brilho da cor de destaque. " +
                "\"Seguir o aplicativo\" usa o estilo de cartões " +
                "da Aparência principal."
        ),
        HelpEntry(
            "baixar_densidade", "Densidade e espaçamento",
            "Compacta aperta os vídeos para caber mais na tela; " +
                "espaçosa dá mais respiro entre eles. Não muda o " +
                "tamanho da letra, que continua o do aplicativo."
        ),
        HelpEntry(
            "baixar_botoes", "Botões de ação",
            "Separados mostram Ouvir, MP3 e MP4 no próprio card. " +
                "O botão redondo deixa o card limpo: tocar nele " +
                "abre a escolha com Ouvir, MP3 e MP4. Enxuto usa " +
                "botões curtos (▶, MP3, MP4) ocupando menos altura. " +
                "Nas três opções, ouvir e baixar os dois formatos " +
                "continuam a um ou dois toques."
        ),
        HelpEntry(
            "baixar_mostrar", "O que aparece",
            "Liga e desliga as informações de cada vídeo: " +
                "visualizações e data, duração sobre a miniatura e " +
                "selos (NOVO, SHORT, ✓ MP3/MP4 e Já tem), além do " +
                "canal em destaque, do título grande e da seta de " +
                "voltar. Esconder selo não apaga nada: o que já foi " +
                "baixado continua baixado, e o filtro Não baixados " +
                "continua sabendo."
        ),
        HelpEntry(
            "baixar_canais", "Canais no topo",
            "Como seus canais aparecem para trocar de canal: " +
                "pílulas com avatar e nome, avatares grandes com o " +
                "nome embaixo, ou só o nome, sem avatar. Segurar " +
                "um canal continua abrindo as opções dele."
        ),
        HelpEntry(
            "baixar_cor", "Cor só da área Baixar",
            "Por padrão a área Baixar segue a cor de destaque e o " +
                "fundo do aplicativo. Se quiser, escolha uma cor e " +
                "um fundo só para ela (inclusive o fundo claro, " +
                "com texto escuro) — o resto do app não muda. " +
                "Para mudar a cor do app inteiro, use um tema ou a " +
                "Aparência principal. Voltar para \"Seguir o " +
                "aplicativo\" desfaz."
        ),
        HelpEntry(
            "backup_automatico", "Backup automático",
            "Toda semana o app guarda canais, playlists, favoritas e " +
                "ajustes na pasta que você escolher. Ficam no máximo " +
                "2 arquivos (atual e anterior), para a pasta não " +
                "encher de backup velho. As músicas não vão no backup."
        )
    )

    private val byKey: Map<String, HelpEntry> =
        entries.associateBy { it.key }

    fun get(key: String): HelpEntry? = byKey[key]
}

/** Botão "?" reutilizável + diálogo de explicação. */
object HelpUi {

    fun show(activity: Activity, key: String) {
        val entry = HelpCatalog.get(key) ?: return
        LarkSheet.show(activity, entry.title) { sheet ->
            sheet.content.addView(
                SolTheme.body(activity, entry.body, 15.5f).apply {
                    setLineSpacing(0f, 1.4f)
                    setPadding(
                        SolTheme.dp(activity, 4),
                        SolTheme.dp(activity, 10),
                        SolTheme.dp(activity, 4),
                        SolTheme.dp(activity, 4)
                    )
                }
            )
            val ok = SolTheme.primaryButton(activity, "Entendi") {
                sheet.dialog.dismiss()
            }
            ok.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 54)
            ).apply { topMargin = SolTheme.dp(activity, 18) }
            sheet.content.addView(ok)
        }
    }


    /**
     * Botão "?" discreto (2.14.1, padrão Lark): círculo pequeno
     * e neutro dentro de uma área de toque confortável — antes
     * era um círculo vermelho gigante de 48dp ocupando a linha.
     * Explica sem acionar a opção.
     */
    fun button(activity: Activity, key: String): View {
        val entry = HelpCatalog.get(key)
        val wrap = android.widget.FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 40), SolTheme.dp(activity, 48)
            )
            isClickable = true
            isFocusable = true
            contentDescription = "Explicação: " +
                (entry?.title ?: "esta opção")
            setOnClickListener { show(activity, key) }
        }
        wrap.addView(android.widget.TextView(activity).apply {
            text = "?"
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(SolTheme.textSecondary)
            background = SolTheme.rounded(
                activity, SolTheme.surface2, 999, SolTheme.borderSoft
            )
            layoutParams = android.widget.FrameLayout.LayoutParams(
                SolTheme.dp(activity, 22), SolTheme.dp(activity, 22),
                Gravity.CENTER
            )
            importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        return wrap
    }

    /** Linha discreta com o "?" alinhado à direita. */
    fun headerRow(activity: Activity, parent: LinearLayout, key: String) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(button(activity, key))
        parent.addView(row)
    }

    /**
     * Escolha única em folha inferior Lark (2.13.0): linhas com
     * rádio, selecionada destacada na cor do app, "?" no topo
     * quando há ajuda. Substitui a caixinha antiga com botão
     * amarelo fora da identidade (timer, crossfade, velocidade,
     * qualidade...). Rótulos quebram de linha, sem corte.
     */
    fun choiceDialog(
        activity: Activity,
        title: String,
        helpKey: String?,
        labels: List<String>,
        checked: Int,
        onPick: (Int) -> Unit
    ) {
        LarkSheet.show(activity, title) { sheet ->
            val content = sheet.content
            if (helpKey != null) {
                headerRow(activity, content, helpKey)
            }
            val card = SettingsUi.section(activity, content, title)
            labels.forEachIndexed { index, label ->
                val selected = index == checked
                if (index > 0) {
                    card.addView(View(activity).apply {
                        setBackgroundColor(SolTheme.borderSoft)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            SolTheme.dp(activity, 1)
                        ).apply {
                            marginStart = SolTheme.dp(activity, 52)
                            marginEnd = SolTheme.dp(activity, 14)
                        }
                    })
                }
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = SolTheme.dp(activity, 56)
                    background = SolTheme.ripple(
                        SolTheme.rounded(
                            activity,
                            if (selected) {
                                SolTheme.withAlpha(SolTheme.accent, 0x2E)
                            } else {
                                android.graphics.Color.TRANSPARENT
                            },
                            14
                        )
                    )
                    setPadding(
                        SolTheme.dp(activity, 14),
                        SolTheme.dp(activity, 10),
                        SolTheme.dp(activity, 14),
                        SolTheme.dp(activity, 10)
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    contentDescription = label
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        sheet.dialog.dismiss()
                        onPick(index)
                    }
                }
                row.addView(TextView(activity).apply {
                    text = if (selected) "●" else "○"
                    textSize = 17f
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(
                        if (selected) SolTheme.accent
                        else SolTheme.textHint
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        SolTheme.dp(activity, 38),
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                })
                row.addView(
                    SolTheme.body(activity, label, 15.5f, selected),
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
                if (selected) {
                    row.addView(android.widget.ImageView(activity).apply {
                        setImageResource(R.drawable.ic_check)
                        setColorFilter(SolTheme.accent)
                        contentDescription = "Selecionado"
                        layoutParams = LinearLayout.LayoutParams(
                            SolTheme.dp(activity, 24),
                            SolTheme.dp(activity, 24)
                        )
                    })
                }
                card.addView(row)
            }
        }
    }
}

/**
 * Tela de configurações de verdade (1.11.1): tela cheia com voltar,
 * seções em cartões, título que quebra de linha e valor como texto
 * secundário abaixo — nada de rótulo cortado com "...".
 */
object SettingsUi {

    class Screen(
        val dialog: Dialog,
        val content: LinearLayout,
        val scroll: ScrollView
    )

    fun fullScreen(
        activity: Activity,
        title: String,
        subtitle: String? = null,
        trailingIconRes: Int = 0,
        titleSizeSp: Float = 22f,
        onClose: () -> Unit = {}
    ): Screen {
        val dialog = MotionDialog(
            activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen
        ).apply {
            kind = MotionDialog.Kind.SCREEN
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.screenBackground()
            setPadding(
                SolTheme.dp(activity, 20), SolTheme.dp(activity, 14),
                SolTheme.dp(activity, 20), SolTheme.dp(activity, 10)
            )
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = SolTheme.iconButton(
            activity, R.drawable.ic_back, SolTheme.textPrimary, 48, 13
        ).apply {
            contentDescription = "Voltar"
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(
            back,
            LinearLayout.LayoutParams(
                SolTheme.dp(activity, 48), SolTheme.dp(activity, 48)
            )
        )
        val titles = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(activity, 12), 0, 0, 0)
            addView(SolTheme.title(activity, title, titleSizeSp).apply {
                maxLines = 2
                ellipsize = null
            })
            if (!subtitle.isNullOrBlank()) {
                addView(SolTheme.caption(activity, subtitle, 13f).apply {
                    setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                    setLineSpacing(0f, 1.25f)
                })
            }
        }
        header.addView(
            titles,
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        if (trailingIconRes != 0) {
            // Ícone decorativo no topo (paleta na galeria de temas,
            // como na ilustração aprovada).
            val badge = FrameLayout(activity).apply {
                background = SolTheme.rounded(
                    activity, SolTheme.surface2, 999, SolTheme.borderSoft
                )
                contentDescription = title
                addView(
                    android.widget.ImageView(activity).apply {
                        setImageResource(trailingIconRes)
                        setColorFilter(SolTheme.accent)
                        setPadding(
                            SolTheme.dp(activity, 12),
                            SolTheme.dp(activity, 12),
                            SolTheme.dp(activity, 12),
                            SolTheme.dp(activity, 12)
                        )
                    },
                    FrameLayout.LayoutParams(
                        SolTheme.dp(activity, 48), SolTheme.dp(activity, 48)
                    )
                )
            }
            header.addView(
                badge,
                LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 48), SolTheme.dp(activity, 48)
                ).apply { marginStart = SolTheme.dp(activity, 8) }
            )
        }
        root.addView(header)

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, SolTheme.dp(activity, 6), 0, SolTheme.dp(activity, 24))
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        dialog.motionRoot = root
        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            setBackgroundDrawable(SolTheme.screenBackground())
            setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
        }
        dialog.setOnDismissListener { onClose() }
        dialog.show()
        return Screen(dialog, content, scroll)
    }

    /** Seção com título + cartão; devolve o cartão para adicionar linhas. */
    fun section(
        activity: Activity,
        parent: LinearLayout,
        label: String
    ): LinearLayout {
        parent.addView(SolTheme.caption(activity, label.uppercase(), 12f).apply {
            setTextColor(SolTheme.accent)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(
                SolTheme.dp(activity, 4), SolTheme.dp(activity, 22), 0,
                SolTheme.dp(activity, 8)
            )
        })
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.card(activity, 18)
            setPadding(
                SolTheme.dp(activity, 6), SolTheme.dp(activity, 6),
                SolTheme.dp(activity, 6), SolTheme.dp(activity, 6)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        parent.addView(card)
        return card
    }

    private fun dividerIfNeeded(activity: Activity, parent: LinearLayout) {
        if (parent.childCount == 0) return
        parent.addView(View(activity).apply {
            setBackgroundColor(SolTheme.borderSoft)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 1)
            ).apply {
                marginStart = SolTheme.dp(activity, 14)
                marginEnd = SolTheme.dp(activity, 14)
            }
        })
    }

    private fun texts(
        activity: Activity,
        title: String,
        value: String?
    ): LinearLayout {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        column.addView(SolTheme.body(activity, title, 15.5f).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setLineSpacing(0f, 1.2f)
        })
        if (!value.isNullOrBlank()) {
            column.addView(SolTheme.caption(activity, value, 13f).apply {
                setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                setLineSpacing(0f, 1.25f)
            })
        }
        return column
    }

    /**
     * Restaura a rolagem antes do próximo desenho (1.11.3): sem o
     * quadro intermediário no topo que o post{} deixava aparecer.
     * [anchorLabel] é o título da linha alterada (tag da linha); ela
     * volta ao mesmo deslocamento visual mesmo se alturas mudarem.
     */
    fun restoreScroll(
        screen: Screen,
        oldScrollY: Int,
        anchorLabel: String? = null,
        oldAnchorTop: Int? = null
    ) {
        if (oldScrollY <= 0 && anchorLabel == null) return
        val scroll = screen.scroll
        scroll.viewTreeObserver.addOnPreDrawListener(
            object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    scroll.viewTreeObserver.removeOnPreDrawListener(this)
                    val maxScroll = (screen.content.height - scroll.height)
                        .coerceAtLeast(0)
                    val newAnchorTop = anchorLabel?.let {
                        findRowTop(screen.content, it)
                    }
                    scroll.scrollTo(
                        0,
                        ScrollRestore.restoredScrollY(
                            oldScrollY, oldAnchorTop, newAnchorTop, maxScroll
                        )
                    )
                    return true
                }
            }
        )
    }

    /** Topo da linha com essa tag, relativo ao conteúdo rolável. */
    fun findRowTop(root: View, label: String): Int? {
        val row = findByTag(root, label) ?: return null
        var top = 0
        var view: View? = row
        while (view != null && view !== root) {
            top += view.top
            view = view.parent as? View
        }
        return if (view === root) top else null
    }

    private fun findByTag(root: View, label: String): View? {
        if (root.tag == label) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findByTag(root.getChildAt(i), label)?.let { return it }
            }
        }
        return null
    }

    /** Linha que abre algo: título, valor abaixo, "?" e seta. */
    fun row(
        activity: Activity,
        parent: LinearLayout,
        title: String,
        value: String? = null,
        helpKey: String? = null,
        action: () -> Unit
    ): View {
        dividerIfNeeded(activity, parent)
        val rowView = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(activity, 60)
            background = SolTheme.ripple(
                SolTheme.rounded(
                    activity, android.graphics.Color.TRANSPARENT, 14
                )
            )
            setPadding(
                SolTheme.dp(activity, 14), SolTheme.dp(activity, 10),
                SolTheme.dp(activity, 6), SolTheme.dp(activity, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            tag = title
            contentDescription =
                if (value.isNullOrBlank()) title else "$title: $value"
            setOnClickListener { action() }
        }
        rowView.addView(
            texts(activity, title, value),
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        if (helpKey != null) rowView.addView(HelpUi.button(activity, helpKey))
        rowView.addView(TextView(activity).apply {
            text = "›"
            textSize = 24f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(SolTheme.textHint)
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 28),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        parent.addView(rowView)
        return rowView
    }

    /** Linha com interruptor; tocar na linha alterna, "?" só explica. */
    fun switchRow(
        activity: Activity,
        parent: LinearLayout,
        title: String,
        value: String? = null,
        checked: Boolean,
        helpKey: String? = null,
        onChange: (Boolean) -> Unit
    ): View {
        dividerIfNeeded(activity, parent)
        val rowView = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(activity, 60)
            background = SolTheme.ripple(
                SolTheme.rounded(
                    activity, android.graphics.Color.TRANSPARENT, 14
                )
            )
            setPadding(
                SolTheme.dp(activity, 14), SolTheme.dp(activity, 10),
                SolTheme.dp(activity, 10), SolTheme.dp(activity, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            tag = title
        }
        rowView.addView(
            texts(activity, title, value),
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        if (helpKey != null) rowView.addView(HelpUi.button(activity, helpKey))
        val toggle = Switch(activity).apply {
            isChecked = checked
            // 2.11.0: interruptor na cor do app (Cor musical
            // incluida), nao no padrao do Android.
            thumbTintList = android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(SolTheme.accent, SolTheme.textHint)
            )
            trackTintList = android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(
                    SolTheme.withAlpha(SolTheme.accent, 0x66),
                    SolTheme.surface3
                )
            )
            contentDescription = title
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        rowView.addView(toggle)
        rowView.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        parent.addView(rowView)
        return rowView
    }
}
