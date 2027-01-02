package com.sol.player

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.text.TextUtils
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Design system do Sol Player (1.4.0).
 *
 * Tokens únicos de cor/raio/espaçamento/tipografia + helpers de UI
 * reutilizados em todas as telas (biblioteca, player, Baixar, diálogos).
 * Identidade mantida: âmbar "sol" sobre escuro, refinada.
 */
object SolTheme {

    // ---------------------------------------------------------------- cores
    // Vars: a cor do fundo é configurável (1.6.1, Configurações >
    // Aparência). Todo o código programático lê daqui ao montar a tela.
    var bg = 0xFF0B0B10.toInt(); private set
    var bgWarm = 0xFF17130C.toInt(); private set
    var bgTop = 0xFF101018.toInt(); private set
    var surface = 0xFF15151D.toInt(); private set
    var surface2 = 0xFF1D1D27.toInt(); private set
    var surface3 = 0xFF262633.toInt(); private set
    var border = 0xFF2B2B38.toInt(); private set

    data class Background(
        val id: String, val label: String,
        val bg: Int, val bgWarm: Int, val bgTop: Int,
        val surface: Int, val surface2: Int, val surface3: Int, val border: Int
    )

    val BACKGROUNDS: List<Background> = listOf(
        // 2.5.2: vermelho com fundo preto é o padrão pedido.
        // Preto de verdade na base, com superfícies e brilho em
        // tons de vermelho; vinho continua como opção.
        Background("preto", "Preto (padrão)",
            0xFF000000.toInt(), 0xFF160306.toInt(), 0xFF050000.toInt(),
            0xFF100607.toInt(), 0xFF18090B.toInt(), 0xFF241014.toInt(), 0xFF35161B.toInt()),
        Background("vinho", "Vinho",
            0xFF140A0F.toInt(), 0xFF24101A.toInt(), 0xFF1B0E16.toInt(),
            0xFF21131B.toInt(), 0xFF2B1A24.toInt(), 0xFF38222E.toInt(), 0xFF472C3A.toInt()),
        Background("grafite", "Grafite",
            0xFF0B0B10.toInt(), 0xFF17130C.toInt(), 0xFF101018.toInt(),
            0xFF15151D.toInt(), 0xFF1D1D27.toInt(), 0xFF262633.toInt(), 0xFF2B2B38.toInt()),
        Background("azulado", "Azulado",
            0xFF070D18.toInt(), 0xFF0B1626.toInt(), 0xFF0A1424.toInt(),
            0xFF0F1B2E.toInt(), 0xFF16263D.toInt(), 0xFF1E3350.toInt(), 0xFF27405F.toInt()),
        Background("roxo", "Roxo escuro",
            0xFF100A1C.toInt(), 0xFF1A102E.toInt(), 0xFF150D26.toInt(),
            0xFF1B1230.toInt(), 0xFF251A40.toInt(), 0xFF312354.toInt(), 0xFF3B2C63.toInt()),
        Background("verde", "Verde escuro",
            0xFF071410.toInt(), 0xFF0C2018.toInt(), 0xFF0A1B14.toInt(),
            0xFF0F241B.toInt(), 0xFF163125.toInt(), 0xFF1E4030.toInt(), 0xFF274E3B.toInt()),
        // 2.1.0: Claro e Vidro valem para o aplicativo inteiro
        // (antes eram só da área Baixar). Os ids são os mesmos de
        // DownloadAppearance.BACKGROUND_CLARO/BACKGROUND_VIDRO.
        Background("claro", "Claro",
            0xFFF4F1EA.toInt(), 0xFFEDE6DA.toInt(), 0xFFFBF8F1.toInt(),
            0xFFFFFFFF.toInt(), 0xFFF7F2E8.toInt(), 0xFFE7DFCF.toInt(), 0xFFD8CFBC.toInt()),
        Background("vidro", "Vidro colorido",
            0xFF141126.toInt(), 0xFF2A1538.toInt(), 0xFF1D2B4D.toInt(),
            0xFF232040.toInt(), 0xFF2C2850.toInt(), 0xFF3A3566.toInt(), 0xFF4A4480.toInt())
    )

    fun backgroundById(id: String?): Background =
        BACKGROUNDS.firstOrNull { it.id == id } ?: BACKGROUNDS[0]

    var currentBackground: Background = BACKGROUNDS[0]
        private set

    fun applyBackground(background: Background): Background {
        currentBackground = background
        bg = background.bg; bgWarm = background.bgWarm; bgTop = background.bgTop
        surface = background.surface; surface2 = background.surface2
        surface3 = background.surface3; border = background.border
        // 2.1.0: texto acompanha a claridade do fundo (Claro tem
        // texto escuro no app inteiro, não só no Baixar).
        val light = ColorMath.luminance(background.bg) > 0.5f
        textPrimary = if (light) 0xFF1C1917.toInt() else 0xFFF7F7FA.toInt()
        textSecondary = if (light) 0xFF5C554B.toInt() else 0xFFA6A6B3.toInt()
        textHint = if (light) 0xFF8A8175.toInt() else 0xFF74747F.toInt()
        borderSoft = if (light) 0x22000000.toInt() else 0x22FFFFFF.toInt()
        danger = if (light) 0xFFC62828.toInt() else 0xFFFF7A7A.toInt()
        return background
    }
    var borderSoft = 0x22FFFFFF.toInt()
        private set
    /** Tema de cor (1.6.0): paleta de destaque trocável, fundo escuro fixo. */
    data class Palette(
        val id: String, val label: String,
        val accent: Int, val accentSoft: Int, val accentDeep: Int,
        val onAccent: Int
    )

    val PALETTES: List<Palette> = listOf(
        Palette("vermelho", "Vermelho", 0xFFFF8A80.toInt(), 0xFFFFC4BC.toInt(),
            0xFFE53935.toInt(), 0xFF330B08.toInt()),
        Palette("ambar", "Âmbar", 0xFFFFC24B.toInt(), 0xFFFFD98A.toInt(),
            0xFFF59E0B.toInt(), 0xFF1A1405.toInt()),
        Palette("roxo", "Roxo", 0xFFB388FF.toInt(), 0xFFD1B3FF.toInt(),
            0xFF7C4DFF.toInt(), 0xFF1B0F33.toInt()),
        Palette("azul", "Azul", 0xFF4FC3F7.toInt(), 0xFFA6E3FF.toInt(),
            0xFF0288D1.toInt(), 0xFF04222F.toInt()),
        Palette("verde", "Verde", 0xFF69F0AE.toInt(), 0xFFB9F6CA.toInt(),
            0xFF00C853.toInt(), 0xFF052E16.toInt()),
        Palette("rosa", "Rosa", 0xFFFF80AB.toInt(), 0xFFFFB3CC.toInt(),
            0xFFEC407A.toInt(), 0xFF330A1B.toInt()),
        Palette("dourado", "Dourado", 0xFFFFB020.toInt(), 0xFFFFD166.toInt(),
            0xFFF57C00.toInt(), 0xFF241300.toInt()),
        Palette("laranja", "Laranja", 0xFFFF8A3D.toInt(), 0xFFFFB37A.toInt(),
            0xFFF4511E.toInt(), 0xFF2A1200.toInt()),
        Palette("turquesa", "Turquesa", 0xFF2AD4C4.toInt(), 0xFF8CF0E4.toInt(),
            0xFF00A896.toInt(), 0xFF00332E.toInt()),
        Palette("coral", "Coral", 0xFFFF7A66.toInt(), 0xFFFFA99B.toInt(),
            0xFFE64A33.toInt(), 0xFF330D08.toInt()),
        Palette("lavanda", "Lavanda", 0xFFC3A6FF.toInt(), 0xFFE0D0FF.toInt(),
            0xFF8E6BE8.toInt(), 0xFF1E1233.toInt()),
        Palette("menta", "Menta", 0xFF5EE8B5.toInt(), 0xFFA9F5D6.toInt(),
            0xFF00B578.toInt(), 0xFF003324.toInt())
    )

    fun paletteById(id: String?): Palette =
        PALETTES.firstOrNull { it.id == id } ?: PALETTES[0]

    var currentPalette: Palette = PALETTES[0]
        private set

    // Vars (não vals): trocam com o tema; todo o código programático lê
    // SolTheme.accent etc. e passa a usar a cor nova ao recriar a tela.
    var accent: Int = PALETTES[0].accent
        private set
    var accentSoft: Int = PALETTES[0].accentSoft
        private set
    var accentDeep: Int = PALETTES[0].accentDeep
        private set
    var onAccent: Int = PALETTES[0].onAccent
        private set

    /** Aparência customizável atual (1.9.0). */
    var appearance: Appearance = Appearance()
        private set

    // Cor musical (2.9.3): paleta da capa da música atual
    // espalhada pelo app inteiro. Base = cor escolhida dele,
    // restaurada sem música/sem capa ou ao sair do modo.
    private var baseAccent: Int = PALETTES[0].accent
    private var baseAccentSoft: Int = PALETTES[0].accentSoft
    private var baseAccentDeep: Int = PALETTES[0].accentDeep
    private var baseOnAccent: Int = PALETTES[0].onAccent
    var musicalPalette: CoverPalette? = null
        private set

    /** Aplica/limpa a paleta musical (null = volta à cor dele). */
    fun applyMusicalPalette(palette: CoverPalette?) {
        musicalPalette = palette
        refreshMusicalAccent()
    }

    private fun refreshMusicalAccent() {
        val palette = musicalPalette
        if (appearance.colorMode == Appearance.COLOR_MUSICAL &&
            palette != null
        ) {
            accent = palette.accent
            accentSoft = ColorMath.lighten(palette.accent, 0.35f)
            accentDeep = ColorMath.darken(palette.vibrant, 0.25f)
            onAccent = ColorMath.onColor(palette.accent)
        } else {
            accent = baseAccent
            accentSoft = baseAccentSoft
            accentDeep = baseAccentDeep
            onAccent = baseOnAccent
        }
    }

    fun applyAppearance(value: Appearance) {
        appearance = value.normalized()
        // 2.5.2: a cor do aplicativo manda (vermelho/preto padrão,
        // multicolorido só como opção). A paleta antiga continua
        // guardada para compatibilidade com temas/backup.
        val option = AppColors.byId(appearance.colorMode)
        if (appearance.colorMode == Appearance.COLOR_CUSTOM &&
            appearance.accentCustom != 0
        ) {
            val c = appearance.accentCustom
            accent = c
            accentSoft = ColorMath.lighten(c, 0.35f)
            accentDeep = ColorMath.darken(c, 0.25f)
            onAccent = ColorMath.onColor(c)
        } else {
            accent = option.accent
            accentSoft = option.accentSoft
            accentDeep = option.accentDeep
            onAccent = if (option.multicolor) {
                0xFFFFFFFF.toInt()
            } else {
                ColorMath.onColor(option.accent)
            }
        }
        baseAccent = accent
        baseAccentSoft = accentSoft
        baseAccentDeep = accentDeep
        baseOnAccent = onAccent
        refreshMusicalAccent()
    }

    /** Aplica tema/fundo/aparência salvos (antes de montar cada tela). */
    fun applySavedTheme(context: Context): Palette {
        appContext = context.applicationContext
        val prefs = try {
            context.applicationContext
                .getSharedPreferences("sol_player_settings", Context.MODE_PRIVATE)
        } catch (ignored: Exception) { null }
        applyBackground(backgroundById(prefs?.getString("background_id", "preto")))
        val palette = applyPalette(paletteById(prefs?.getString("theme_id", "vermelho")))
        applyAppearance(AppearanceStore.load(context))
        refreshWallpaper(context)
        return palette
    }

    // Fundo com foto (2.12.0): bitmap resolvido uma vez por
    // aparência salva; screenBackground só embrulha a base.
    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var wallpaperBitmap: android.graphics.Bitmap? = null
    @Volatile
    private var wallpaperBitmapId: String = ""

    /** Recarrega (ou limpa) a foto de fundo da aparência atual. */
    fun refreshWallpaper(context: Context) {
        appContext = context.applicationContext
        val id = appearance.wallpaperId
        wallpaperBitmap = if (id.isBlank()) {
            null
        } else {
            WallpaperStore.bitmap(context, id)
        }
        wallpaperBitmapId = if (wallpaperBitmap != null) id else ""
    }

    /** Foto de fundo ativa e decodificada? */
    fun wallpaperActive(): Boolean =
        appearance.hasWallpaper && wallpaperBitmap != null &&
            wallpaperBitmapId == appearance.wallpaperId

    /**
     * Embrulha um fundo base com a foto escolhida (opacidade,
     * véu de legibilidade e holofote). Sem foto, devolve a base
     * intacta — vermelho/preto padrão continua igual.
     */
    fun withWallpaper(
        base: android.graphics.drawable.Drawable,
        veilColor: Int = bg,
        strength: Float = 1f
    ): android.graphics.drawable.Drawable {
        // Aparência pode ter mudado sem refresh (prévia): resolve
        // na hora se o id não bate com o bitmap guardado.
        if (appearance.hasWallpaper &&
            wallpaperBitmapId != appearance.wallpaperId
        ) {
            appContext?.let { refreshWallpaper(it) }
        }
        val bitmap = wallpaperBitmap ?: return base
        if (!appearance.hasWallpaper) return base
        return WallpaperDrawable(
            base, bitmap, appearance.wallpaperOpacity,
            appearance.wallpaperSpotlight, veilColor, strength
        )
    }

    fun applyPalette(palette: Palette): Palette {
        // Paleta antiga só como registro de compatibilidade; quem
        // manda na cor visível é o colorMode (2.5.0).
        currentPalette = palette
        return palette
    }
    var textPrimary = 0xFFF7F7FA.toInt()
        private set
    var textSecondary = 0xFFA6A6B3.toInt()
        private set
    var textHint = 0xFF74747F.toInt()
        private set
    var danger = 0xFFFF7A7A.toInt()
        private set

    // ---------------------------------------------------------------- medidas (dp)
    const val PAGE_PADDING = 20
    const val GAP_S = 8
    const val GAP_M = 12
    const val GAP_L = 16
    const val GAP_XL = 24
    const val RADIUS_CARD = 18
    const val RADIUS_COVER = 14
    const val RADIUS_PILL = 999
    const val TOUCH = 48

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- fundos

    /**
     * Fundo repaginado (1.9.0): gradiente do tema + brilho radial da cor
     * de destaque no topo, conversando com o sol dourado do ícone.
     */
    fun screenBackground(): android.graphics.drawable.Drawable =
        withWallpaper(NeoUi.background())

    /**
     * Contorno em degradê (cor clara -> cor profunda do tema) ao
     * redor de um preenchimento, como a moldura da capa do player
     * e os cartões das ilustrações. Camada externa em degradê +
     * interna recuada pela espessura do contorno.
     */
    fun gradientBorder(
        context: Context,
        radiusDp: Int,
        fill: Int,
        strokeDp: Float = 1.5f,
        soft: Int = accentSoft,
        deep: Int = accentDeep
    ): android.graphics.drawable.Drawable =
        NeoUi.glass(context, radiusDp, fill, accent, strokeDp)

    fun rounded(
        context: Context,
        color: Int,
        radiusDp: Int,
        strokeColor: Int = 0,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radiusDp).toFloat()
        if (strokeColor != 0) setStroke(dp(context, strokeDp), strokeColor)
    }

    /**
     * Card padrão repaginado: gradiente diagonal sutil + borda fina.
     * Respeita o estilo escolhido (arredondado/quadrado/vidro).
     */
    fun card(context: Context, radiusDp: Int = -1): android.graphics.drawable.Drawable {
        val radius = if (radiusDp >= 0) radiusDp else appearance.cardRadiusDp
        val glass = appearance.glassCards
        return NeoUi.glass(
            context, radius, surface, accent,
            strokeDp = if (glass) 1.4f else 1.15f,
            fillAlpha = if (glass) 0x8C else 0xE8,
            glassy = glass
        )
    }

    fun cardElevated(context: Context, radiusDp: Int = -1): android.graphics.drawable.Drawable {
        val radius = if (radiusDp >= 0) radiusDp else appearance.cardRadiusDp
        val glass = appearance.glassCards
        return NeoUi.glass(
            context, radius, surface2, accent, 1.35f,
            if (glass) 0x99 else 0xF0, glassy = glass
        )
    }

    /** Cartão com contorno tracejado (Salvar meu tema, 2.2.0). */
    fun dashed(
        context: Context, color: Int, radiusDp: Int, strokeColor: Int
    ): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radiusDp).toFloat()
        setStroke(
            dp(context, 2), strokeColor,
            dp(context, 7).toFloat(), dp(context, 5).toFloat()
        )
    }

    /** Fundo de vidro com brilho da cor do tema (2.2.0). */
    fun glassBackground(
        context: Context, accentColor: Int, bgColor: Int, surfaceColor: Int
    ): android.graphics.drawable.Drawable {
        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorMath.lighten(surfaceColor, 0.10f), bgColor,
                ColorMath.darken(bgColor, 0.12f)
            )
        )
        val glow = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                withAlpha(accentColor, 0x38),
                withAlpha(accentColor, 0x00)
            )
        )
        return android.graphics.drawable.LayerDrawable(arrayOf(base, glow))
    }

    fun onColor(color: Int): Int = ColorMath.onColor(color)

    /** Pill âmbar com leve gradiente (botão primário / play). */
    fun accentPill(context: Context): android.graphics.drawable.Drawable =
        NeoUi.pill(context, true)

    fun accentCircle(): android.graphics.drawable.Drawable {
        val density = android.content.res.Resources.getSystem()
            .displayMetrics.density
        return NeoCircleDrawable(
            true, surface2, NeoUi.gradientColors(accent), 1.6f * density
        )
    }

    /** Ripple âmbar translúcido sobre um fundo. */
    fun ripple(background: android.graphics.drawable.Drawable): RippleDrawable =
        RippleDrawable(
            ColorStateList.valueOf(withAlpha(accent, 0x33)),
            background,
            null
        )

    /** Recorta a view em cantos arredondados (capas/thumbnails). */
    fun clipRounded(view: View, radiusDp: Int) {
        val radius = dp(view.context, radiusDp).toFloat()
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radius)
            }
        }
    }

    /** Recorta a view em círculo de verdade (perfil, 2.5.0). */
    fun clipCircle(view: View) {
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setOval(0, 0, v.width, v.height)
            }
        }
    }

    /**
     * Como a capa preenche o espaço (1.9.1, 2.5.2): sempre
     * proporcional. Cortar/Desfocado preenchem com recorte
     * central; Inteira mostra a imagem toda sobre fundo
     * derivado das bordas dela. [forceCrop] é para espaços
     * fixos como mini player e miniaturas quadradas.
     */
    fun coverScaleType(
        forceCrop: Boolean = false
    ): ImageView.ScaleType =
        CoverDisplay.scaleType(appearance.coverFill, forceCrop)

    /**
     * Coloca a capa numa ImageView sem esticar (2.5.2). No modo
     * Inteira, o fundo atrás da imagem inteira vem das bordas
     * da própria arte, sem faixa preta nem oval fantasma; nos
     * demais, recorte central proporcional preenchendo tudo.
     */
    fun applyCoverBitmap(
        view: ImageView,
        bitmap: android.graphics.Bitmap,
        forceCrop: Boolean = false
    ) {
        view.imageTintList = null
        view.clearColorFilter()
        view.setPadding(0, 0, 0, 0)
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        view.background = rounded(
            view.context, surface3, appearance.coverRadiusDp
        )
        view.foreground = NeoUi.glass(
            view.context, appearance.coverRadiusDp,
            surface, accent, 1.1f, fillAlpha = 0
        )
        view.setImageBitmap(bitmap)
        view.invalidateOutline()
    }

    /**
     * Recorta a capa respeitando o estilo dos cartões (2.8.0):
     * "mais quadrado" deixa os cantos da capa quadrados também
     * (antes um piso de 16dp forçava tudo arredondado).
     */
    fun clipCover(view: View, defaultRadiusDp: Int = RADIUS_COVER) {
        val radius = if (appearance.cardStyle == Appearance.CARD_SQUARE) {
            minOf(defaultRadiusDp, 6)
        } else {
            maxOf(defaultRadiusDp, NeoSpec.COVER_RADIUS_DP)
        }
        clipRounded(view, radius)
        // A primeira capa da grade nascia medida fora da tela e
        // ficava com os cantos retos até ser redesenhada.
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.invalidateOutline()
        }
    }

    // ---------------------------------------------------------------- textos

    fun title(context: Context, text: String, sizeSp: Float = 26f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(textPrimary)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = -0.01f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

    fun sectionTitle(context: Context, text: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 17f
            setTextColor(textPrimary)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }

    fun body(context: Context, text: String, sizeSp: Float = 15f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(textPrimary)
        }

    fun caption(context: Context, text: String, sizeSp: Float = 12.5f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(textSecondary)
        }

    fun badge(
        context: Context,
        text: String,
        bgColor: Int = surface3,
        fgColor: Int = textSecondary,
        bold: Boolean = false
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = 11f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setTextColor(fgColor)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = rounded(context, bgColor, RADIUS_PILL)
        setPadding(dp(context, 9), dp(context, 3), dp(context, 9), dp(context, 3))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(context, 6) }
    }

    // ---------------------------------------------------------------- botões

    /**
     * Regra anti-quebra (1.4.2, prints do Fabricio com fonte do sistema
     * grande): botão é sempre 1 linha com reticências, sem largura mínima
     * do tema e com padding enxuto — a palavra nunca parte no meio.
     */
    fun noBreak(button: Button): Button = button.apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        minWidth = 0
        minimumWidth = 0
    }

    fun primaryButton(context: Context, label: String, onClick: () -> Unit): Button =
        noBreak(Button(context).apply {
            text = label
            textSize = 13.5f
            isAllCaps = false
            // 2.11.0: texto legivel sobre qualquer cor escolhida
            // (ambar/turquesa com branco ficava ilegivel).
            setTextColor(onAccent)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = ripple(accentPill(context))
            minHeight = dp(context, TOUCH)
            setPadding(dp(context, 14), 0, dp(context, 14), 0)
            setOnClickListener { onClick() }
        })

    /** Botão destrutivo (excluir) em vermelho, 2.13.0. */
    fun dangerButton(context: Context, label: String, onClick: () -> Unit): Button =
        noBreak(Button(context).apply {
            text = label
            textSize = 14.5f
            isAllCaps = false
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = ripple(rounded(context, danger, RADIUS_PILL))
            minHeight = dp(context, TOUCH)
            setPadding(dp(context, 14), 0, dp(context, 14), 0)
            setOnClickListener { onClick() }
        })

    fun secondaryButton(
        context: Context,
        label: String,
        accentText: Boolean = false,
        onClick: () -> Unit
    ): Button = noBreak(Button(context).apply {
        text = label
        textSize = 13.5f
        isAllCaps = false
        setTextColor(if (accentText) accent else textPrimary)
        if (accentText) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        background = ripple(NeoUi.pill(context, false))
        minHeight = dp(context, TOUCH)
        setPadding(dp(context, 14), 0, dp(context, 14), 0)
        setOnClickListener { onClick() }
    })

    /** Chip selecionável (abas/canais). */
    fun chip(context: Context, label: String, selected: Boolean, onClick: () -> Unit): Button =
        noBreak(Button(context).apply {
            text = label
            textSize = 13.5f
            isAllCaps = false
            minHeight = dp(context, 42)
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
            if (selected) {
                setTextColor(onAccent)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                background = ripple(accentPill(context))
            } else {
                setTextColor(textSecondary)
                background = ripple(NeoUi.pill(context, false))
            }
            setOnClickListener { onClick() }
        })

    fun iconButton(
        context: Context,
        iconRes: Int,
        description: String,
        tint: Int = textPrimary,
        filled: Boolean = true,
        onClick: () -> Unit
    ): ImageButton = ImageButton(context).apply {
        setImageResource(iconRes)
        contentDescription = description
        setColorFilter(tint)
        background = if (filled) {
            ripple(NeoUi.circle(context, false))
        } else {
            ripple(rounded(context, Color.TRANSPARENT, RADIUS_PILL))
        }
        val pad = dp(context, 12)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(dp(context, TOUCH), dp(context, TOUCH))
        setOnClickListener { onClick() }
    }

    /** Campo de texto no visual do app (busca/diálogos). */
    fun styleInput(input: EditText) {
        val ctx = input.context
        input.setTextColor(textPrimary)
        input.setHintTextColor(textHint)
        input.textSize = 15f
        input.background = NeoUi.pill(ctx, false)
        input.setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 12))
    }

    // ------------------------------------------------- conveniências 1.4.0

    fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    /** rounded sem Context (densidade do sistema) para código programático. */
    fun rounded(color: Int, radiusDp: Int, strokeColor: Int = 0): GradientDrawable {
        val density = android.content.res.Resources.getSystem().displayMetrics.density
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * density
            if (strokeColor != 0) setStroke(density.toInt().coerceAtLeast(1), strokeColor)
        }
    }

    /** Pill de destaque com cores próprias (área Baixar, 1.16.0). */
    fun pillWith(
        soft: Int, main: Int, deep: Int
    ): android.graphics.drawable.Drawable {
        val density = android.content.res.Resources.getSystem()
            .displayMetrics.density
        return NeoPillDrawable(
            true, surface2, NeoUi.gradientColors(main), 1.2f * density
        )
    }

    /**
     * Cores efetivas da área Baixar (1.16.0): próprias quando ele
     * escolheu, senão as do aplicativo — sem mexer no tema global,
     * para a cor do Baixar não vazar para as outras telas.
     */
    /**
     * Cor musical ligada com paleta da capa valendo? (2.11.0)
     * Quando vale, ela tinge tambem o Baixar inteiro — cor
     * propria antiga do Baixar e o ambar do fundo Claro nao
     * podem esconder a paleta. Puro/testavel pela decisao.
     */
    fun musicalActive(): Boolean =
        appearance.colorMode == Appearance.COLOR_MUSICAL &&
            musicalPalette != null

    fun downloadColors(download: DownloadAppearance): DownloadColors {
        val d = download.normalized()
        // 2.11.0: Cor musical manda no destaque do Baixar.
        val musical = musicalActive()
        // 2.12.0: foto de fundo manda no fundo do Baixar inteiro.
        // Fundo próprio claro/vidro do Baixar sairia de cena e o
        // texto escuro do claro ficaria ilegível sobre a foto;
        // com foto, o Baixar usa as cores do aplicativo (a cor
        // própria de destaque continua valendo, salvo Cor musical).
        if (appearance.hasWallpaper) {
            val accentMain = if (musical || d.accentCustom == 0) {
                accent
            } else {
                d.accentCustom
            }
            return DownloadColors(
                accent = accentMain,
                accentSoft = if (!musical && d.accentCustom != 0) {
                    ColorMath.lighten(accentMain, 0.35f)
                } else {
                    accentSoft
                },
                accentDeep = if (!musical && d.accentCustom != 0) {
                    ColorMath.darken(accentMain, 0.25f)
                } else {
                    accentDeep
                },
                onAccent = if (!musical && d.accentCustom != 0) {
                    ColorMath.onColor(accentMain)
                } else {
                    onAccent
                },
                bg = bg, bgTop = bgTop, bgWarm = bgWarm,
                surface = surface, surface2 = surface2,
                surface3 = surface3,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                textHint = textHint,
                borderSoft = borderSoft
            )
        }
        if (d.backgroundId ==
            DownloadAppearance.BACKGROUND_CLARO
        ) {
            // Fundo claro só da área Baixar (preset Claro): cartões
            // claros e texto escuro, sem tocar no tema global.
            val accentMain = when {
                musical -> accent
                d.accentCustom != 0 -> d.accentCustom
                else -> 0xFFB45309.toInt()
            }
            return DownloadColors(
                accent = accentMain,
                accentSoft = ColorMath.lighten(accentMain, 0.35f),
                accentDeep = ColorMath.darken(accentMain, 0.25f),
                onAccent = ColorMath.onColor(accentMain),
                bg = 0xFFF4F1EA.toInt(),
                bgTop = 0xFFFBF8F1.toInt(),
                bgWarm = 0xFFEDE6DA.toInt(),
                surface = 0xFFFFFFFF.toInt(),
                surface2 = 0xFFF7F2E8.toInt(),
                surface3 = 0xFFE7DFCF.toInt(),
                textPrimary = 0xFF1C1917.toInt(),
                textSecondary = 0xFF5C554B.toInt(),
                textHint = 0xFF8A8175.toInt(),
                borderSoft = 0x22000000.toInt()
            )
        }
        if (d.backgroundId ==
            DownloadAppearance.BACKGROUND_VIDRO
        ) {
            // Fundo do preset Vidro: gradiente colorido suave
            // (azul/roxo) atrás dos cartões translúcidos. Não é
            // desfoque real do conteúdo — o Android não desfoca o
            // que está atrás do cartão sem custo alto; a
            // translucidez do cartão vidro sobre o gradiente é a
            // aproximação contida.
            val accentMain = if (musical || d.accentCustom == 0) {
                accent
            } else {
                d.accentCustom
            }
            return DownloadColors(
                accent = accentMain,
                accentSoft = ColorMath.lighten(accentMain, 0.35f),
                accentDeep = ColorMath.darken(accentMain, 0.25f),
                onAccent = ColorMath.onColor(accentMain),
                bg = if (musical) {
                    musicalPalette!!.dark
                } else {
                    0xFF141126.toInt()
                },
                bgTop = if (musical) {
                    musicalPalette!!.surface
                } else {
                    0xFF1D2B4D.toInt()
                },
                bgWarm = if (musical) {
                    musicalPalette!!.dark
                } else {
                    0xFF2A1538.toInt()
                },
                surface = if (musical) {
                    musicalPalette!!.surface
                } else {
                    0xFF232040.toInt()
                },
                surface2 = if (musical) {
                    ColorMath.lighten(musicalPalette!!.surface, 0.08f)
                } else {
                    0xFF2C2850.toInt()
                },
                surface3 = if (musical) {
                    ColorMath.lighten(musicalPalette!!.surface, 0.16f)
                } else {
                    0xFF3A3566.toInt()
                },
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                textHint = textHint,
                borderSoft = borderSoft
            )
        }
        val own = if (d.backgroundId.isEmpty()) null
            else backgroundById(d.backgroundId)
        val accentMain = if (musical || d.accentCustom == 0) {
            accent
        } else {
            d.accentCustom
        }
        return DownloadColors(
            accent = accentMain,
            accentSoft = if (!musical && d.accentCustom != 0) {
                ColorMath.lighten(accentMain, 0.35f)
            } else {
                accentSoft
            },
            accentDeep = if (!musical && d.accentCustom != 0) {
                ColorMath.darken(accentMain, 0.25f)
            } else {
                accentDeep
            },
            onAccent = if (!musical && d.accentCustom != 0) {
                ColorMath.onColor(accentMain)
            } else {
                onAccent
            },
            bg = own?.bg ?: bg,
            bgTop = own?.bgTop ?: bgTop,
            bgWarm = own?.bgWarm ?: bgWarm,
            surface = own?.surface ?: surface,
            surface2 = own?.surface2 ?: surface2,
            surface3 = own?.surface3 ?: surface3,
            // Fundo próprio escuro com app claro (e vice-versa):
            // o texto segue a claridade do fundo efetivo.
            textPrimary = when {
                own == null -> textPrimary
                ColorMath.luminance(own.bg) > 0.5f -> 0xFF1C1917.toInt()
                else -> 0xFFF7F7FA.toInt()
            },
            textSecondary = when {
                own == null -> textSecondary
                ColorMath.luminance(own.bg) > 0.5f -> 0xFF5C554B.toInt()
                else -> 0xFFA6A6B3.toInt()
            },
            textHint = when {
                own == null -> textHint
                ColorMath.luminance(own.bg) > 0.5f -> 0xFF8A8175.toInt()
                else -> 0xFF74747F.toInt()
            },
            borderSoft = when {
                own == null -> borderSoft
                ColorMath.luminance(own.bg) > 0.5f -> 0x22000000.toInt()
                else -> 0x22FFFFFF.toInt()
            }
        )
    }

    /** Fundo de tela com cores próprias (área Baixar). */
    fun screenBackgroundWith(
        colors: DownloadColors
    ): android.graphics.drawable.Drawable = withWallpaper(
        NeoUi.background(
            colors.accent, colors.bg, colors.bgTop, colors.bgWarm
        ),
        veilColor = colors.bg
    )

    /**
     * Cartão da área Baixar conforme o estilo escolhido (1.16.0).
     * "Seguir o aplicativo" reproduz o cartão global (inclusive o
     * vidro da Aparência principal); sem cartão devolve null.
     */
    fun downloadCard(
        context: Context,
        download: DownloadAppearance,
        colors: DownloadColors,
        radiusDp: Int = -1
    ): android.graphics.drawable.Drawable? {
        val d = download.normalized()
        val radius = if (radiusDp >= 0) radiusDp else NeoSpec.CARD_RADIUS_DP
        return when (d.cardStyle) {
            DownloadAppearance.CARD_SEM -> null
            DownloadAppearance.CARD_CONTORNO -> NeoUi.glass(
                context, radius, colors.bg, colors.accent, 1.1f, 0x26
            )
            DownloadAppearance.CARD_VIDRO -> NeoUi.glass(
                context, radius, colors.surface, colors.accent, 1.35f,
                0x8C, glassy = true
            )
            DownloadAppearance.CARD_SOLIDO -> NeoUi.glass(
                context, radius, colors.surface, colors.accent, 1.25f, 0xF5
            )
            // "Seguir o aplicativo" segue de verdade: raio e
            // vidro da Personalizacao geral (2.11.0; antes era
            // quase igual ao Cartao solido).
            else -> NeoUi.glass(
                context,
                if (radiusDp >= 0) radiusDp
                else appearance.cardRadiusDp,
                colors.surface, colors.accent, 1.25f,
                if (appearance.glassCards) 0x8C else 0xE8,
                glassy = appearance.glassCards
            )
        }
    }

    fun input(context: Context, hintText: String): EditText = EditText(context).apply {
        hint = hintText
        isSingleLine = true
        styleInput(this)
    }

    fun primaryButton(context: Context, label: String): Button =
        primaryButton(context, label) {}

    fun secondaryButton(context: Context, label: String): Button =
        secondaryButton(context, label, false) {}

    fun sectionTitle(context: Context, text: String, sizeSp: Float): TextView =
        sectionTitle(context, text).apply { textSize = sizeSp }

    fun body(context: Context, text: String, sizeSp: Float, bold: Boolean): TextView =
        body(context, text, sizeSp).apply {
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

    fun iconButton(
        context: Context,
        iconRes: Int,
        tint: Int,
        sizeDp: Int,
        padDp: Int
    ): ImageButton = ImageButton(context).apply {
        setImageResource(iconRes)
        setColorFilter(tint)
        background = ripple(NeoUi.pill(context, false))
        val pad = dp(context, padDp)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
    }

    fun divider(context: Context): View = View(context).apply {
        setBackgroundColor(borderSoft)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)
        )
    }
}
