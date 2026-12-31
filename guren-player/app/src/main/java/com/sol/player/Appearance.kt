package com.sol.player

import android.content.Context
import android.content.res.Configuration

/**
 * Aparência customizável (1.9.0): modelo puro + persistência.
 *
 * Tudo tem padrão seguro e valores desconhecidos (backup antigo,
 * preferência corrompida) caem no padrão — nunca quebram a tela.
 * Os ajustes antigos (tema/fundo) continuam nas chaves de sempre;
 * estes são chaves novas, então atualizar não reseta nada dele.
 */
data class Appearance(
    /**
     * Cor do aplicativo (2.5.2): vermelho com fundo preto é o
     * padrão; vinho, âmbar, magenta e o degradê multicolorido
     * são opções na Personalização geral.
     */
    val colorMode: String = COLOR_RED,
    /** Cor de destaque personalizada (ARGB), no modo personalizada. */
    val accentCustom: Int = 0,
    val cardStyle: String = CARD_ROUNDED,
    val coverShape: String = COVER_ROUNDED,
    /** Preenchimento da capa (1.9.1): cortar sem efeito é o padrão. */
    val coverFill: String = FILL_CROP,
    val density: String = DENSITY_COMFORTABLE,
    val fontSize: String = FONT_NORMAL,
    val playerStyle: String = PLAYER_IMMERSIVE,
    val libraryLayout: String = LAYOUT_LIST,
    val animations: Boolean = true,
    /** Contornos coloridos (2.9.0): opção, desligado por padrão. */
    val outlines: Boolean = false,
    /**
     * Fundo com foto (2.12.0): id do arquivo copiado para o
     * armazenamento interno (wallpapers/<id>.jpg); "" = sem foto,
     * fundo normal do tema (vermelho/preto padrão).
     */
    val wallpaperId: String = "",
    /** Opacidade da foto de fundo em % (2.12.0). */
    val wallpaperOpacity: Int = DEFAULT_WALLPAPER_OPACITY,
    /** Holofote (2.12.0): foto concentrada no centro, bordas escuras. */
    val wallpaperSpotlight: Boolean = false,
    /**
     * Visual que reage à batida (2.12.0): ligado por padrão no
     * player (discreto) e no mini player; o interruptor de
     * Animações desligado também para o visualizador.
     */
    val beatVisualizer: Boolean = true,
    /** Estilo do visual da batida (2.14.1): barras/onda/pontos/anel/brilho. */
    val beatStyle: String = BEAT_BARS,
    /** Tema da área Baixar (1.15.0); padrão = layout de sempre. */
    val downloadTheme: String = DOWNLOAD_CLASSIC,
    /**
     * Customização granular da área Baixar (1.16.0). Null = ainda
     * não convertido (instalação/backup da 1.15.x): o efetivo é o
     * atalho equivalente ao [downloadTheme] salvo, sem mudar nada.
     */
    val download: DownloadAppearance? = null
) {
    /** Opções efetivas da área Baixar, já migradas/normalizadas. */
    fun effectiveDownload(): DownloadAppearance =
        (download ?: DownloadAppearance.presetFor(downloadTheme))
            .normalized()

    fun normalized(): Appearance = Appearance(
        colorMode = colorMode.takeIf { it in COLOR_MODES } ?: COLOR_RED,
        accentCustom = if (accentCustom == 0) 0
            else (0xFF shl 24) or (accentCustom and 0x00FFFFFF),
        cardStyle = cardStyle.takeIf { it in CARD_STYLES } ?: CARD_ROUNDED,
        // 2.5.3: formato/preenchimento de capa removidos da
        // interface; valores antigos salvos são ignorados.
        coverShape = COVER_ROUNDED,
        coverFill = FILL_CROP,
        density = density.takeIf { it in DENSITIES } ?: DENSITY_COMFORTABLE,
        fontSize = fontSize.takeIf { it in FONT_SIZES } ?: FONT_NORMAL,
        playerStyle = playerStyle.takeIf { it in PLAYER_STYLES } ?: PLAYER_IMMERSIVE,
        libraryLayout = libraryLayout.takeIf { it in LAYOUTS } ?: LAYOUT_LIST,
        animations = animations,
        outlines = outlines,
        wallpaperId = WallpaperOps.sanitizeId(wallpaperId),
        wallpaperOpacity = wallpaperOpacity.coerceIn(0, 100),
        wallpaperSpotlight = wallpaperSpotlight,
        beatVisualizer = beatVisualizer,
        beatStyle = beatStyle.takeIf { it in BEAT_STYLES } ?: BEAT_BARS,
        // O atalho em uso manda no downloadTheme (compatibilidade
        // com backup antigo); personalizado mantém o último atalho.
        downloadTheme = effectiveDownload().preset
            .takeIf { it in DOWNLOAD_THEMES }
            ?: downloadTheme.takeIf { it in DOWNLOAD_THEMES }
            ?: DOWNLOAD_CLASSIC,
        download = effectiveDownload()
    )

    /** Multiplicador da letra do app (sobre a fonte do sistema). */
    val fontFactor: Float
        get() = when (fontSize) {
            FONT_SMALL -> 0.92f
            FONT_LARGE -> 1.08f
            else -> 1.0f
        }

    // 2.8.0: diferença de verdade entre os estilos (antes
    // "mais quadrado" era 10dp, ainda bem redondo, e a capa
    // era forçada a 16dp — tudo parecia arredondado).
    val cardRadiusDp: Int
        get() = if (cardStyle == CARD_SQUARE) 4 else 22

    val coverRadiusDp: Int
        get() = if (cardStyle == CARD_SQUARE) 4 else 16

    /** Vidro = translúcido com brilho no topo, sem contorno. */
    val glassCards: Boolean get() = cardStyle == CARD_GLASS

    val compact: Boolean get() = density == DENSITY_COMPACT
    val grid: Boolean get() = libraryLayout == LAYOUT_GRID
    val immersivePlayer: Boolean get() = playerStyle == PLAYER_IMMERSIVE
    /** Foto de fundo escolhida? (2.12.0) */
    val hasWallpaper: Boolean get() = wallpaperId.isNotBlank()

    companion object {
        /** Opacidade padrão da foto de fundo (2.12.0): presente, legível. */
        const val DEFAULT_WALLPAPER_OPACITY = 60

        // 2.5.2: cores do aplicativo. Vermelho/preto padrão;
        // vinho e multicolorido só se ele escolher.
        const val COLOR_WINE = "vinho"
        const val COLOR_AMBER = "ambar"
        const val COLOR_MAGENTA = "magenta"
        const val COLOR_PURPLE = "roxo"
        const val COLOR_BLUE = "azul"
        const val COLOR_TURQUOISE = "turquesa"
        const val COLOR_GREEN = "verde"
        const val COLOR_RED = "vermelho"
        const val COLOR_ORANGE = "laranja"
        const val COLOR_MULTICOLOR = "multicolorido"
        /** Cor musical (2.9.3): paleta da capa da música atual. */
        const val COLOR_MUSICAL = "musical"
        const val COLOR_CUSTOM = "personalizada"
        val COLOR_MODES = listOf(
            COLOR_RED, COLOR_WINE, COLOR_AMBER, COLOR_MAGENTA,
            COLOR_PURPLE, COLOR_BLUE, COLOR_TURQUOISE, COLOR_GREEN,
            COLOR_ORANGE, COLOR_MULTICOLOR, COLOR_MUSICAL,
            COLOR_CUSTOM
        )

        const val CARD_ROUNDED = "arredondado"
        const val CARD_SQUARE = "quadrado"
        const val CARD_GLASS = "vidro"
        val CARD_STYLES = listOf(CARD_ROUNDED, CARD_SQUARE, CARD_GLASS)
        val CARD_LABELS = listOf("Arredondado", "Mais quadrado", "Vidro")

        const val COVER_ROUNDED = "arredondada"
        const val COVER_SQUARE = "quadrada"
        const val COVER_CIRCLE = "redonda"
        val COVER_SHAPES = listOf(COVER_ROUNDED, COVER_SQUARE, COVER_CIRCLE)
        val COVER_LABELS = listOf("Arredondada", "Quadrada", "Redonda")

        const val FILL_CROP = "cortar"
        const val FILL_BLUR = "desfocado"
        const val FILL_FULL = "inteira"
        val COVER_FILLS = listOf(FILL_CROP, FILL_BLUR, FILL_FULL)
        val FILL_LABELS = listOf(
            "Cortar (sem efeito)", "Desfocado", "Inteira"
        )

        const val DENSITY_COMFORTABLE = "confortavel"
        const val DENSITY_COMPACT = "compacta"
        val DENSITIES = listOf(DENSITY_COMFORTABLE, DENSITY_COMPACT)
        val DENSITY_LABELS = listOf("Confortável", "Compacta")

        const val FONT_SMALL = "pequena"
        const val FONT_NORMAL = "normal"
        const val FONT_LARGE = "grande"
        val FONT_SIZES = listOf(FONT_SMALL, FONT_NORMAL, FONT_LARGE)
        val FONT_LABELS = listOf("Pequena", "Normal", "Grande")

        const val BEAT_BARS = "barras"
        const val BEAT_WAVE = "onda"
        const val BEAT_DOTS = "pontos"
        const val BEAT_RING = "anel"
        const val BEAT_GLOW = "brilho"
        val BEAT_STYLES = listOf(
            BEAT_BARS, BEAT_WAVE, BEAT_DOTS, BEAT_RING, BEAT_GLOW
        )
        val BEAT_LABELS = listOf(
            "Barras", "Onda", "Pontos que pulsam",
            "Anel", "Brilho atrás da capa"
        )

        const val PLAYER_CLASSIC = "classico"
        const val PLAYER_IMMERSIVE = "imersivo"
        val PLAYER_STYLES = listOf(PLAYER_IMMERSIVE, PLAYER_CLASSIC)
        val PLAYER_LABELS = listOf("Imersivo (cores da capa)", "Clássico")

        const val LAYOUT_LIST = "lista"
        const val LAYOUT_GRID = "grade"
        val LAYOUTS = listOf(LAYOUT_LIST, LAYOUT_GRID)
        val LAYOUT_LABELS = listOf("Lista", "Grade de capas")

        // 1.15.0: temas da área Baixar (designs aprovados pelo
        // Fabricio) + o layout atual como Clássico. Só muda a
        // estrutura da área de downloads; cores/fundo/letra dele
        // continuam valendo nos quatro.
        const val DOWNLOAD_CLASSIC = "classico"
        const val DOWNLOAD_LIST = "lista_elegante"
        const val DOWNLOAD_BANNER = "banner_cards"
        const val DOWNLOAD_GRID = "grade_capas"
        val DOWNLOAD_THEMES = listOf(
            DOWNLOAD_CLASSIC, DOWNLOAD_LIST, DOWNLOAD_BANNER, DOWNLOAD_GRID
        )
        val DOWNLOAD_THEME_LABELS = listOf(
            "Clássico (o de sempre)",
            "Lista elegante",
            "Banner e cards grandes",
            "Grade de capas"
        )
        val DOWNLOAD_THEME_DESCRIPTIONS = listOf(
            "O visual atual da área Baixar, sem mudar nada.",
            "Busca grande, canais em avatares redondos e vídeos em " +
                "lista limpa com botão redondo de baixar.",
            "Título grande, canal em destaque e cards largos com " +
                "capa enorme e Ouvir/MP3/MP4.",
            "Vídeos em grade de duas colunas, capa preenchendo o " +
                "card e botão de baixar flutuante."
        )

        /** Cores prontas do seletor personalizado (ARGB). */
        val CUSTOM_COLORS: List<Pair<String, Int>> = listOf(
            "Dourado" to 0xFFFFB020.toInt(),
            "Laranja" to 0xFFFF7A1A.toInt(),
            "Coral" to 0xFFFF6B5E.toInt(),
            "Vermelho" to 0xFFFF5252.toInt(),
            "Rosa" to 0xFFFF5E9C.toInt(),
            "Magenta" to 0xFFE040FB.toInt(),
            "Roxo" to 0xFF9D6BFF.toInt(),
            "Azul" to 0xFF4DA3FF.toInt(),
            "Turquesa" to 0xFF2AD4C4.toInt(),
            "Menta" to 0xFF3DDBA4.toInt(),
            "Verde" to 0xFF7ED957.toInt(),
            "Lima" to 0xFFC6E33C.toInt(),
            "Laranja escuro" to 0xFFB45309.toInt()
        )

        fun labelOf(values: List<String>, labels: List<String>, value: String): String {
            val i = values.indexOf(value)
            return if (i in labels.indices) labels[i] else labels.first()
        }
    }
}

/**
 * Rede de segurança dos temas do Baixar (1.15.1): se montar um
 * tema novo falhar no aparelho, volta para o Clássico em vez de
 * fechar o app — inclusive com tema quebrado já salvo, para ele
 * nunca ficar trancado fora da área Baixar.
 */
object DownloadThemeSafety {
    fun shouldFallback(theme: String): Boolean =
        theme != Appearance.DOWNLOAD_CLASSIC

    /** Tema efetivo depois de uma falha de renderização. */
    fun themeAfterFailure(theme: String): String =
        Appearance.DOWNLOAD_CLASSIC

    /**
     * 1.16.0: qualquer combinação que não seja o padrão exato pode
     * voltar ao visual seguro se montar a tela falhar.
     */
    fun shouldFallback(download: DownloadAppearance): Boolean =
        download.normalized() != DownloadAppearance.default()

    /** Visual seguro depois de uma falha (o Clássico de sempre). */
    fun downloadAfterFailure(
        download: DownloadAppearance
    ): DownloadAppearance = DownloadAppearance.default()
}

/**
 * Prévia da biblioteca na tela de Aparência (1.11.3): mapeamento puro
 * das opções para as medidas da miniatura fixa abaixo do cabeçalho.
 * A prévia é compacta de propósito (fica visível enquanto ele mexe
 * nas opções), mas reflete cartão/capa/densidade/grade/letra.
 */
data class AppearancePreviewSpec(
    val grid: Boolean,
    val columns: Int,
    val rows: Int,
    val coverDp: Int,
    val cardPaddingDp: Int,
    val gapDp: Int,
    val titleSp: Float,
    val artistSp: Float
)

object AppearancePreview {
    fun spec(appearance: Appearance): AppearancePreviewSpec {
        val a = appearance.normalized()
        val compact = a.compact
        return if (a.grid) {
            AppearancePreviewSpec(
                grid = true,
                columns = 3,
                rows = 1,
                coverDp = if (compact) 64 else 76,
                cardPaddingDp = if (compact) 5 else 7,
                gapDp = if (compact) 6 else 8,
                titleSp = 12.5f * a.fontFactor,
                artistSp = 11f * a.fontFactor
            )
        } else {
            AppearancePreviewSpec(
                grid = false,
                columns = 1,
                rows = 3,
                coverDp = if (compact) 32 else 38,
                cardPaddingDp = if (compact) 4 else 6,
                gapDp = if (compact) 5 else 7,
                titleSp = 14f * a.fontFactor,
                artistSp = 12f * a.fontFactor
            )
        }
    }
}

/**
 * Restauração de rolagem ao reconstruir uma tela de configurações
 * (1.11.3). A linha alterada é a âncora: ela volta para o mesmo
 * deslocamento visual, mesmo se alturas acima mudarem (letra maior,
 * prévia em grade). Sem âncora, mantém o scrollY. Puro/testável.
 */
object ScrollRestore {
    fun restoredScrollY(
        oldScrollY: Int,
        oldAnchorTop: Int?,
        newAnchorTop: Int?,
        maxScrollY: Int
    ): Int {
        val target = if (oldAnchorTop != null && newAnchorTop != null) {
            newAnchorTop - (oldAnchorTop - oldScrollY)
        } else {
            oldScrollY
        }
        return target.coerceIn(0, maxScrollY.coerceAtLeast(0))
    }
}

/** Matemática de cor pura (ARGB), testável na JVM. */
object ColorMath {
    fun blend(a: Int, b: Int, fractionB: Float): Int {
        val f = fractionB.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val ca = (a shr shift) and 0xFF
            val cb = (b shr shift) and 0xFF
            return (ca + (cb - ca) * f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun lighten(color: Int, fraction: Float): Int =
        blend(color, 0xFFFFFFFF.toInt(), fraction)

    fun darken(color: Int, fraction: Float): Int =
        blend(color, 0xFF000000.toInt(), fraction)

    /** Luminância relativa simples 0..1. */
    fun luminance(color: Int): Float {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    /** Texto legível sobre a cor de destaque. */
    fun onColor(color: Int): Int =
        if (luminance(color) > 0.45f) 0xFF1A1405.toInt() else 0xFFFFFFFF.toInt()
}


/**
 * Opções de cor do aplicativo inteiro (2.5.0). Cada cor sólida
 * gera degradê só nos tons dela mesma — nada de arco-íris
 * escondido; o multicolorido é a única opção com várias cores.
 */
object AppColors {
    data class Option(
        val id: String,
        val label: String,
        val accent: Int,
        val accentSoft: Int,
        val accentDeep: Int,
        val backgroundId: String
    ) {
        val multicolor: Boolean
            get() = id == Appearance.COLOR_MULTICOLOR
    }

    val OPTIONS: List<Option> = listOf(
        Option(Appearance.COLOR_RED, "Vermelho (padrão)",
            0xFFFF3B30.toInt(), 0xFFFF8A80.toInt(),
            0xFFB71C1C.toInt(), "preto"),
        Option(Appearance.COLOR_WINE, "Vinho",
            0xFFC94F6D.toInt(), 0xFFE8A3B5.toInt(),
            0xFF7E2440.toInt(), "vinho"),
        Option(Appearance.COLOR_AMBER, "Âmbar",
            0xFFFFC24B.toInt(), 0xFFFFD98A.toInt(),
            0xFFF59E0B.toInt(), "grafite"),
        Option(Appearance.COLOR_MAGENTA, "Magenta",
            0xFFE040FB.toInt(), 0xFFF08DFF.toInt(),
            0xFFAA00C7.toInt(), "roxo"),
        Option(Appearance.COLOR_PURPLE, "Roxo",
            0xFF9D6BFF.toInt(), 0xFFC4A6FF.toInt(),
            0xFF6A3DF0.toInt(), "roxo"),
        Option(Appearance.COLOR_BLUE, "Azul",
            0xFF4DA3FF.toInt(), 0xFF9CCBFF.toInt(),
            0xFF1D6FD1.toInt(), "azulado"),
        Option(Appearance.COLOR_TURQUOISE, "Turquesa",
            0xFF2AD4C4.toInt(), 0xFF8CF0E4.toInt(),
            0xFF00A896.toInt(), "grafite"),
        Option(Appearance.COLOR_GREEN, "Verde",
            0xFF69F0AE.toInt(), 0xFFB9F6CA.toInt(),
            0xFF00C853.toInt(), "verde"),
        Option(Appearance.COLOR_ORANGE, "Laranja",
            0xFFFF8A3D.toInt(), 0xFFFFB37A.toInt(),
            0xFFF4511E.toInt(), "grafite"),
        Option(Appearance.COLOR_MULTICOLOR, "Multicolorido",
            0xFF9D6BFF.toInt(), 0xFFB388FF.toInt(),
            0xFFF59E0B.toInt(), "grafite"),
        // Cor musical: sem música/capa, cai no vermelho padrão;
        // com música, quem manda é a paleta da capa (SolTheme).
        Option(Appearance.COLOR_MUSICAL,
            "Cor musical (capa da música)",
            0xFFFF3B30.toInt(), 0xFFFF8A80.toInt(),
            0xFFB71C1C.toInt(), "preto")
    )

    fun byId(id: String?): Option =
        OPTIONS.firstOrNull { it.id == id } ?: OPTIONS[0]

    fun labelOf(id: String?): String = byId(id).label

    /** Cor de destaque efetiva de uma aparência. */
    fun accentOf(appearance: Appearance): Int {
        val a = appearance.normalized()
        return if (a.colorMode == Appearance.COLOR_CUSTOM &&
            a.accentCustom != 0
        ) {
            a.accentCustom
        } else {
            byId(a.colorMode).accent
        }
    }

    fun isMusical(appearance: Appearance): Boolean =
        appearance.normalized().colorMode ==
            Appearance.COLOR_MUSICAL

    /**
     * Destaque efetivo (2.9.3): Cor musical ligada e paleta da
     * capa presente = cor da capa; desligada, sem música ou
     * sem capa = cor escolhida dele. Puro/testável.
     */
    fun effectiveAccent(
        colorMode: String,
        chosenAccent: Int,
        paletteAccent: Int?
    ): Int =
        if (colorMode == Appearance.COLOR_MUSICAL &&
            paletteAccent != null
        ) {
            paletteAccent
        } else {
            chosenAccent
        }

    fun isMulticolor(appearance: Appearance): Boolean =
        appearance.normalized().colorMode ==
            Appearance.COLOR_MULTICOLOR
}

object AppearanceStore {
    private const val PREFS = "sol_player_settings"

    // 2.0.0: cache em memória. load() era chamado por capa/item de
    // lista e relia ~30 chaves das preferências toda vez; como toda
    // escrita passa por save() (inclusive importar backup), o cache
    // nunca fica velho dentro do processo.
    @Volatile
    private var cached: Appearance? = null

    fun load(context: Context): Appearance {
        cached?.let { return it }
        val loaded = loadFromPrefs(context)
        cached = loaded
        return loaded
    }

    private fun loadFromPrefs(context: Context): Appearance = try {
        val p = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Migração 2.5.2: vermelho com fundo preto passa a ser
        // a cor padrão atual, mantendo layout, formato de
        // capa/cartão e os temas salvos intactos para ele voltar
        // quando quiser. Roda uma vez, pelo marcador próprio;
        // cor/fundo próprios antigos do Baixar são limpos para
        // não sobrar resíduo da cor anterior.
        val migrated = !p.getBoolean(
            "appearance_red_black_default_v252", false
        )
        if (migrated) {
            p.edit()
                .putBoolean("appearance_red_black_default_v252", true)
                .putString("appearance_color_mode", Appearance.COLOR_RED)
                .putInt("appearance_accent_custom", 0)
                .putString("background_id", "preto")
                .putInt("appearance_download_accent_custom", 0)
                .putString("appearance_download_background", "")
                .apply()
        }
        Appearance(
            colorMode = if (migrated) Appearance.COLOR_RED
                else p.getString("appearance_color_mode", null)
                    ?: Appearance.COLOR_RED,
            accentCustom = if (migrated) 0
                else p.getInt("appearance_accent_custom", 0),
            cardStyle = p.getString("appearance_card_style", null)
                ?: Appearance.CARD_ROUNDED,
            coverShape = p.getString("appearance_cover_shape", null)
                ?: Appearance.COVER_ROUNDED,
            coverFill = p.getString("appearance_cover_fill", null)
                ?: Appearance.FILL_CROP,
            density = p.getString("appearance_density", null)
                ?: Appearance.DENSITY_COMFORTABLE,
            fontSize = p.getString("appearance_font_size", null)
                ?: Appearance.FONT_NORMAL,
            playerStyle = p.getString("appearance_player_style", null)
                ?: Appearance.PLAYER_IMMERSIVE,
            libraryLayout = p.getString("appearance_library_layout", null)
                ?: Appearance.LAYOUT_LIST,
            animations = p.getBoolean("appearance_animations", true),
            outlines = p.getBoolean("appearance_outlines", false),
            wallpaperId = p.getString("appearance_wallpaper_id", null) ?: "",
            wallpaperOpacity = p.getInt(
                "appearance_wallpaper_opacity",
                Appearance.DEFAULT_WALLPAPER_OPACITY
            ),
            wallpaperSpotlight = p.getBoolean(
                "appearance_wallpaper_spotlight", false
            ),
            beatVisualizer = p.getBoolean(
                "appearance_beat_visualizer", true
            ),
            beatStyle = p.getString("appearance_beat_style", null)
                ?: Appearance.BEAT_BARS,
            downloadTheme = p.getString("appearance_download_theme", null)
                ?: Appearance.DOWNLOAD_CLASSIC,
            download = loadDownload(p)?.let { dl ->
                if (migrated) {
                    dl.copy(accentCustom = 0, backgroundId = "")
                } else {
                    dl
                }
            }
        ).normalized()
    } catch (ignored: Exception) {
        Appearance()
    }

    /**
     * Opções granulares do Baixar (1.16.0). Sem o marcador, é uma
     * instalação da 1.15.x: devolve null e a migração converte o
     * tema salvo em opções equivalentes, sem mudar o visual.
     */
    private fun loadDownload(
        p: android.content.SharedPreferences
    ): DownloadAppearance? {
        if (!p.getBoolean("appearance_download_custom_v1", false)) {
            return null
        }
        val fallback = DownloadAppearance.default()
        fun str(key: String, default: String): String =
            p.getString(key, null) ?: default
        return DownloadAppearance(
            preset = str("appearance_download_preset", fallback.preset),
            layout = str("appearance_download_layout", fallback.layout),
            thumbSize = str(
                "appearance_download_thumb_size", fallback.thumbSize
            ),
            thumbShape = str(
                "appearance_download_thumb_shape", fallback.thumbShape
            ),
            cardStyle = str(
                "appearance_download_card_style", fallback.cardStyle
            ),
            density = str("appearance_download_density", fallback.density),
            actions = str("appearance_download_actions", fallback.actions),
            titleLines = p.getInt(
                "appearance_download_title_lines", fallback.titleLines
            ),
            showMeta = p.getBoolean(
                "appearance_download_show_meta", fallback.showMeta
            ),
            showDuration = p.getBoolean(
                "appearance_download_show_duration", fallback.showDuration
            ),
            showBadges = p.getBoolean(
                "appearance_download_show_badges", fallback.showBadges
            ),
            showBanner = p.getBoolean(
                "appearance_download_show_banner", fallback.showBanner
            ),
            titleOverThumb = p.getBoolean(
                "appearance_download_title_over_thumb",
                fallback.titleOverThumb
            ),
            showBigTitle = p.getBoolean(
                "appearance_download_show_big_title", fallback.showBigTitle
            ),
            showBack = p.getBoolean(
                "appearance_download_show_back", fallback.showBack
            ),
            channelStyle = str(
                "appearance_download_channel_style", fallback.channelStyle
            ),
            tabsStyle = str(
                "appearance_download_tabs_style", fallback.tabsStyle
            ),
            searchOnTop = p.getBoolean(
                "appearance_download_search_on_top", fallback.searchOnTop
            ),
            accentCustom = p.getInt(
                "appearance_download_accent_custom", fallback.accentCustom
            ),
            backgroundId = str(
                "appearance_download_background", fallback.backgroundId
            )
        ).normalized()
    }

    fun save(context: Context, appearance: Appearance) {
        val a = appearance.normalized()
        cached = a
        val d = a.effectiveDownload()
        try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("appearance_color_mode", a.colorMode)
                .putInt("appearance_accent_custom", a.accentCustom)
                .putString("appearance_card_style", a.cardStyle)
                .putString("appearance_cover_shape", a.coverShape)
                .putString("appearance_cover_fill", a.coverFill)
                .putString("appearance_density", a.density)
                .putString("appearance_font_size", a.fontSize)
                .putString("appearance_player_style", a.playerStyle)
                .putString("appearance_library_layout", a.libraryLayout)
                .putBoolean("appearance_animations", a.animations)
                .putBoolean("appearance_outlines", a.outlines)
                .putString("appearance_wallpaper_id", a.wallpaperId)
                .putInt(
                    "appearance_wallpaper_opacity", a.wallpaperOpacity
                )
                .putBoolean(
                    "appearance_wallpaper_spotlight",
                    a.wallpaperSpotlight
                )
                .putBoolean(
                    "appearance_beat_visualizer", a.beatVisualizer
                )
                .putString("appearance_beat_style", a.beatStyle)
                .putString("appearance_download_theme", a.downloadTheme)
                .putBoolean("appearance_download_custom_v1", true)
                .putString(
                    "appearance_download_preset", d.preset
                )
                .putString(
                    "appearance_download_layout", d.layout
                )
                .putString(
                    "appearance_download_thumb_size",
                    d.thumbSize
                )
                .putString(
                    "appearance_download_thumb_shape",
                    d.thumbShape
                )
                .putString(
                    "appearance_download_card_style",
                    d.cardStyle
                )
                .putString(
                    "appearance_download_density",
                    d.density
                )
                .putString(
                    "appearance_download_actions",
                    d.actions
                )
                .putInt(
                    "appearance_download_title_lines",
                    d.titleLines
                )
                .putBoolean(
                    "appearance_download_show_meta",
                    d.showMeta
                )
                .putBoolean(
                    "appearance_download_show_duration",
                    d.showDuration
                )
                .putBoolean(
                    "appearance_download_show_badges",
                    d.showBadges
                )
                .putBoolean(
                    "appearance_download_show_banner",
                    d.showBanner
                )
                .putBoolean(
                    "appearance_download_title_over_thumb",
                    d.titleOverThumb
                )
                .putBoolean(
                    "appearance_download_show_big_title",
                    d.showBigTitle
                )
                .putBoolean(
                    "appearance_download_show_back",
                    d.showBack
                )
                .putString(
                    "appearance_download_channel_style",
                    d.channelStyle
                )
                .putString(
                    "appearance_download_tabs_style",
                    d.tabsStyle
                )
                .putBoolean(
                    "appearance_download_search_on_top",
                    d.searchOnTop
                )
                .putInt(
                    "appearance_download_accent_custom",
                    d.accentCustom
                )
                .putString(
                    "appearance_download_background",
                    d.backgroundId
                )
                .apply()
        } catch (ignored: Exception) { }
        SolTheme.applyAppearance(a)
        // 2.12.0: foto de fundo acompanha a aparência salva
        // (trocar de tema troca a foto junto, sem reiniciar).
        SolTheme.refreshWallpaper(context)
    }

    /** Prévia da Personalização visível? (2.9.0, olho) Padrão: sim. */
    fun previewVisible(context: Context): Boolean = try {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("appearance_preview_visible", true)
    } catch (ignored: Exception) { true }

    fun setPreviewVisible(context: Context, visible: Boolean) {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("appearance_preview_visible", visible)
                .apply()
        } catch (ignored: Exception) { }
    }

    /**
     * Volta a aparência principal ao padrão (vermelho +
     * fundo preto + resto). O layout do Baixar é preservado, mas a
     * cor/fundo dele voltam a seguir o aplicativo (2.2.0).
     */
    fun reset(context: Context) {
        SolSettings.setThemeId(context, "vermelho")
        SolSettings.setBackgroundId(context, "preto")
        val current = load(context)
        save(
            context,
            Appearance(
                downloadTheme = current.downloadTheme,
                // 2.2.0: voltar ao padrão vale para o app inteiro,
                // inclusive a cor/fundo do Baixar.
                download = current.effectiveDownload().copy(
                    accentCustom = 0, backgroundId = ""
                )
            )
        )
        // Foto de fundo sai no padrão: limpa o arquivo órfão
        // (temas salvos com a foto continuam segurando a deles).
        WallpaperStore.prune(context)
    }

    /**
     * Aplica o tamanho de letra do app sobre a fonte do sistema.
     * Uso: override attachBaseContext nas Activities.
     */
    fun wrapFontScale(base: Context): Context {
        val factor = load(base).fontFactor
        if (factor == 1.0f) return base
        return try {
            val config = Configuration(base.resources.configuration)
            config.fontScale = (config.fontScale * factor).coerceIn(0.7f, 1.6f)
            base.createConfigurationContext(config)
        } catch (ignored: Exception) {
            base
        }
    }
}
