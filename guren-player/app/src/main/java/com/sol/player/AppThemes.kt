package com.sol.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Temas do aplicativo inteiro (2.1.0).
 *
 * Um tema captura o conjunto completo de aparência: paleta e fundo
 * globais + Aparência principal + Aparência do Baixar (que mora
 * dentro de [Appearance.download]). Os 14 temas prontos nasceram
 * como visuais da área Baixar (1.15–1.16) e agora definem também o
 * resto do app de forma coerente; os temas personalizados do
 * Fabricio guardam o visual dele com o nome que ele escolher.
 *
 * Modelo puro/testável; valores desconhecidos caem nos padrões em
 * [ThemeSnapshot.normalized] e tema danificado no backup é pulado
 * sem derrubar a restauração.
 */
data class ThemeSnapshot(
    val paletteId: String = "vermelho",
    val backgroundId: String = "preto",
    val appearance: Appearance = Appearance()
) {
    fun normalized(): ThemeSnapshot = ThemeSnapshot(
        paletteId = SolTheme.paletteById(paletteId).id,
        backgroundId = SolTheme.backgroundById(backgroundId).id,
        appearance = appearance.normalized()
    )

    /**
     * Mesmo visual, ignorando o rótulo do tema do Baixar: ajustar
     * uma opção e voltar exatamente ao que era continua sendo o
     * mesmo tema em uso.
     */
    fun sameVisualAs(other: ThemeSnapshot): Boolean {
        val a = normalized()
        val b = other.normalized()
        fun strip(s: ThemeSnapshot): ThemeSnapshot = s.copy(
            appearance = s.appearance.copy(
                downloadTheme = Appearance.DOWNLOAD_CLASSIC,
                download = s.appearance.effectiveDownload()
                    .copy(preset = DownloadAppearance.PERSONALIZADO)
            )
        )
        return strip(a) == strip(b)
    }
}

/** Tema personalizado salvo pelo Fabricio, com o nome dele. */
data class SavedTheme(
    val id: String,
    val name: String,
    val snapshot: ThemeSnapshot,
    val updatedAtMs: Long = 0L
) {
    fun normalized(): SavedTheme = copy(
        id = id.trim(),
        name = AppThemes.cleanName(name),
        snapshot = snapshot.normalized()
    )

    val isValid: Boolean
        get() = id.isNotBlank() && name.isNotBlank()
}

object AppThemes {

    /** Limite prático generoso de temas personalizados salvos. */
    const val MAX_SAVED = 40
    const val MAX_NAME = 40

    fun cleanName(name: String): String =
        name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).trim()

    // ------------------------------------------------------------ prontos

    /** Identidade de cor de cada tema pronto (2.2.0). */
    data class ThemeIdentity(
        val paletteId: String,
        val backgroundId: String,
        val accentCustom: Int = 0,
        val colorMode: String = Appearance.COLOR_MULTICOLOR
    )

    /**
     * 2.2.0: cada tema pronto tem cor própria, como nas
     * ilustrações aprovadas. Na 2.1.0 os temas estruturais
     * preservavam a cor atual e o Baixar podia guardar cor/fundo
     * próprios antigos (ex.: magenta), então aplicar um tema
     * mudava o resto do app e o Baixar ficava divergente. Agora
     * aplicar qualquer tema define paleta, fundo e destaque do
     * app inteiro e o Baixar segue o aplicativo — só diverge de
     * novo se ele personalizar depois, virando personalizado.
     */
    fun presetIdentity(id: String): ThemeIdentity = when (id) {
        Appearance.DOWNLOAD_LIST ->
            ThemeIdentity("lavanda", "roxo", 0xFF9D6BFF.toInt(), Appearance.COLOR_PURPLE)
        Appearance.DOWNLOAD_BANNER ->
            ThemeIdentity("laranja", "grafite", 0, Appearance.COLOR_ORANGE)
        Appearance.DOWNLOAD_GRID ->
            ThemeIdentity("azul", "azulado", 0, Appearance.COLOR_BLUE)
        DownloadAppearance.PRESET_STREAMING ->
            ThemeIdentity("verde", "verde", 0, Appearance.COLOR_GREEN)
        DownloadAppearance.PRESET_COMPACTO ->
            ThemeIdentity("azul", "grafite", 0xFF4DA3FF.toInt(), Appearance.COLOR_BLUE)
        DownloadAppearance.PRESET_FOCO_CAPA ->
            ThemeIdentity("rosa", "roxo", 0xFFFF5E9C.toInt(), Appearance.COLOR_CUSTOM)
        DownloadAppearance.PRESET_CINEMA ->
            ThemeIdentity("azul", "preto", 0xFF4DA3FF.toInt(), Appearance.COLOR_BLUE)
        DownloadAppearance.PRESET_EDITORIAL ->
            ThemeIdentity("coral", "grafite", 0xFFFF6B5E.toInt(), Appearance.COLOR_RED)
        DownloadAppearance.PRESET_GALERIA ->
            ThemeIdentity("menta", "verde", 0, Appearance.COLOR_GREEN)
        DownloadAppearance.PRESET_CLARO ->
            ThemeIdentity(
                "dourado", DownloadAppearance.BACKGROUND_CLARO,
                0xFFB45309.toInt(), Appearance.COLOR_AMBER
            )
        DownloadAppearance.PRESET_NEON ->
            ThemeIdentity("roxo", "preto", 0xFF9D6BFF.toInt(), Appearance.COLOR_PURPLE)
        DownloadAppearance.PRESET_POSTER ->
            ThemeIdentity("vermelho", "preto", 0xFFFF5252.toInt(), Appearance.COLOR_RED)
        DownloadAppearance.PRESET_VIDRO ->
            ThemeIdentity(
                "turquesa", DownloadAppearance.BACKGROUND_VIDRO,
                0xFF2AD4C4.toInt(), Appearance.COLOR_TURQUOISE
            )
        else -> ThemeIdentity("ambar", "grafite", 0, Appearance.COLOR_MULTICOLOR)
    }

    /** Cores efetivas da biblioteca e do Baixar num snapshot. */
    data class EffectiveColors(
        val libraryAccent: Int,
        val libraryBackground: Int,
        val librarySurface: Int,
        val libraryText: Int,
        val downloadAccent: Int,
        val downloadBackground: Int,
        val downloadSurface: Int,
        val downloadText: Int
    )

    fun effectiveColors(snapshot: ThemeSnapshot): EffectiveColors {
        val s = snapshot.normalized()
        val palette = SolTheme.paletteById(s.paletteId)
        val background = SolTheme.backgroundById(s.backgroundId)
        val dl = s.appearance.effectiveDownload()
        val dlBackground = if (dl.backgroundId.isEmpty()) {
            background
        } else {
            SolTheme.backgroundById(dl.backgroundId)
        }
        // 2.5.0: a cor efetiva vem do modo de cor escolhido
        // (vermelho/preto padrão; multicolorido só como opção).
        val libraryAccent = AppColors.accentOf(s.appearance)
        fun textFor(bg: Int): Int =
            if (ColorMath.luminance(bg) > 0.5f) {
                0xFF1C1917.toInt()
            } else {
                0xFFF7F7FA.toInt()
            }
        return EffectiveColors(
            libraryAccent = libraryAccent,
            libraryBackground = background.bg,
            librarySurface = background.surface,
            libraryText = textFor(background.bg),
            downloadAccent = if (dl.accentCustom != 0) {
                dl.accentCustom
            } else {
                libraryAccent
            },
            downloadBackground = dlBackground.bg,
            downloadSurface = dlBackground.surface,
            downloadText = textFor(dlBackground.bg)
        )
    }

    /**
     * Tema pronto completo a partir do visual atual. A estrutura
     * (biblioteca, cartões, capas, Baixar) e a identidade de cor
     * são do tema; o tamanho da letra e as animações dele são
     * preservados — tema não pode deixar o texto menor do que
     * ele configurou. O Baixar sempre segue o aplicativo ao
     * aplicar, sem resíduo de cor/fundo próprios anteriores.
     */
    fun presetSnapshot(id: String, current: ThemeSnapshot): ThemeSnapshot {
        val cur = current.normalized()
        val a = cur.appearance
        val identity = presetIdentity(id)
        val download = DownloadAppearance.presetFor(id).copy(
            accentCustom = 0,
            backgroundId = ""
        )
        fun themed(
            cardStyle: String,
            coverShape: String,
            density: String,
            playerStyle: String,
            libraryLayout: String
        ): ThemeSnapshot = ThemeSnapshot(
            paletteId = identity.paletteId,
            backgroundId = identity.backgroundId,
            appearance = Appearance(
                colorMode = identity.colorMode,
                accentCustom = identity.accentCustom,
                cardStyle = cardStyle,
                coverShape = coverShape,
                coverFill = Appearance.FILL_CROP,
                density = density,
                fontSize = a.fontSize,
                playerStyle = playerStyle,
                libraryLayout = libraryLayout,
                animations = a.animations,
                outlines = a.outlines,
                // Tema pronto antigo não apaga a foto dele.
                wallpaperId = a.wallpaperId,
                wallpaperOpacity = a.wallpaperOpacity,
                wallpaperSpotlight = a.wallpaperSpotlight,
                beatVisualizer = a.beatVisualizer,
                beatStyle = a.beatStyle,
                download = download
            )
        ).normalized()

        return when (id) {
            Appearance.DOWNLOAD_LIST -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_ROUNDED,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_LIST
            )
            Appearance.DOWNLOAD_BANNER -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_ROUNDED,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            Appearance.DOWNLOAD_GRID -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            DownloadAppearance.PRESET_STREAMING -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_CLASSIC, Appearance.LAYOUT_LIST
            )
            DownloadAppearance.PRESET_COMPACTO -> themed(
                Appearance.CARD_SQUARE, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMPACT,
                Appearance.PLAYER_CLASSIC, Appearance.LAYOUT_LIST
            )
            DownloadAppearance.PRESET_FOCO_CAPA -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            DownloadAppearance.PRESET_CINEMA -> themed(
                Appearance.CARD_GLASS, Appearance.COVER_ROUNDED,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            DownloadAppearance.PRESET_EDITORIAL -> themed(
                Appearance.CARD_SQUARE, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_LIST
            )
            DownloadAppearance.PRESET_GALERIA -> themed(
                Appearance.CARD_SQUARE, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMPACT,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            DownloadAppearance.PRESET_CLARO -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_CIRCLE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_LIST
            )
            DownloadAppearance.PRESET_NEON -> themed(
                Appearance.CARD_GLASS, Appearance.COVER_SQUARE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            DownloadAppearance.PRESET_POSTER -> themed(
                Appearance.CARD_SQUARE, Appearance.COVER_ROUNDED,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            DownloadAppearance.PRESET_VIDRO -> themed(
                Appearance.CARD_GLASS, Appearance.COVER_CIRCLE,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
            else -> themed(
                Appearance.CARD_ROUNDED, Appearance.COVER_ROUNDED,
                Appearance.DENSITY_COMFORTABLE,
                Appearance.PLAYER_IMMERSIVE, Appearance.LAYOUT_GRID
            )
        }
    }

    /**
     * Reparo da 2.2.0: quem estava num tema aplicado na 2.1.0 e
     * ficou com o Baixar divergente volta a ter as cores do tema
     * também no Baixar. Só as cores são reaplicadas — qualquer
     * outra personalização não salva continua exatamente como
     * está. Sem tema em uso (personalizado), nada muda.
     */
    fun repairedSnapshot(
        current: ThemeSnapshot,
        activeId: String,
        saved: List<SavedTheme>
    ): ThemeSnapshot {
        val cur = current.normalized()
        val target = when {
            activeId in DownloadAppearance.PRESET_IDS ->
                presetSnapshot(activeId, cur)
            else -> saved.firstOrNull { it.id == activeId }?.snapshot
                ?.normalized()
        } ?: return cur
        val targetDl = target.appearance.effectiveDownload()
        return cur.copy(
            paletteId = target.paletteId,
            backgroundId = target.backgroundId,
            appearance = cur.appearance.copy(
                colorMode = target.appearance.colorMode,
                accentCustom = target.appearance.accentCustom,
                download = cur.appearance.effectiveDownload().copy(
                    accentCustom = targetDl.accentCustom,
                    backgroundId = targetDl.backgroundId
                )
            )
        ).normalized()
    }

    /** Descrições dos temas prontos valendo para o app inteiro. */
    val PRESET_DESCRIPTIONS_WHOLE_APP: List<String> = listOf(
        "O visual das ilustrações no app inteiro: fundo profundo " +
            "com brilho âmbar, grade de capas com play sobre a " +
            "arte e Baixar em cartões horizontais.",
        "Lista limpa no app todo: cartões discretos, canais em " +
            "avatares redondos e botão redondo de baixar.",
        "Canal em destaque, cards largos no Baixar e player " +
            "imersivo com as cores da capa.",
        "Capas em grade na biblioteca e no Baixar, com botão de " +
            "baixar flutuante.",
        "Tipo streaming de música: capa quadrada, sem cartão e " +
            "quase nada de texto extra.",
        "Denso no app inteiro para caber mais: biblioteca e " +
            "Baixar compactos, botões diretos.",
        "A capa manda: grade de capas quadradas grandes na " +
            "biblioteca e no Baixar.",
        "Capas largas com título sobre a arte, cartões de vidro " +
            "e player imersivo.",
        "Cards largos, canal em destaque e player imersivo, " +
            "com respiro de revista.",
        "Só capas: grade compacta na biblioteca e no Baixar, " +
            "quase sem informação.",
        "Claro de verdade no app inteiro: fundo claro, lista " +
            "com capas redondas, cartões claros e texto escuro.",
        "Escuro com cartões limpos sem linha colorida e " +
            "selos em destaque, sem excesso.",
        "Capas verticais estilo pôster no Baixar e grade de " +
            "capas na biblioteca.",
        "Fundo gradiente colorido, grade de capas redondas e " +
            "cartões translúcidos tipo vidro no app inteiro."
    )

    // ------------------------------------------------- personalizados

    /** Nome livre: "Meu tema", "Meu tema (2)", "Meu tema (3)"... */
    fun uniqueName(themes: List<SavedTheme>, wanted: String): String {
        val base = cleanName(wanted).ifBlank { "Meu tema" }
        val taken = themes.map { it.name.lowercase() }.toSet()
        if (base.lowercase() !in taken) return base
        var n = 2
        while (true) {
            val suffix = " ($n)"
            val candidate = base.take(MAX_NAME - suffix.length)
                .trim() + suffix
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }

    fun nameTaken(
        themes: List<SavedTheme>, name: String, exceptId: String? = null
    ): Boolean = themes.any {
        it.id != exceptId &&
            it.name.equals(cleanName(name), ignoreCase = true)
    }

    /** Adiciona; null se o limite foi atingido ou o tema é inválido. */
    fun add(
        themes: List<SavedTheme>, theme: SavedTheme
    ): List<SavedTheme>? {
        val t = theme.normalized()
        if (!t.isValid || themes.size >= MAX_SAVED) return null
        if (themes.any { it.id == t.id }) return null
        return themes + t.copy(name = uniqueName(themes, t.name))
    }

    fun rename(
        themes: List<SavedTheme>, id: String, newName: String
    ): List<SavedTheme> {
        val clean = cleanName(newName)
        if (clean.isBlank()) return themes
        return themes.map {
            if (it.id == id) {
                it.copy(name = uniqueName(
                    themes.filterNot { t -> t.id == id }, clean
                ))
            } else {
                it
            }
        }
    }

    /** Duplica com id novo e nome livre ("X (cópia)"). */
    fun duplicate(
        themes: List<SavedTheme>, id: String, newId: String,
        nowMs: Long = 0L
    ): List<SavedTheme>? {
        val source = themes.firstOrNull { it.id == id } ?: return null
        return add(
            themes,
            source.copy(
                id = newId,
                name = uniqueName(themes, source.name + " (cópia)"),
                updatedAtMs = nowMs
            )
        )
    }

    fun delete(themes: List<SavedTheme>, id: String): List<SavedTheme> =
        themes.filterNot { it.id == id }

    /** Atualiza o tema salvo com o visual atual, mantendo nome/id. */
    fun update(
        themes: List<SavedTheme>, id: String,
        snapshot: ThemeSnapshot, nowMs: Long = 0L
    ): List<SavedTheme> = themes.map {
        if (it.id == id) {
            it.copy(snapshot = snapshot.normalized(), updatedAtMs = nowMs)
        } else {
            it
        }
    }

    /**
     * Mescla temas importados sem apagar os locais: mesmo id ou
     * mesmo nome, o local ganha; os demais entram até o limite.
     */
    fun merge(
        current: List<SavedTheme>, imported: List<SavedTheme>
    ): List<SavedTheme> {
        var result = current.map { it.normalized() }
            .filter { it.isValid }
        for (theme in imported) {
            val t = theme.normalized()
            if (!t.isValid) continue
            if (result.any { it.id == t.id }) continue
            if (nameTaken(result, t.name)) continue
            result = add(result, t) ?: break
        }
        return result
    }

    // ------------------------------------------------------------ JSON

    fun snapshotToJson(snapshot: ThemeSnapshot): JSONObject {
        val s = snapshot.normalized()
        val a = s.appearance
        val d = a.effectiveDownload()
        return JSONObject()
            .put("palette_id", s.paletteId)
            .put("background_id", s.backgroundId)
            .put("color_mode", a.colorMode)
            .put("accent_custom", a.accentCustom)
            .put("card_style", a.cardStyle)
            .put("cover_shape", a.coverShape)
            .put("cover_fill", a.coverFill)
            .put("density", a.density)
            .put("font_size", a.fontSize)
            .put("player_style", a.playerStyle)
            .put("library_layout", a.libraryLayout)
            .put("animations", a.animations)
            .put("outlines", a.outlines)
            .put("wallpaper_id", a.wallpaperId)
            .put("wallpaper_opacity", a.wallpaperOpacity)
            .put("wallpaper_spotlight", a.wallpaperSpotlight)
            .put("beat_visualizer", a.beatVisualizer)
            .put("beat_style", a.beatStyle)
            .put(
                "download", JSONObject()
                    .put("preset", d.preset)
                    .put("layout", d.layout)
                    .put("thumb_size", d.thumbSize)
                    .put("thumb_shape", d.thumbShape)
                    .put("card_style", d.cardStyle)
                    .put("density", d.density)
                    .put("actions", d.actions)
                    .put("title_lines", d.titleLines)
                    .put("show_meta", d.showMeta)
                    .put("show_duration", d.showDuration)
                    .put("show_badges", d.showBadges)
                    .put("show_banner", d.showBanner)
                    .put("title_over_thumb", d.titleOverThumb)
                    .put("show_big_title", d.showBigTitle)
                    .put("show_back", d.showBack)
                    .put("channel_style", d.channelStyle)
                    .put("tabs_style", d.tabsStyle)
                    .put("search_on_top", d.searchOnTop)
                    .put("accent_custom", d.accentCustom)
                    .put("background_id", d.backgroundId)
            )
    }

    /** Null se o objeto não for um snapshot reconhecível. */
    fun snapshotFromJson(obj: JSONObject?): ThemeSnapshot? {
        if (obj == null) return null
        if (!obj.has("palette_id") && !obj.has("background_id") &&
            !obj.has("download")
        ) {
            return null
        }
        val dlObj = obj.optJSONObject("download")
        val fallback = DownloadAppearance.default()
        val download = if (dlObj == null) {
            fallback
        } else {
            DownloadAppearance(
                preset = dlObj.optString("preset", fallback.preset),
                layout = dlObj.optString("layout", fallback.layout),
                thumbSize = dlObj.optString(
                    "thumb_size", fallback.thumbSize
                ),
                thumbShape = dlObj.optString(
                    "thumb_shape", fallback.thumbShape
                ),
                cardStyle = dlObj.optString(
                    "card_style", fallback.cardStyle
                ),
                density = dlObj.optString("density", fallback.density),
                actions = dlObj.optString("actions", fallback.actions),
                titleLines = dlObj.optInt(
                    "title_lines", fallback.titleLines
                ),
                showMeta = dlObj.optBoolean("show_meta", fallback.showMeta),
                showDuration = dlObj.optBoolean(
                    "show_duration", fallback.showDuration
                ),
                showBadges = dlObj.optBoolean(
                    "show_badges", fallback.showBadges
                ),
                showBanner = dlObj.optBoolean(
                    "show_banner", fallback.showBanner
                ),
                titleOverThumb = dlObj.optBoolean(
                    "title_over_thumb", fallback.titleOverThumb
                ),
                showBigTitle = dlObj.optBoolean(
                    "show_big_title", fallback.showBigTitle
                ),
                showBack = dlObj.optBoolean("show_back", fallback.showBack),
                channelStyle = dlObj.optString(
                    "channel_style", fallback.channelStyle
                ),
                tabsStyle = dlObj.optString(
                    "tabs_style", fallback.tabsStyle
                ),
                searchOnTop = dlObj.optBoolean(
                    "search_on_top", fallback.searchOnTop
                ),
                accentCustom = dlObj.optInt(
                    "accent_custom", fallback.accentCustom
                ),
                backgroundId = dlObj.optString("background_id", "")
            )
        }
        val defaults = Appearance()
        return ThemeSnapshot(
            paletteId = obj.optString("palette_id", "ambar"),
            backgroundId = obj.optString("background_id", "grafite"),
            appearance = Appearance(
                // Tema salvo antes da 2.5.0 não tem color_mode:
                // ele foi montado no visual multicolorido, então
                // voltar para ele traz esse visual de volta.
                colorMode = obj.optString(
                    "color_mode", Appearance.COLOR_MULTICOLOR
                ),
                accentCustom = obj.optInt("accent_custom", 0),
                cardStyle = obj.optString("card_style", defaults.cardStyle),
                coverShape = obj.optString(
                    "cover_shape", defaults.coverShape
                ),
                coverFill = obj.optString("cover_fill", defaults.coverFill),
                density = obj.optString("density", defaults.density),
                fontSize = obj.optString("font_size", defaults.fontSize),
                playerStyle = obj.optString(
                    "player_style", defaults.playerStyle
                ),
                libraryLayout = obj.optString(
                    "library_layout", defaults.libraryLayout
                ),
                animations = obj.optBoolean("animations", true),
                // Tema salvo antes da 2.9.0: sem contornos.
                outlines = obj.optBoolean("outlines", false),
                // Tema salvo antes da 2.12.0: sem foto de fundo,
                // opacidade padrão e visual da batida ligado.
                wallpaperId = obj.optString("wallpaper_id", ""),
                wallpaperOpacity = obj.optInt(
                    "wallpaper_opacity",
                    Appearance.DEFAULT_WALLPAPER_OPACITY
                ),
                wallpaperSpotlight = obj.optBoolean(
                    "wallpaper_spotlight", false
                ),
                beatVisualizer = obj.optBoolean("beat_visualizer", true),
                beatStyle = obj.optString(
                    "beat_style", Appearance.BEAT_BARS
                ),
                download = download
            )
        ).normalized()
    }

    fun savedToJson(themes: List<SavedTheme>): JSONArray {
        val arr = JSONArray()
        themes.map { it.normalized() }.filter { it.isValid }
            .forEach { theme ->
                arr.put(
                    JSONObject()
                        .put("id", theme.id)
                        .put("name", theme.name)
                        .put("updated_at_ms", theme.updatedAtMs)
                        .put("snapshot", snapshotToJson(theme.snapshot))
                )
            }
        return arr
    }

    /**
     * Lê temas salvos tolerando lixo: item que não é objeto, sem
     * nome ou sem snapshot reconhecível é pulado, o resto entra.
     */
    fun savedFromJson(raw: Any?): List<SavedTheme> {
        val arr = when (raw) {
            is JSONArray -> raw
            is String -> try {
                JSONArray(raw)
            } catch (ignored: Exception) {
                return emptyList()
            }
            else -> return emptyList()
        }
        val out = ArrayList<SavedTheme>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_SAVED) break
            val obj = arr.optJSONObject(i) ?: continue
            val name = cleanName(obj.optString("name"))
            if (name.isBlank()) continue
            val snapshot = snapshotFromJson(
                obj.optJSONObject("snapshot")
            ) ?: continue
            val id = obj.optString("id").trim()
                .ifBlank { "tema_importado_$i" }
            val theme = SavedTheme(
                id = id,
                name = name,
                snapshot = snapshot,
                updatedAtMs = obj.optLong("updated_at_ms", 0L)
            ).normalized()
            if (!theme.isValid) continue
            if (out.any { it.id == theme.id }) continue
            out.add(theme.copy(name = uniqueName(out, theme.name)))
        }
        return out
    }
}

/**
 * Persistência dos temas: lista personalizada, tema em uso e o
 * visual anterior (para desfazer a troca). O visual em si continua
 * nas chaves de sempre (paleta/fundo/Aparência), então atualizar
 * para a 2.1.0 não muda nada do que ele deixou na 2.0.0.
 */
object AppThemeStore {
    private const val PREFS = "sol_player_settings"
    private const val KEY_SAVED = "app_themes_saved_json"
    private const val KEY_ACTIVE = "app_theme_active_id"
    private const val KEY_PREVIOUS = "app_theme_previous_json"
    private const val KEY_COLOR_REPAIR_V39 = "app_theme_color_repair_v39"

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Visual completo atual do aplicativo. */
    fun currentSnapshot(context: Context): ThemeSnapshot =
        ThemeSnapshot(
            paletteId = SolSettings.themeId(context),
            backgroundId = SolSettings.backgroundId(context),
            appearance = AppearanceStore.load(context)
        ).normalized()

    fun savedThemes(context: Context): List<SavedTheme> = try {
        AppThemes.savedFromJson(prefs(context).getString(KEY_SAVED, null))
    } catch (ignored: Exception) {
        emptyList()
    }

    fun saveThemes(context: Context, themes: List<SavedTheme>) {
        try {
            prefs(context).edit()
                .putString(
                    KEY_SAVED,
                    AppThemes.savedToJson(themes).toString()
                )
                .apply()
        } catch (ignored: Exception) { }
    }

    /** Id do tema em uso: preset, tema salvo ou "" (personalizado). */
    fun activeId(context: Context): String = try {
        prefs(context).getString(KEY_ACTIVE, "") ?: ""
    } catch (ignored: Exception) {
        ""
    }

    fun setActiveId(context: Context, id: String) {
        try {
            prefs(context).edit().putString(KEY_ACTIVE, id).apply()
        } catch (ignored: Exception) { }
    }

    data class PreviousVisual(
        val snapshot: ThemeSnapshot,
        val activeId: String,
        val label: String
    )

    fun previousVisual(context: Context): PreviousVisual? = try {
        val raw = prefs(context).getString(KEY_PREVIOUS, null)
        if (raw.isNullOrBlank()) {
            null
        } else {
            val obj = JSONObject(raw)
            val snapshot = AppThemes.snapshotFromJson(
                obj.optJSONObject("snapshot")
            )
            snapshot?.let {
                PreviousVisual(
                    snapshot = it,
                    activeId = obj.optString("active_id"),
                    label = obj.optString("label")
                )
            }
        }
    } catch (ignored: Exception) {
        null
    }

    fun savePreviousVisual(context: Context, previous: PreviousVisual?) {
        try {
            val edit = prefs(context).edit()
            if (previous == null) {
                edit.remove(KEY_PREVIOUS)
            } else {
                edit.putString(
                    KEY_PREVIOUS,
                    JSONObject()
                        .put(
                            "snapshot",
                            AppThemes.snapshotToJson(previous.snapshot)
                        )
                        .put("active_id", previous.activeId)
                        .put("label", previous.label)
                        .toString()
                )
            }
            edit.apply()
        } catch (ignored: Exception) { }
    }

    /**
     * Aplica um snapshot no app inteiro. Só aparência: nenhum dado,
     * canal, playlist ou download é tocado.
     */
    fun applySnapshot(
        context: Context, snapshot: ThemeSnapshot, activeId: String
    ) {
        val s = snapshot.normalized()
        SolSettings.setThemeId(context, s.paletteId)
        SolSettings.setBackgroundId(context, s.backgroundId)
        AppearanceStore.save(context, s.appearance)
        SolTheme.applySavedTheme(context)
        setActiveId(context, activeId)
        SolWidgetProvider.updateAll(context)
    }

    /**
     * Reparo único da 2.2.0, chamado ao abrir as telas principais
     * antes de montar o visual: se um tema estava aplicado e o
     * Baixar ficou com cor/fundo próprios divergentes, reaplica
     * só as cores do tema. Personalizado sem tema não muda.
     */
    fun repairDivergentDownloadColors(context: Context) {
        try {
            val p = prefs(context)
            if (p.getBoolean(KEY_COLOR_REPAIR_V39, false)) return
            val current = currentSnapshot(context)
            val repaired = AppThemes.repairedSnapshot(
                current, activeId(context), savedThemes(context)
            )
            if (repaired != current) {
                applySnapshot(context, repaired, activeId(context))
            }
            p.edit().putBoolean(KEY_COLOR_REPAIR_V39, true).apply()
        } catch (ignored: Exception) { }
    }

    /** Rótulo do visual atual para a galeria e o desfazer. */
    fun currentLabel(context: Context): String {
        val active = activeId(context)
        val current = currentSnapshot(context)
        savedThemes(context).firstOrNull { it.id == active }?.let {
            return if (current.sameVisualAs(it.snapshot)) {
                it.name
            } else {
                it.name + " (alterado)"
            }
        }
        // 2.5.0: não há mais temas prontos. Visual que veio de
        // um deles é só a personalização em uso, sem apagar nada;
        // salvar continua possível com o nome que ele quiser.
        if (active in DownloadAppearance.PRESET_IDS) {
            savedThemes(context).firstOrNull {
                current.sameVisualAs(it.snapshot)
            }?.let { return it.name }
            return "Personalizado"
        }
        // Sem tema marcado: pode ser um salvo aplicado antes da
        // 2.1.0 ou o visual personalizado dele.
        savedThemes(context).firstOrNull {
            current.sameVisualAs(it.snapshot)
        }?.let { return it.name }
        return "Personalizado"
    }

    /** true se o visual atual não está salvo em nenhum tema dele. */
    fun hasUnsavedCustom(context: Context): Boolean {
        val current = currentSnapshot(context)
        if (savedThemes(context).any {
                current.sameVisualAs(it.snapshot)
            }
        ) {
            return false
        }
        // Sem temas prontos (2.5.0), visual fora dos temas dele
        // é personalização não salva, mesmo se veio de um pronto
        // antigo.
        return true
    }
}
