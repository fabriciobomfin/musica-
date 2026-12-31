package com.sol.player

/**
 * Customização granular da área Baixar (1.16.0).
 *
 * Antes (1.15.x) a área tinha quatro temas fechados. Agora os temas
 * viram atalhos: aplicar um atalho preenche estas opções, e mexer em
 * qualquer opção depois vira "personalizado" — sem voltar sozinho
 * para um tema. Quem estava num tema abre a 1.16.0 com o mesmo
 * visual, convertido para as opções equivalentes ([presetFor]).
 *
 * Modelo puro/testável: valores desconhecidos (backup antigo,
 * preferência corrompida) caem nos padrões seguros em [normalized],
 * nunca quebram a tela. Cor de destaque e fundo seguem o aplicativo
 * por padrão ([accentCustom] 0 / [backgroundId] vazio); tamanho da
 * letra e animações continuam globais, como na Aparência principal.
 */
data class DownloadAppearance(
    /** Atalho em uso, ou [PERSONALIZADO] depois de ajustar algo. */
    val preset: String = Appearance.DOWNLOAD_CLASSIC,
    /** Estrutura da lista: lista limpa, cards grandes ou grade. */
    val layout: String = LAYOUT_LISTA,
    val thumbSize: String = THUMB_GRANDE,
    val thumbShape: String = SHAPE_RETANGULAR,
    val cardStyle: String = CARD_SEGUIR,
    val density: String = DENSITY_NORMAL,
    /** Botões de ação de cada vídeo. */
    val actions: String = ACTIONS_SEPARADOS,
    val titleLines: Int = 2,
    val showMeta: Boolean = true,
    val showDuration: Boolean = true,
    val showBadges: Boolean = true,
    val showBanner: Boolean = false,
    /** Título sobre a miniatura (cards/grade; opção do Cinema). */
    val titleOverThumb: Boolean = false,
    val showBigTitle: Boolean = false,
    val showBack: Boolean = true,
    /** Como os canais aparecem no topo. */
    val channelStyle: String = CHANNEL_PILULAS,
    /** Abas Meus canais / Buscar no YouTube. */
    val tabsStyle: String = TABS_PILULAS,
    /** Busca logo abaixo do topo (true) ou depois dos canais. */
    val searchOnTop: Boolean = false,
    /** Cor de destaque própria (ARGB); 0 = seguir o aplicativo. */
    val accentCustom: Int = 0,
    /** Fundo próprio (id de SolTheme.BACKGROUNDS); "" = seguir. */
    val backgroundId: String = ""
) {
    fun normalized(): DownloadAppearance = DownloadAppearance(
        preset = preset.takeIf { it in PRESETS } ?: PERSONALIZADO,
        layout = layout.takeIf { it in LAYOUTS } ?: LAYOUT_LISTA,
        // 2.5.3: tamanho/formato da miniatura removidos da
        // interface; valores antigos são ignorados.
        thumbSize = THUMB_GRANDE,
        thumbShape = SHAPE_RETANGULAR,
        cardStyle = cardStyle.takeIf { it in CARD_STYLES } ?: CARD_SEGUIR,
        density = density.takeIf { it in DENSITIES } ?: DENSITY_NORMAL,
        actions = actions.takeIf { it in ACTIONS } ?: ACTIONS_SEPARADOS,
        titleLines = titleLines.coerceIn(1, 3),
        showMeta = showMeta,
        showDuration = showDuration,
        showBadges = showBadges,
        showBanner = showBanner,
        titleOverThumb = titleOverThumb,
        showBigTitle = showBigTitle,
        showBack = showBack,
        channelStyle = channelStyle.takeIf { it in CHANNEL_STYLES }
            ?: CHANNEL_PILULAS,
        tabsStyle = tabsStyle.takeIf { it in TABS_STYLES } ?: TABS_PILULAS,
        searchOnTop = searchOnTop,
        accentCustom = if (accentCustom == 0) 0
            else (0xFF shl 24) or (accentCustom and 0x00FFFFFF),
        backgroundId = backgroundId.takeIf {
            it.isEmpty() || it == BACKGROUND_CLARO ||
                it == BACKGROUND_VIDRO ||
                SolTheme.BACKGROUNDS.any { bg -> bg.id == it }
        } ?: ""
    )

    val isCustom: Boolean get() = normalized().preset == PERSONALIZADO
    val isGrid: Boolean get() = layout == LAYOUT_GRADE
    val isCards: Boolean get() = layout == LAYOUT_CARDS
    val roundActions: Boolean get() = actions == ACTIONS_REDONDO
    val compactActions: Boolean get() = actions == ACTIONS_ENXUTO

    /** Rótulo curto para a linha da engrenagem e a prévia. */
    fun summaryLabel(): String {
        val a = normalized()
        return if (a.preset != PERSONALIZADO) {
            labelOf(PRESET_IDS, PRESET_LABELS, a.preset)
        } else {
            "Personalizado • " + labelOf(LAYOUTS, LAYOUT_LABELS, a.layout)
        }
    }

    /**
     * Ajuste manual de uma opção: vira personalizado. Se o ajuste
     * não muda nada, mantém o atalho (tocar na opção já em uso não
     * "descola" do tema à toa).
     */
    fun customized(change: (DownloadAppearance) -> DownloadAppearance):
        DownloadAppearance {
        val before = normalized()
        val after = change(before).normalized()
        val sameOptions = after.copy(preset = before.preset) == before
        return if (sameOptions) before
        else after.copy(preset = PERSONALIZADO)
    }

    /** Medidas da miniatura na lista real (dp). widthDp 0 = largura toda. */
    fun thumbSpec(): ThumbSpec {
        val a = normalized()
        val radius = when (a.thumbShape) {
            SHAPE_QUADRADA -> 12
            SHAPE_ARREDONDADA -> 24
            SHAPE_REDONDA -> 999
            SHAPE_POSTER -> 16
            else -> 12
        }
        val poster = a.thumbShape == SHAPE_POSTER
        val square = a.thumbShape == SHAPE_QUADRADA ||
            a.thumbShape == SHAPE_REDONDA
        return when (a.layout) {
            LAYOUT_CARDS -> ThumbSpec(
                widthDp = 0,
                heightDp = when (a.thumbSize) {
                    THUMB_PEQUENA -> when {
                        poster -> 260
                        square -> 190
                        else -> 118
                    }
                    THUMB_MEDIA -> when {
                        poster -> 320
                        square -> 250
                        else -> 168
                    }
                    THUMB_ENORME -> when {
                        poster -> 420
                        square -> 360
                        else -> 238
                    }
                    else -> when {
                        poster -> 370
                        square -> 305
                        else -> 202
                    }
                },
                radiusDp = radius
            )
            LAYOUT_GRADE -> ThumbSpec(
                widthDp = 0,
                heightDp = when (a.thumbSize) {
                    THUMB_PEQUENA -> when {
                        poster -> 168
                        square -> 118
                        else -> 104
                    }
                    THUMB_MEDIA -> when {
                        poster -> 205
                        square -> 150
                        else -> 150
                    }
                    THUMB_ENORME -> when {
                        poster -> 272
                        square -> 214
                        else -> 196
                    }
                    else -> when {
                        poster -> 238
                        square -> 182
                        else -> 172
                    }
                },
                radiusDp = radius
            )
            else -> {
                val (w, h) = when (a.thumbSize) {
                    THUMB_PEQUENA -> 98 to 56
                    THUMB_MEDIA -> 132 to 78
                    THUMB_ENORME -> 178 to 104
                    else -> 152 to 86
                }
                when {
                    poster -> {
                        val (pw, ph) = when (a.thumbSize) {
                            THUMB_PEQUENA -> 64 to 96
                            THUMB_MEDIA -> 84 to 126
                            THUMB_ENORME -> 126 to 189
                            else -> 104 to 156
                        }
                        ThumbSpec(pw, ph, radius)
                    }
                    square -> {
                        val side = when (a.thumbSize) {
                            THUMB_PEQUENA -> 62
                            THUMB_MEDIA -> 84
                            THUMB_ENORME -> 126
                            else -> 104
                        }
                        ThumbSpec(side, side, radius)
                    }
                    else -> ThumbSpec(w, h, radius)
                }
            }
        }
    }

    /** Respiro da célula (dp) conforme densidade e cartão. */
    fun cellPaddingDp(): Int {
        val base = when (density) {
            DENSITY_COMPACTA -> 6
            DENSITY_ESPACOSA -> 14
            else -> 10
        }
        return if (cardStyle == CARD_SEM) {
            (base - 4).coerceAtLeast(2)
        } else {
            base
        }
    }

    /** Espaço entre itens da lista (dp). */
    fun dividerDp(): Int = when (density) {
        DENSITY_COMPACTA -> 6
        DENSITY_ESPACOSA -> 16
        else -> 10
    }

    /** Altura dos botões de ação separados/enxutos (dp). */
    fun actionHeightDp(): Int = when {
        compactActions -> 38
        density == DENSITY_COMPACTA -> 40
        density == DENSITY_ESPACOSA -> 46
        else -> 42
    }

    data class ThumbSpec(
        val widthDp: Int,
        val heightDp: Int,
        val radiusDp: Int
    )

    companion object {
        const val PERSONALIZADO = "personalizado"

        // Atalhos além dos quatro temas da 1.15.x (pedidos na
        // 1.16.0): cada um é só uma combinação das opções acima,
        // sem layout especial — depois de aplicar, ele personaliza
        // livremente e vira Personalizado.
        const val PRESET_STREAMING = "limpo_streaming"
        const val PRESET_COMPACTO = "compacto_rapido"
        const val PRESET_FOCO_CAPA = "foco_na_capa"
        const val PRESET_CINEMA = "cinema"
        const val PRESET_EDITORIAL = "editorial"
        const val PRESET_GALERIA = "galeria_minima"
        const val PRESET_CLARO = "claro"
        const val PRESET_NEON = "neon_geek"
        const val PRESET_POSTER = "poster"
        const val PRESET_VIDRO = "vidro"

        /** Fundo claro (preset Claro, app inteiro na 2.2.0). */
        const val BACKGROUND_CLARO = "claro"

        /** Fundo gradiente colorido do preset Vidro. */
        const val BACKGROUND_VIDRO = "vidro"

        val PRESET_IDS = Appearance.DOWNLOAD_THEMES + listOf(
            PRESET_STREAMING, PRESET_COMPACTO, PRESET_FOCO_CAPA,
            PRESET_CINEMA, PRESET_EDITORIAL, PRESET_GALERIA,
            PRESET_CLARO, PRESET_NEON, PRESET_POSTER, PRESET_VIDRO
        )
        val PRESET_LABELS = Appearance.DOWNLOAD_THEME_LABELS + listOf(
            "Limpo (streaming)",
            "Compacto (baixar rápido)",
            "Foco na capa",
            "Cinema",
            "Editorial",
            "Galeria mínima",
            "Claro",
            "Neon geek",
            "Pôster",
            "Vidro"
        )
        val PRESET_DESCRIPTIONS =
            Appearance.DOWNLOAD_THEME_DESCRIPTIONS + listOf(
                "Lista limpa tipo streaming de música: capa " +
                    "quadrada média, sem cartão e botão redondo.",
                "Lista densa com miniatura pequena e botões " +
                    "diretos: muitos vídeos por tela para baixar rápido.",
                "Grade de capas quadradas grandes, título embaixo " +
                    "e botão de baixar flutuante.",
                "Grade com capa 16:9 grande, título sobre a arte " +
                    "e selos sobre a imagem.",
                "Canal em destaque e cards largos com miniatura " +
                    "enorme e Ouvir/MP3/MP4 separados.",
                "Grade só de capas com título curto, quase sem " +
                    "informação: só olhar e baixar.",
                "Fundo claro, cartões claros e texto escuro, com " +
                    "miniatura arredondada, no aplicativo inteiro.",
                "Fundo bem escuro, cartões limpos sem linha " +
                    "colorida e selos em destaque, sem excesso.",
                "Grade de capas verticais estilo pôster, título " +
                    "sobre o degradê da arte e botão de baixar.",
                "Fundo gradiente colorido suave com cartões " +
                    "translúcidos tipo vidro fosco e botão redondo."
            )
        val PRESETS = PRESET_IDS + PERSONALIZADO

        const val LAYOUT_LISTA = "lista_limpa"
        const val LAYOUT_CARDS = "cards_grandes"
        const val LAYOUT_GRADE = "grade_capas"
        val LAYOUTS = listOf(LAYOUT_LISTA, LAYOUT_CARDS, LAYOUT_GRADE)
        val LAYOUT_LABELS = listOf(
            "Lista limpa", "Cards grandes", "Grade de capas"
        )
        val LAYOUT_DESCRIPTIONS = listOf(
            "Vídeos um embaixo do outro, miniatura ao lado do título.",
            "Miniatura larga no topo de cada card, título embaixo.",
            "Dois vídeos por linha, capa preenchendo cada card."
        )

        const val THUMB_PEQUENA = "pequena"
        const val THUMB_MEDIA = "media"
        const val THUMB_GRANDE = "grande"
        const val THUMB_ENORME = "enorme"
        val THUMB_SIZES = listOf(
            THUMB_PEQUENA, THUMB_MEDIA, THUMB_GRANDE, THUMB_ENORME
        )
        val THUMB_SIZE_LABELS = listOf(
            "Pequena", "Média", "Grande", "Enorme"
        )

        const val SHAPE_RETANGULAR = "retangular"
        const val SHAPE_QUADRADA = "quadrada"
        const val SHAPE_ARREDONDADA = "arredondada"
        const val SHAPE_REDONDA = "redonda"
        const val SHAPE_POSTER = "poster"
        val THUMB_SHAPES = listOf(
            SHAPE_RETANGULAR, SHAPE_QUADRADA,
            SHAPE_ARREDONDADA, SHAPE_REDONDA, SHAPE_POSTER
        )
        val THUMB_SHAPE_LABELS = listOf(
            "Retangular 16:9", "Quadrada", "Arredondada", "Redonda",
            "Pôster (retrato)"
        )

        const val CARD_SEGUIR = "seguir_aplicativo"
        const val CARD_SEM = "sem_cartao"
        const val CARD_SOLIDO = "solido"
        const val CARD_CONTORNO = "contorno"
        const val CARD_VIDRO = "vidro"
        val CARD_STYLES = listOf(
            CARD_SEGUIR, CARD_SEM, CARD_SOLIDO, CARD_CONTORNO, CARD_VIDRO
        )
        val CARD_LABELS = listOf(
            "Seguir o aplicativo", "Sem cartão (limpo)",
            "Cartão sólido", "Cartão discreto", "Vidro / gradiente"
        )

        const val DENSITY_COMPACTA = "compacta"
        const val DENSITY_NORMAL = "normal"
        const val DENSITY_ESPACOSA = "espacosa"
        val DENSITIES = listOf(
            DENSITY_COMPACTA, DENSITY_NORMAL, DENSITY_ESPACOSA
        )
        val DENSITY_LABELS = listOf("Compacta", "Normal", "Espaçosa")

        const val ACTIONS_REDONDO = "redondo"
        const val ACTIONS_SEPARADOS = "separados"
        const val ACTIONS_ENXUTO = "enxuto"
        val ACTIONS = listOf(
            ACTIONS_SEPARADOS, ACTIONS_REDONDO, ACTIONS_ENXUTO
        )
        val ACTIONS_LABELS = listOf(
            "Ouvir / MP3 / MP4 separados",
            "Botão redondo de baixar",
            "Enxuto (▶ / MP3 / MP4)"
        )
        val ACTIONS_DESCRIPTIONS = listOf(
            "Três botões no card, um toque em cada ação.",
            "Um botão redondo; tocar abre Ouvir, MP3 e MP4.",
            "Três botões curtos, ocupando menos altura."
        )

        const val CHANNEL_PILULAS = "pilulas"
        const val CHANNEL_AVATARES = "avatares_grandes"
        const val CHANNEL_SEM_AVATAR = "sem_avatar"
        val CHANNEL_STYLES = listOf(
            CHANNEL_PILULAS, CHANNEL_AVATARES, CHANNEL_SEM_AVATAR
        )
        val CHANNEL_LABELS = listOf(
            "Pílulas com avatar", "Avatares grandes",
            "Só o nome (sem avatar)"
        )

        const val TABS_PILULAS = "pilulas"
        const val TABS_SUBLINHADAS = "sublinhadas"
        val TABS_STYLES = listOf(TABS_PILULAS, TABS_SUBLINHADAS)
        val TABS_LABELS = listOf("Pílulas", "Sublinhadas")

        val TITLE_LINES = listOf(1, 2, 3)
        val TITLE_LINES_LABELS = listOf("1 linha", "2 linhas", "3 linhas")

        fun labelOf(
            values: List<String>, labels: List<String>, value: String
        ): String {
            val i = values.indexOf(value)
            return if (i in labels.indices) labels[i] else labels.first()
        }

        /**
         * Atalho (tema da 1.15.x) convertido em opções equivalentes:
         * é a migração de quem já usa um tema — o visual não muda
         * até a pessoa mexer em alguma opção.
         */
        fun presetFor(theme: String): DownloadAppearance = when (theme) {
            Appearance.DOWNLOAD_LIST -> DownloadAppearance(
                preset = Appearance.DOWNLOAD_LIST,
                layout = LAYOUT_LISTA,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_SEM,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showBanner = false,
                showBigTitle = false,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_SUBLINHADAS,
                searchOnTop = true
            )
            Appearance.DOWNLOAD_BANNER -> DownloadAppearance(
                preset = Appearance.DOWNLOAD_BANNER,
                layout = LAYOUT_CARDS,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_SEGUIR,
                density = DENSITY_NORMAL,
                actions = ACTIONS_SEPARADOS,
                titleLines = 2,
                showBanner = true,
                showBigTitle = true,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_SUBLINHADAS,
                searchOnTop = true
            )
            Appearance.DOWNLOAD_GRID -> DownloadAppearance(
                preset = Appearance.DOWNLOAD_GRID,
                layout = LAYOUT_GRADE,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_SEGUIR,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showBanner = false,
                showBigTitle = false,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_STREAMING -> DownloadAppearance(
                preset = PRESET_STREAMING,
                layout = LAYOUT_LISTA,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_QUADRADA,
                cardStyle = CARD_SEM,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 1,
                showMeta = false,
                showDuration = true,
                showBadges = true,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_COMPACTO -> DownloadAppearance(
                preset = PRESET_COMPACTO,
                layout = LAYOUT_LISTA,
                thumbSize = THUMB_PEQUENA,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_SEM,
                density = DENSITY_COMPACTA,
                actions = ACTIONS_ENXUTO,
                titleLines = 1,
                showMeta = false,
                showDuration = true,
                showBadges = true,
                showBack = false,
                channelStyle = CHANNEL_PILULAS,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_FOCO_CAPA -> DownloadAppearance(
                preset = PRESET_FOCO_CAPA,
                layout = LAYOUT_GRADE,
                thumbSize = THUMB_GRANDE,
                thumbShape = SHAPE_QUADRADA,
                cardStyle = CARD_SEM,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showMeta = false,
                showDuration = true,
                showBadges = true,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_CINEMA -> DownloadAppearance(
                preset = PRESET_CINEMA,
                layout = LAYOUT_GRADE,
                thumbSize = THUMB_GRANDE,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_SEM,
                density = DENSITY_ESPACOSA,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showMeta = false,
                showDuration = true,
                showBadges = true,
                titleOverThumb = true,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_EDITORIAL -> DownloadAppearance(
                preset = PRESET_EDITORIAL,
                layout = LAYOUT_CARDS,
                thumbSize = THUMB_ENORME,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_SOLIDO,
                density = DENSITY_ESPACOSA,
                actions = ACTIONS_SEPARADOS,
                titleLines = 3,
                showBanner = true,
                showBigTitle = true,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_SUBLINHADAS,
                searchOnTop = true
            )
            PRESET_GALERIA -> DownloadAppearance(
                preset = PRESET_GALERIA,
                layout = LAYOUT_GRADE,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_QUADRADA,
                cardStyle = CARD_SEM,
                density = DENSITY_COMPACTA,
                actions = ACTIONS_REDONDO,
                titleLines = 1,
                showMeta = false,
                showDuration = false,
                showBadges = false,
                showBack = false,
                channelStyle = CHANNEL_SEM_AVATAR,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_CLARO -> DownloadAppearance(
                preset = PRESET_CLARO,
                layout = LAYOUT_LISTA,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_ARREDONDADA,
                cardStyle = CARD_SOLIDO,
                density = DENSITY_NORMAL,
                actions = ACTIONS_SEPARADOS,
                titleLines = 2,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true,
                accentCustom = 0,
                backgroundId = ""
            )
            PRESET_NEON -> DownloadAppearance(
                preset = PRESET_NEON,
                layout = LAYOUT_GRADE,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_RETANGULAR,
                cardStyle = CARD_CONTORNO,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true,
                accentCustom = 0,
                backgroundId = ""
            )
            PRESET_POSTER -> DownloadAppearance(
                preset = PRESET_POSTER,
                layout = LAYOUT_GRADE,
                thumbSize = THUMB_GRANDE,
                thumbShape = SHAPE_POSTER,
                cardStyle = CARD_SEM,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showMeta = false,
                showDuration = true,
                showBadges = true,
                titleOverThumb = true,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true
            )
            PRESET_VIDRO -> DownloadAppearance(
                preset = PRESET_VIDRO,
                layout = LAYOUT_LISTA,
                thumbSize = THUMB_MEDIA,
                thumbShape = SHAPE_ARREDONDADA,
                cardStyle = CARD_VIDRO,
                density = DENSITY_NORMAL,
                actions = ACTIONS_REDONDO,
                titleLines = 2,
                showBack = false,
                channelStyle = CHANNEL_AVATARES,
                tabsStyle = TABS_PILULAS,
                searchOnTop = true,
                accentCustom = 0,
                backgroundId = ""
            )
            else -> DownloadAppearance(
                channelStyle = CHANNEL_AVATARES,
                searchOnTop = true
            )
        }.normalized()

        /** Padrão da área Baixar (o Clássico de sempre). */
        fun default(): DownloadAppearance = presetFor(
            Appearance.DOWNLOAD_CLASSIC
        )
    }
}

/**
 * Densidade da parte de cima do Baixar (2.4.1), em dp.
 *
 * O problema relatado não era o formato da capa/cartão — isso é
 * personalização dele e fica exatamente como ele escolheu. O
 * problema era a parte de cima exageradamente espaçosa, com
 * canais, modo, escopo e filtros todos abertos o tempo todo.
 * Estes tetos são só do cabeçalho/controles, com os filtros
 * fechados atrás de um botão compacto.
 */
object DownloadDensity {
    const val HEADER_DP = 44
    const val SEARCH_DP = 46
    // 2.5.1: altura que comporta avatar + nome sem cortar
    // (antes 64dp cortavam o nome dos canais com fonte grande).
    const val CHANNEL_ROW_DP = 78
    /** Avatar do canal e nome reservado abaixo dele (2.5.1). */
    const val CHANNEL_AVATAR_DP = 50
    const val CHANNEL_NAME_DP = 20
    const val CONTROL_ROW_DP = 38

    /** Uma fileira só com filtros fechados: botão + status. */
    const val CONTROL_ROWS = 1
    const val BOTTOM_NAV_DP = 56

    /**
     * Altura fixa antes da lista com filtros fechados: respiros
     * + topo em uma linha + busca + canais compactos + uma
     * fileira (botão de filtros e status). Sem título gigante,
     * subtítulo nem fileiras de filtros abertas.
     */
    fun beforeListDp(): Int =
        6 + HEADER_DP + 6 + SEARCH_DP + 4 + CHANNEL_ROW_DP +
            4 + CONTROL_ROW_DP

    /** Altura reservada abaixo da lista (barra inferior). */
    fun belowListDp(): Int = 6 + BOTTOM_NAV_DP + 6

    /** Fração da altura útil ocupada pela parte de cima. */
    fun topFraction(viewportDp: Int): Float =
        if (viewportDp <= 0) 0f
        else beforeListDp().toFloat() / viewportDp.toFloat()
}

/** Cores efetivas da área Baixar (próprias ou as do aplicativo). */
data class DownloadColors(
    val accent: Int,
    val accentSoft: Int,
    val accentDeep: Int,
    val onAccent: Int,
    val bg: Int,
    val bgTop: Int,
    val bgWarm: Int,
    val surface: Int,
    val surface2: Int,
    val surface3: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textHint: Int,
    val borderSoft: Int
)
