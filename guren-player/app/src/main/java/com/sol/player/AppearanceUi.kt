package com.sol.player

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * Tela de Aparência (1.9.0; 1.11.3 sem salto + prévia fixa).
 *
 * 1.11.3: mudar uma opção NÃO fecha/reabre mais o diálogo (era isso
 * que jogava a rolagem de volta ao topo). O conteúdo é reconstruído
 * no mesmo diálogo, com a linha alterada como âncora de rolagem, e a
 * prévia da biblioteca fica fixa abaixo do cabeçalho, refletindo
 * cartão/capa/densidade/grade/tema/fundo/letra na hora — sem sair
 * das configurações para ver como ficou.
 */
object AppearanceUi {

    /** Ordem das seções (2.9.0): Baixar por último, antes do Pronto. */
    val SECTION_ORDER = listOf(
        "Temas", "Cor do aplicativo", "Fundo com foto", "Cartões",
        "Texto e movimento", "Restaurar", "Área Baixar", "Pronto"
    )

    fun show(
        activity: Activity,
        alreadyDirty: Boolean = false,
        onClose: ((Boolean) -> Unit)? = null
    ) {
        var dirty = alreadyDirty
        lateinit var screen: SettingsUi.Screen

        // Prévia fixa: entra entre o cabeçalho e a área rolável.
        val previewHolder = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun refreshPreview() {
            previewHolder.removeAllViews()
            previewHolder.addView(previewWithEye(activity) {
                refreshPreview()
            })
        }

        fun build(anchorLabel: String? = null) {
            val oldScrollY = screen.scroll.scrollY
            val oldAnchorTop = anchorLabel?.let {
                SettingsUi.findRowTop(screen.content, it)
            }
            // Fundo do diálogo acompanha tema/fundo novos na hora.
            (screen.scroll.parent as? View)?.background =
                SolTheme.screenBackground()
            screen.dialog.window?.setBackgroundDrawable(
                SolTheme.screenBackground()
            )
            refreshPreview()
            val container = screen.content
            container.removeAllViews()

            var card: LinearLayout? = null
            fun section(label: String) {
                card = SettingsUi.section(activity, container, label)
            }
            fun row(
                label: String,
                value: String,
                helpKey: String? = null,
                action: () -> Unit
            ) {
                SettingsUi.row(
                    activity, card ?: container, label,
                    value.ifBlank { null }, helpKey, action
                )
            }
            fun changed(anchor: String) {
                dirty = true
                build(anchor)
            }
            fun choice(
                title: String,
                values: List<String>,
                labels: List<String>,
                current: String,
                helpKey: String? = null,
                apply: (Appearance, String) -> Appearance
            ) {
                val checked = values.indexOf(current).coerceAtLeast(0)
                HelpUi.choiceDialog(
                    activity, title, helpKey, labels, checked
                ) { which ->
                    AppearanceStore.save(
                        activity, apply(SolTheme.appearance, values[which])
                    )
                    changed(title)
                }
            }

            val a = SolTheme.appearance
            section("Temas")
            row(
                "Temas do aplicativo",
                AppThemeStore.currentLabel(activity) +
                    " • biblioteca, player e Baixar",
                helpKey = "temas_app"
            ) {
                ThemesUi.show(activity) {
                    dirty = true
                    build("Temas do aplicativo")
                }
            }
            section("Cor do aplicativo")
            row(
                "Cor do aplicativo",
                AppColors.labelOf(a.colorMode) +
                    " • vale para o app inteiro",
                helpKey = "aparencia"
            ) {
                val options = AppColors.OPTIONS
                val checked = options.indexOfFirst {
                    it.id == a.colorMode
                }.coerceAtLeast(0)
                AlertDialog.Builder(activity)
                    .setTitle("Cor do aplicativo")
                    .setSingleChoiceItems(
                        options.map { it.label }.toTypedArray(), checked
                    ) { d, which ->
                        val option = options[which]
                        // Cor nova vale para o app inteiro, Baixar
                        // incluído: limpa cor/fundo próprios antigos
                        // do Baixar, sem resíduo da cor anterior.
                        SolSettings.setBackgroundId(
                            activity, option.backgroundId
                        )
                        AppearanceStore.save(
                            activity,
                            SolTheme.appearance.copy(
                                colorMode = option.id,
                                download = SolTheme.appearance
                                    .effectiveDownload()
                                    .copy(
                                        accentCustom = 0,
                                        backgroundId = ""
                                    )
                            )
                        )
                        SolTheme.applySavedTheme(activity)
                        d.dismiss()
                        changed("Cor do aplicativo")
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            }
            row(
                "Cor personalizada",
                Appearance.CUSTOM_COLORS.firstOrNull {
                    it.second == a.accentCustom
                }?.first
                    ?: if (a.colorMode == Appearance.COLOR_CUSTOM) {
                        "Personalizada"
                    } else {
                        "Nenhuma"
                    }
            ) { showColorPicker(activity) { changed("Cor personalizada") } }
            row("Cor do fundo", SolTheme.currentBackground.label) {
                val backgrounds = SolTheme.BACKGROUNDS
                val checked = backgrounds.indexOfFirst {
                    it.id == SolTheme.currentBackground.id
                }.coerceAtLeast(0)
                AlertDialog.Builder(activity)
                    .setTitle("Cor do fundo")
                    .setSingleChoiceItems(
                        backgrounds.map { it.label }.toTypedArray(), checked
                    ) { d, which ->
                        SolSettings.setBackgroundId(
                            activity, backgrounds[which].id
                        )
                        AppearanceStore.save(
                            activity,
                            SolTheme.appearance.copy(
                                download = SolTheme.appearance
                                    .effectiveDownload()
                                    .copy(backgroundId = "")
                            )
                        )
                        SolTheme.applySavedTheme(activity)
                        d.dismiss()
                        changed("Cor do fundo")
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            }

            // Fundo com foto (2.12.0): foto da galeria no app
            // inteiro, opacidade com prévia ao vivo e holofote.
            section("Fundo com foto")
            row(
                "Foto de fundo",
                if (a.hasWallpaper) {
                    "Foto escolhida • toque para trocar"
                } else {
                    "Nenhuma • fundo normal do tema"
                },
                helpKey = "fundo_foto"
            ) {
                WallpaperPicker.pick(activity) { uri ->
                    if (uri == null) return@pick
                    Toast.makeText(
                        activity, "Preparando a foto…",
                        Toast.LENGTH_SHORT
                    ).show()
                    WallpaperStore.importAsync(activity, uri) { id ->
                        if (id == null) {
                            Toast.makeText(
                                activity,
                                "Não consegui usar essa foto. " +
                                    "Tente outra imagem.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            AppearanceStore.save(
                                activity,
                                SolTheme.appearance.copy(
                                    wallpaperId = id
                                )
                            )
                            WallpaperStore.prune(activity)
                            Toast.makeText(
                                activity,
                                "Foto de fundo aplicada ☀️",
                                Toast.LENGTH_SHORT
                            ).show()
                            changed("Foto de fundo")
                        }
                    }
                }
            }
            if (a.hasWallpaper) {
                // Opacidade: slider com prévia ao vivo, sem
                // reconstruir a tela (o dedo não perde o slider).
                val opacityCard = card ?: container
                val opacityLabel = SolTheme.body(
                    activity,
                    "Opacidade da foto: ${a.wallpaperOpacity}%",
                    15.5f
                ).apply {
                    typeface = android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.BOLD
                    )
                    tag = "Opacidade da foto"
                }
                val opacityRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(
                        SolTheme.dp(activity, 14),
                        SolTheme.dp(activity, 10),
                        SolTheme.dp(activity, 6),
                        SolTheme.dp(activity, 2)
                    )
                }
                opacityRow.addView(
                    opacityLabel,
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
                opacityRow.addView(
                    HelpUi.button(activity, "fundo_foto")
                )
                opacityCard.addView(opacityRow)
                val opacitySeek = SeekBar(activity).apply {
                    max = 100
                    progress = a.wallpaperOpacity
                    contentDescription = "Opacidade da foto de fundo"
                    progressTintList =
                        android.content.res.ColorStateList.valueOf(
                            SolTheme.accent
                        )
                    thumbTintList =
                        android.content.res.ColorStateList.valueOf(
                            SolTheme.accent
                        )
                    setPadding(
                        SolTheme.dp(activity, 18),
                        SolTheme.dp(activity, 8),
                        SolTheme.dp(activity, 18),
                        SolTheme.dp(activity, 12)
                    )
                    setOnSeekBarChangeListener(
                        object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(
                                sb: SeekBar?, value: Int,
                                fromUser: Boolean
                            ) {
                                if (!fromUser) return
                                opacityLabel.text =
                                    "Opacidade da foto: $value%"
                                AppearanceStore.save(
                                    activity,
                                    SolTheme.appearance.copy(
                                        wallpaperOpacity = value
                                    )
                                )
                                dirty = true
                                // Prévia e fundo do diálogo na hora.
                                (screen.scroll.parent as? View)
                                    ?.background =
                                    SolTheme.screenBackground()
                                screen.dialog.window
                                    ?.setBackgroundDrawable(
                                        SolTheme.screenBackground()
                                    )
                                refreshPreview()
                            }

                            override fun onStartTrackingTouch(
                                sb: SeekBar?
                            ) { }

                            override fun onStopTrackingTouch(
                                sb: SeekBar?
                            ) { }
                        }
                    )
                }
                opacityCard.addView(
                    opacitySeek,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
                SettingsUi.switchRow(
                    activity, card ?: container, "Holofote",
                    value = "Foto concentrada no centro, " +
                        "bordas escurecidas",
                    checked = a.wallpaperSpotlight,
                    helpKey = "holofote"
                ) { checked ->
                    AppearanceStore.save(
                        activity,
                        SolTheme.appearance.copy(
                            wallpaperSpotlight = checked
                        )
                    )
                    changed("Holofote")
                }
                row("Remover foto de fundo", "Volta ao fundo do tema") {
                    AppearanceStore.save(
                        activity,
                        SolTheme.appearance.copy(wallpaperId = "")
                    )
                    WallpaperStore.prune(activity)
                    changed("Foto de fundo")
                }
            }

            section("Cartões")
            row(
                "Estilo dos cartões",
                Appearance.labelOf(
                    Appearance.CARD_STYLES, Appearance.CARD_LABELS, a.cardStyle
                )
            ) {
                choice("Estilo dos cartões", Appearance.CARD_STYLES,
                    Appearance.CARD_LABELS, a.cardStyle) { ap, v ->
                    ap.copy(cardStyle = v)
                }
            }
            row(
                "Densidade da lista",
                Appearance.labelOf(
                    Appearance.DENSITIES, Appearance.DENSITY_LABELS, a.density
                )
            ) {
                choice("Densidade da lista", Appearance.DENSITIES,
                    Appearance.DENSITY_LABELS, a.density) { ap, v ->
                    ap.copy(density = v)
                }
            }
            row(
                "Biblioteca em",
                Appearance.labelOf(
                    Appearance.LAYOUTS, Appearance.LAYOUT_LABELS, a.libraryLayout
                )
            ) {
                choice("Biblioteca em", Appearance.LAYOUTS,
                    Appearance.LAYOUT_LABELS, a.libraryLayout) { ap, v ->
                    ap.copy(libraryLayout = v)
                }
            }

            // Contornos coloridos (2.9.0): opção, desligado por
            // padrão; ligar reflete na prévia na hora.
            SettingsUi.switchRow(
                activity, card ?: container, "Contornos coloridos",
                value = "Linha da cor do tema ao redor dos cartões",
                checked = a.outlines, helpKey = "contornos"
            ) { checked ->
                AppearanceStore.save(
                    activity,
                    SolTheme.appearance.copy(outlines = checked)
                )
                changed("Contornos coloridos")
            }

            section("Texto e movimento")
            row(
                "Tamanho da letra",
                Appearance.labelOf(
                    Appearance.FONT_SIZES, Appearance.FONT_LABELS, a.fontSize
                ),
                helpKey = "tamanho_letra"
            ) {
                choice("Tamanho da letra", Appearance.FONT_SIZES,
                    Appearance.FONT_LABELS, a.fontSize,
                    helpKey = "tamanho_letra") { ap, v -> ap.copy(fontSize = v) }
            }
            row(
                "Visual do player",
                Appearance.labelOf(
                    Appearance.PLAYER_STYLES, Appearance.PLAYER_LABELS,
                    a.playerStyle
                )
            ) {
                choice("Visual do player", Appearance.PLAYER_STYLES,
                    Appearance.PLAYER_LABELS, a.playerStyle) { ap, v ->
                    ap.copy(playerStyle = v)
                }
            }
            // Animações: interruptor direto, sem reconstruir nada.
            SettingsUi.switchRow(
                activity, card ?: container, "Animações",
                checked = a.animations, helpKey = "animacoes"
            ) { checked ->
                AppearanceStore.save(
                    activity, SolTheme.appearance.copy(animations = checked)
                )
                dirty = true
            }
            // Visual da batida: espectro real no player, com
            // liga/desliga separado da escolha de estilo.
            SettingsUi.switchRow(
                activity, card ?: container,
                "Visual que reage à batida",
                value = "Espectro no player seguindo a música",
                checked = a.beatVisualizer, helpKey = "visual_batida"
            ) { checked ->
                AppearanceStore.save(
                    activity,
                    SolTheme.appearance.copy(beatVisualizer = checked)
                )
                dirty = true
            }
            // Estilo do visual: prévias animadas tocáveis que
            // aplicam na hora, sem reconstruir a tela (a
            // rolagem fica onde está).
            (card ?: container).addView(
                SolTheme.body(
                    activity, "Estilo do visual da batida", 15.5f, true
                ).apply {
                    setPadding(
                        SolTheme.dp(activity, 14),
                        SolTheme.dp(activity, 12),
                        SolTheme.dp(activity, 14),
                        SolTheme.dp(activity, 2)
                    )
                }
            )
            (card ?: container).addView(
                SolTheme.caption(
                    activity,
                    "Toque numa prévia para usar esse estilo",
                    13f
                ).apply {
                    setPadding(
                        SolTheme.dp(activity, 14), 0,
                        SolTheme.dp(activity, 14),
                        SolTheme.dp(activity, 10)
                    )
                }
            )
            (card ?: container).addView(
                BeatStylePicker.build(
                    activity, SolTheme.accent, SolTheme.accentSoft
                ) { styleId ->
                    AppearanceStore.save(
                        activity,
                        SolTheme.appearance.copy(beatStyle = styleId)
                    )
                    SolTheme.applyAppearance(AppearanceStore.load(activity))
                    dirty = true
                }.apply {
                    setPadding(
                        SolTheme.dp(activity, 12), 0,
                        SolTheme.dp(activity, 12),
                        SolTheme.dp(activity, 12)
                    )
                }
            )

            section("Restaurar")
            row("Voltar ao padrão", "") {
                AlertDialog.Builder(activity)
                    .setTitle("Voltar ao padrão?")
                    .setMessage(
                        "Vermelho com fundo preto e as opções " +
                            "desta tela voltam ao padrão, e o " +
                            "Baixar acompanha. " +
                            "Seus temas salvos continuam guardados."
                    )
                    .setPositiveButton("Voltar ao padrão") { _, _ ->
                        AppearanceStore.reset(activity)
                        SolTheme.applySavedTheme(activity)
                        Toast.makeText(
                            activity, "Personalização restaurada ☀️",
                            Toast.LENGTH_SHORT
                        ).show()
                        changed("Voltar ao padrão")
                    }
                    .setNegativeButton("Cancelar", null)
                    .showMotion()
            }

            section("Área Baixar")
            row(
                "Aparência do Baixar",
                "Layout, miniatura, cartão e botões dos downloads",
                helpKey = "tema_baixar"
            ) {
                // A tela granular do Baixar mora na própria área;
                // daqui é um toque, sem duplicar a tela inteira.
                dirty = true
                Anim.startActivityNoTransition(
                    activity,
                    android.content.Intent(
                        activity, DownloadActivity::class.java
                    ).putExtra(
                        DownloadActivity.EXTRA_OPEN_APPEARANCE, true
                    ).putExtra(TopNav.EXTRA_MOTION, true)
                )
            }

            container.addView(
                SolTheme.primaryButton(activity, "Pronto") {
                    screen.dialog.dismiss()
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    SolTheme.dp(activity, 52)
                ).apply { topMargin = SolTheme.dp(activity, 24) }
            )

            SettingsUi.restoreScroll(
                screen, oldScrollY, anchorLabel, oldAnchorTop
            )
        }

        screen = SettingsUi.fullScreen(
            activity, "Personalização geral",
            "Cor e visual do app inteiro, com prévia no topo"
        ) {
            SolWidgetProvider.updateAll(activity)
            if (onClose != null) {
                onClose(dirty)
            } else if (dirty) {
                activity.recreate()
            }
        }
        // Fixa a prévia entre cabeçalho e rolagem.
        val root = screen.scroll.parent as? LinearLayout
        if (root != null) {
            val index = root.indexOfChild(screen.scroll)
            root.addView(
                previewHolder, index,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = SolTheme.dp(activity, 8)
                    bottomMargin = SolTheme.dp(activity, 4)
                }
            )
        } else {
            screen.content.addView(previewHolder)
        }
        build()
    }

    // ------------------------------------------------------------ prévia

    private data class Sample(
        val title: String, val artist: String, val variant: Int
    )

    private val samples = listOf(
        Sample("Geek Aleatório", "UNIONZ GEEK", 0),
        Sample("Kono Dio Da!", "Nygma Music", 1),
        Sample("Segundo Lugar", "Chrono", 2)
    )

    /**
     * Miniatura da biblioteca (1.11.3): 3 músicas de exemplo sobre o
     * fundo escolhido, em lista ou grade conforme a opção, com o
     * estilo de cartão, formato/preenchimento de capa, densidade,
     * tema/cor e tamanho de letra atuais.
     */
    private fun previewWithEye(
        activity: Activity, onToggle: () -> Unit
    ): View = previewLibrary(activity)

    private fun previewLibrary(activity: Activity): View {
        val a = SolTheme.appearance
        val spec = AppearancePreview.spec(a)
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // 2.12.0: prévia sobre a foto de fundo escolhida,
            // com opacidade/holofote valendo na hora do slider.
            val baseBg = if (a.outlines) {
                NeoUi.glass(activity, 18, SolTheme.bg, SolTheme.accent, 1.15f, 0xFF)
            } else {
                SolTheme.rounded(
                    activity, SolTheme.bg, 18, SolTheme.borderSoft
                )
            }
            background = SolTheme.withWallpaper(baseBg)
            clipToOutline = true
            outlineProvider = object :
                android.view.ViewOutlineProvider() {
                override fun getOutline(
                    view: View, outline: android.graphics.Outline
                ) {
                    outline.setRoundRect(
                        0, 0, view.width, view.height,
                        SolTheme.dp(activity, 18).toFloat()
                    )
                }
            }
            val pad = SolTheme.dp(activity, 10)
            setPadding(pad, SolTheme.dp(activity, 8), pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val labelRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labelRow.addView(
            SolTheme.caption(activity, "PRÉVIA DA BIBLIOTECA", 11f).apply {
                setTextColor(SolTheme.accent)
                typeface = android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD
                )
                letterSpacing = 0.08f
            },
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        labelRow.addView(
            SolTheme.caption(
                activity,
                if (spec.grid) "Grade de capas" else "Lista",
                11.5f
            )
        )
        // Olho (2.9.0): mostra/esconde a prévia inteira para
        // liberar espaço; a escolha fica salva.
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (AppearanceStore.previewVisible(activity)) {
                View.VISIBLE
            } else View.GONE
        }
        val eye = android.widget.ImageButton(activity).apply {
            val visible = AppearanceStore.previewVisible(activity)
            setImageResource(
                if (visible) R.drawable.ic_eye else R.drawable.ic_eye_off
            )
            contentDescription = if (visible) {
                "Esconder prévia"
            } else "Mostrar prévia"
            setColorFilter(SolTheme.accent)
            background = SolTheme.ripple(NeoUi.circle(activity, false))
            val pad = SolTheme.dp(activity, 11)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 48), SolTheme.dp(activity, 48)
            ).apply { marginStart = SolTheme.dp(activity, 8) }
            setOnClickListener {
                val nowVisible =
                    !AppearanceStore.previewVisible(activity)
                AppearanceStore.setPreviewVisible(activity, nowVisible)
                setImageResource(
                    if (nowVisible) R.drawable.ic_eye
                    else R.drawable.ic_eye_off
                )
                contentDescription = if (nowVisible) {
                    "Esconder prévia"
                } else "Mostrar prévia"
                Anim.pop(this)
                Anim.setVisibleAnimated(body, nowVisible)
            }
        }
        labelRow.addView(eye)
        wrap.addView(labelRow)
        wrap.addView(body)

        if (spec.grid) {
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, SolTheme.dp(activity, 8), 0, 0)
            }
            samples.forEachIndexed { index, sample ->
                rowView.addView(
                    previewGridCard(activity, sample, spec, index == 0),
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply {
                        if (index > 0) {
                            marginStart = SolTheme.dp(activity, spec.gapDp)
                        }
                    }
                )
            }
            body.addView(rowView)
        } else {
            samples.forEachIndexed { index, sample ->
                body.addView(
                    previewListCard(activity, sample, spec, index == 0),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = SolTheme.dp(
                            activity, if (index == 0) 8 else spec.gapDp
                        )
                    }
                )
            }
        }
        // 2.8.0: prévia do player embaixo — trocar Imersivo/
        // Clássico muda aqui na hora, sem abrir o player.
        body.addView(
            previewPlayer(activity),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = SolTheme.dp(activity, 10) }
        )
        return wrap
    }

    /**
     * Mini player da prévia (2.8.0): imersivo = degradê da
     * paleta da capa (2.9.3, sem capa esticada); clássico =
     * fundo sólido do tema com a capa no cartão.
     */
    private fun previewPlayer(activity: Activity): View {
        val a = SolTheme.appearance
        val immersive = a.immersivePlayer
        val art = previewCoverBitmap(0, Appearance.FILL_CROP)
        // Cor musical (2.9.3): prévia usa a paleta da capa de
        // exemplo (ou a da música atual, se já houver).
        val musical = a.colorMode == Appearance.COLOR_MUSICAL
        val previewPalette = if (musical) {
            SolTheme.musicalPalette ?: try {
                val tiny = Bitmap.createScaledBitmap(art, 24, 24, true)
                val pixels = IntArray(24 * 24)
                tiny.getPixels(pixels, 0, 24, 0, 0, 24, 24)
                CoverPaletteOps.fromPixels(pixels)
            } catch (ignored: Throwable) {
                null
            }
        } else {
            null
        }
        val previewAccent = previewPalette?.accent ?: SolTheme.accent
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = SolTheme.dp(activity, 10)
            setPadding(pad, pad, pad, pad)
            background = if (immersive || musical) {
                // 2.9.3: degradê da paleta da capa, sem capa
                // esticada/desfocada de fundo.
                try {
                    val tiny = Bitmap.createScaledBitmap(art, 24, 24, true)
                    val pixels = IntArray(24 * 24)
                    tiny.getPixels(pixels, 0, 24, 0, 0, 24, 24)
                    val palette = previewPalette
                        ?: CoverPaletteOps.fromPixels(pixels)
                    if (palette != null) {
                        android.graphics.drawable.GradientDrawable(
                            android.graphics.drawable.GradientDrawable
                                .Orientation.TOP_BOTTOM,
                            CoverPaletteOps.gradientColors(palette)
                        )
                    } else {
                        NeoUi.background()
                    }
                } catch (ignored: Throwable) {
                    NeoUi.background()
                }
            } else {
                NeoUi.background()
            }
        }
        SolTheme.clipRounded(box, 18)
        val cover = ImageView(activity).apply {
            contentDescription = "Capa do player (prévia)"
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 54), SolTheme.dp(activity, 54)
            )
        }
        SolTheme.applyCoverBitmap(cover, art)
        SolTheme.clipCover(cover, 14)
        box.addView(cover)
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(activity, 11), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            SolTheme.caption(activity, "PRÉVIA DO PLAYER", 10.5f).apply {
                setTextColor(previewAccent)
                typeface = android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD
                )
                letterSpacing = 0.08f
            }
        )
        texts.addView(
            SolTheme.body(
                activity,
                if (immersive) "Imersivo (cores da capa)" else "Clássico",
                14f, bold = true
            ).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        box.addView(texts)
        val play = Button(activity).apply {
            text = "▶"
            textSize = 13f
            isAllCaps = false
            setTextColor(0xFFFFFFFF.toInt())
            background = NeoUi.circle(activity, true, previewAccent)
            contentDescription = "Play (prévia)"
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 44), SolTheme.dp(activity, 44)
            )
        }
        SolTheme.noBreak(play)
        box.addView(play)
        return box
    }

    fun downloadAppearancePreview(
        activity: Activity,
        download: DownloadAppearance
    ): View {
        val d = download.normalized()
        val colors = SolTheme.downloadColors(d)
        fun dp(v: Int) = SolTheme.dp(activity, v)
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.rounded(
                activity, colors.bg, 18, SolTheme.borderSoft
            )
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        val labelRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        labelRow.addView(
            SolTheme.caption(activity, "PRÉVIA DA ÁREA BAIXAR", 11f).apply {
                setTextColor(colors.accent)
                typeface = android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD
                )
                letterSpacing = 0.08f
            },
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        labelRow.addView(
            SolTheme.caption(activity, d.summaryLabel(), 11.5f).apply {
                setTextColor(colors.textSecondary)
            }
        )
        wrap.addView(labelRow)

        // Canais na prévia (2.10.0: título grande removido).
        if (d.channelStyle == DownloadAppearance.CHANNEL_AVATARES) {
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            samples.forEachIndexed { index, sample ->
                val cell = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(TextView(activity).apply {
                        text = sample.artist.first().toString()
                        textSize = 14f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        typeface = android.graphics.Typeface.create(
                            android.graphics.Typeface.DEFAULT,
                            android.graphics.Typeface.BOLD
                        )
                        setTextColor(
                            if (index == 0) colors.onAccent
                            else colors.accent
                        )
                        background = if (index == 0) {
                            SolTheme.pillWith(
                                colors.accentSoft, colors.accent,
                                colors.accentDeep
                            )
                        } else {
                            SolTheme.rounded(
                                activity, colors.surface3, 999
                            )
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                    })
                    addView(SolTheme.caption(activity, sample.artist, 10f).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setPadding(0, dp(3), 0, 0)
                        layoutParams = LinearLayout.LayoutParams(
                            dp(64), ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    })
                }
                rowView.addView(
                    cell,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { if (index > 0) marginStart = dp(6) }
                )
            }
            wrap.addView(rowView)
        } else {
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            samples.forEachIndexed { index, sample ->
                val chip = TextView(activity).apply {
                    text = sample.artist
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    setTextColor(
                        if (index == 0) colors.onAccent
                        else colors.textPrimary
                    )
                    background = if (index == 0) {
                        SolTheme.pillWith(
                            colors.accentSoft, colors.accent,
                            colors.accentDeep
                        )
                    } else {
                        SolTheme.rounded(
                            activity, colors.surface2, 999,
                            SolTheme.borderSoft
                        )
                    }
                }
                rowView.addView(
                    chip,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { if (index > 0) marginStart = dp(6) }
                )
            }
            wrap.addView(rowView)
        }

        if (d.showBanner) {
            val banner = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = SolTheme.downloadCard(activity, d, colors, 16)
                    ?: SolTheme.rounded(
                        activity, colors.surface2, 16, SolTheme.borderSoft
                    )
                setPadding(dp(10), dp(7), dp(10), dp(7))
                val texts = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        SolTheme.caption(
                            activity, "CANAL EM DESTAQUE", 9.5f
                        ).apply { setTextColor(colors.accent) }
                    )
                    addView(
                        SolTheme.title(activity, "BLXCK", 16f).apply {
                            setTextColor(colors.textPrimary)
                        }
                    )
                    addView(
                        SolTheme.caption(
                            activity, "30 vídeos • 12 baixados", 11f
                        ).apply { setTextColor(colors.textSecondary) }
                    )
                }
                addView(
                    texts,
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                )
            }
            wrap.addView(
                banner,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )
        }

        // Medidas da prévia: proporcionais às reais, compactas para
        // a prévia caber fixa no topo com fonte grande.
        val square = d.thumbShape == DownloadAppearance.SHAPE_QUADRADA ||
            d.thumbShape == DownloadAppearance.SHAPE_REDONDA
        val poster = d.thumbShape == DownloadAppearance.SHAPE_POSTER
        val radius = d.thumbSpec().radiusDp
        fun thumbH(): Int = when (d.layout) {
            DownloadAppearance.LAYOUT_CARDS -> when (d.thumbSize) {
                DownloadAppearance.THUMB_PEQUENA -> when {
                    poster -> 104
                    square -> 76
                    else -> 54
                }
                DownloadAppearance.THUMB_MEDIA -> when {
                    poster -> 124
                    square -> 92
                    else -> 70
                }
                DownloadAppearance.THUMB_ENORME -> when {
                    poster -> 152
                    square -> 118
                    else -> 96
                }
                else -> when {
                    poster -> 138
                    square -> 104
                    else -> 82
                }
            }
            DownloadAppearance.LAYOUT_GRADE -> when (d.thumbSize) {
                DownloadAppearance.THUMB_PEQUENA -> when {
                    poster -> 92
                    square -> 62
                    else -> 54
                }
                DownloadAppearance.THUMB_MEDIA -> when {
                    poster -> 110
                    square -> 78
                    else -> 74
                }
                DownloadAppearance.THUMB_ENORME -> when {
                    poster -> 140
                    square -> 106
                    else -> 98
                }
                else -> when {
                    poster -> 126
                    square -> 92
                    else -> 86
                }
            }
            else -> when (d.thumbSize) {
                DownloadAppearance.THUMB_PEQUENA -> when {
                    poster -> 64
                    square -> 40
                    else -> 36
                }
                DownloadAppearance.THUMB_MEDIA -> when {
                    poster -> 80
                    square -> 52
                    else -> 48
                }
                DownloadAppearance.THUMB_ENORME -> when {
                    poster -> 112
                    square -> 74
                    else -> 66
                }
                else -> when {
                    poster -> 96
                    square -> 64
                    else -> 56
                }
            }
        }
        fun thumbW(): Int = when (d.thumbSize) {
            DownloadAppearance.THUMB_PEQUENA -> when {
                poster -> 44
                square -> 40
                else -> 66
            }
            DownloadAppearance.THUMB_MEDIA -> when {
                poster -> 54
                square -> 52
                else -> 86
            }
            DownloadAppearance.THUMB_ENORME -> when {
                poster -> 76
                square -> 74
                else -> 116
            }
            else -> when {
                poster -> 64
                square -> 64
                else -> 100
            }
        }
        fun thumb(variant: Int, matchWidth: Boolean): View {
            val frame = android.widget.FrameLayout(activity)
            val image = ImageView(activity).apply {
                setImageBitmap(
                    previewCoverBitmap(variant, Appearance.FILL_CROP)
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = SolTheme.rounded(
                    activity, colors.surface3, radius.coerceAtMost(24)
                )
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    if (matchWidth) {
                        ViewGroup.LayoutParams.MATCH_PARENT
                    } else {
                        dp(thumbW())
                    },
                    dp(thumbH())
                )
            }
            SolTheme.clipRounded(image, radius)
            frame.addView(image)
            if (d.showBadges) {
                frame.addView(TextView(activity).apply {
                    text = "✨ NOVO"
                    textSize = 9f
                    includeFontPadding = false
                    typeface = android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.BOLD
                    )
                    setTextColor(colors.onAccent)
                    background = SolTheme.pillWith(
                        colors.accentSoft, colors.accent, colors.accentDeep
                    )
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                }, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    topMargin = dp(5); marginStart = dp(5)
                })
            }
            if (d.showDuration) {
                frame.addView(TextView(activity).apply {
                    text = "4:30"
                    textSize = 9.5f
                    includeFontPadding = false
                    typeface = android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.BOLD
                    )
                    setTextColor(0xFFFFFFFF.toInt())
                    background = SolTheme.rounded(
                        activity, 0xCC000000.toInt(), 999
                    )
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                }, android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.END
                    bottomMargin = dp(5); marginEnd = dp(5)
                })
            }
            return frame
        }
        val titleOver = d.titleOverThumb &&
            d.layout != DownloadAppearance.LAYOUT_LISTA
        fun titleView(text: String): TextView =
            SolTheme.body(activity, text, 12.5f, true).apply {
                setTextColor(
                    if (titleOver) 0xFFFFFFFF.toInt()
                    else colors.textPrimary
                )
                maxLines = d.titleLines
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(0f, 1.15f)
            }
        fun metaView(sample: Sample): TextView? =
            if (!d.showMeta) null
            else SolTheme.caption(
                activity, "${sample.artist} • 2,4 mi views • há 2 anos",
                11f
            ).apply {
                setTextColor(colors.textSecondary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            }
        fun badgesView(): View? {
            if (!d.showBadges) return null
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(5), 0, 0)
                addView(TextView(activity).apply {
                    text = "✓ MP3"
                    textSize = 10f
                    includeFontPadding = false
                    typeface = android.graphics.Typeface.create(
                        android.graphics.Typeface.DEFAULT,
                        android.graphics.Typeface.BOLD
                    )
                    setTextColor(colors.onAccent)
                    background = SolTheme.pillWith(
                        colors.accentSoft, colors.accent, colors.accentDeep
                    )
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                })
            }
            return rowView
        }
        fun pillButton(label: String, primary: Boolean): TextView =
            TextView(activity).apply {
                text = label
                textSize = if (d.compactActions) 11f else 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.create(
                    android.graphics.Typeface.DEFAULT,
                    if (primary) {
                        android.graphics.Typeface.BOLD
                    } else {
                        android.graphics.Typeface.NORMAL
                    }
                )
                setTextColor(
                    if (primary) colors.onAccent else colors.textPrimary
                )
                background = if (primary) {
                    SolTheme.pillWith(
                        colors.accentSoft, colors.accent, colors.accentDeep
                    )
                } else {
                    SolTheme.rounded(
                        activity, colors.surface2, 999, SolTheme.borderSoft
                    )
                }
                setPadding(dp(4), dp(7), dp(4), dp(7))
            }
        fun roundButton(): TextView = TextView(activity).apply {
            text = "⬇"
            textSize = 13f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(colors.onAccent)
            background = SolTheme.pillWith(
                colors.accentSoft, colors.accent, colors.accentDeep
            )
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        }
        fun actionsView(inGrid: Boolean): View {
            if (d.roundActions) {
                return LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(7), 0, 0)
                    addView(
                        View(activity),
                        LinearLayout.LayoutParams(0, dp(1), 1f)
                    )
                    addView(roundButton())
                }
            }
            val labels = if (d.compactActions) {
                listOf("▶" to false, "MP3" to true, "MP4" to false)
            } else {
                listOf("Ouvir" to false, "MP3" to true, "MP4" to false)
            }
            if (inGrid && !d.compactActions) {
                val column = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(7), 0, 0)
                }
                labels.forEachIndexed { index, (label, primary) ->
                    column.addView(
                        pillButton(label, primary),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { if (index > 0) topMargin = dp(5) }
                    )
                }
                return column
            }
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(7), 0, 0)
            }
            labels.forEachIndexed { index, (label, primary) ->
                rowView.addView(
                    pillButton(label, primary),
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { if (index > 0) marginStart = dp(6) }
                )
            }
            return rowView
        }
        val longTitles = listOf(
            "Geek Aleatório — Rap Geek (Clipe Oficial) UNIONZ GEEK MUSIC",
            "Kono Dio Da! — JoJo's Bizarre Adventure | Nygma Music"
        )
        fun cell(index: Int): View {
            val sample = samples[index]
            val pad = dp(d.cellPaddingDp().coerceAtMost(12))
            val cell = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SolTheme.downloadCard(activity, d, colors)
                setPadding(pad, pad, pad, pad)
            }
            if (d.layout == DownloadAppearance.LAYOUT_LISTA) {
                val texts = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, dp(6), 0)
                    addView(titleView(longTitles[index]))
                    metaView(sample)?.let { addView(it) }
                    badgesView()?.let { addView(it) }
                }
                val top = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(thumb(sample.variant, matchWidth = false))
                    addView(
                        texts,
                        LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    )
                    if (d.roundActions) addView(roundButton())
                }
                cell.addView(top)
                if (!d.roundActions) {
                    cell.addView(actionsView(inGrid = false))
                }
            } else {
                val thumbView = thumb(sample.variant, matchWidth = true)
                if (titleOver) {
                    val frame = thumbView as android.widget.FrameLayout
                    frame.addView(
                        titleView(longTitles[index]).apply {
                            background =
                                android.graphics.drawable.GradientDrawable(
                                    android.graphics.drawable
                                        .GradientDrawable
                                        .Orientation.TOP_BOTTOM,
                                    intArrayOf(
                                        android.graphics.Color.TRANSPARENT,
                                        android.graphics.Color
                                            .argb(0xD9, 0, 0, 0)
                                    )
                                )
                            setPadding(dp(8), dp(22), dp(8), dp(6))
                        },
                        android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { gravity = Gravity.BOTTOM }
                    )
                    cell.addView(frame)
                } else {
                    cell.addView(thumbView)
                    cell.addView(titleView(longTitles[index]).apply {
                        setPadding(0, dp(7), 0, 0)
                    })
                }
                metaView(sample)?.let { cell.addView(it) }
                badgesView()?.let { cell.addView(it) }
                cell.addView(
                    actionsView(
                        inGrid = d.layout ==
                            DownloadAppearance.LAYOUT_GRADE
                    )
                )
            }
            return cell
        }

        val gap = dp(d.dividerDp())
        if (d.isGrid) {
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            for (index in 0..1) {
                rowView.addView(
                    cell(index),
                    LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { if (index > 0) marginStart = gap }
                )
            }
            wrap.addView(rowView)
        } else {
            val count = if (d.isCards) 1 else 2
            for (index in 0 until count) {
                wrap.addView(
                    cell(index),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = if (index == 0) dp(8) else gap
                    }
                )
            }
        }
        return wrap
    }

    private fun previewCover(
        activity: Activity,
        sample: Sample,
        sizeDp: Int
    ): ImageView {
        val size = SolTheme.dp(activity, sizeDp)
        val cover = ImageView(activity).apply {
            contentDescription = "Capa de ${sample.title}"
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
        SolTheme.applyCoverBitmap(
            cover,
            previewCoverBitmap(sample.variant, SolTheme.appearance.coverFill)
        )
        SolTheme.clipCover(cover)
        return cover
    }

    private fun previewListCard(
        activity: Activity,
        sample: Sample,
        spec: AppearancePreviewSpec,
        playing: Boolean
    ): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SolTheme.card(activity)
            val pad = SolTheme.dp(activity, spec.cardPaddingDp)
            setPadding(pad, pad, pad, pad)
        }
        card.addView(previewCover(activity, sample, spec.coverDp))
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(activity, 11), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            SolTheme.body(activity, sample.title, spec.titleSp, bold = true)
                .apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    if (playing) setTextColor(SolTheme.accent)
                }
        )
        texts.addView(
            SolTheme.caption(activity, sample.artist, spec.artistSp).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        card.addView(texts)
        if (playing) {
            val play = Button(activity).apply {
                text = "▶"
                textSize = 13f
                isAllCaps = false
                setTextColor(SolTheme.onAccent)
                background = SolTheme.accentCircle()
                contentDescription = "Tocando agora (prévia)"
                layoutParams = LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 40), SolTheme.dp(activity, 40)
                )
            }
            SolTheme.noBreak(play)
            card.addView(play)
        }
        return card
    }

    private fun previewGridCard(
        activity: Activity,
        sample: Sample,
        spec: AppearancePreviewSpec,
        playing: Boolean
    ): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.card(activity)
            val pad = SolTheme.dp(activity, spec.cardPaddingDp)
            setPadding(pad, pad, pad, pad)
        }
        // Capa quadrada ocupando a largura da coluna.
        val cover = ImageView(activity).apply {
            contentDescription = "Capa de ${sample.title}"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, spec.coverDp)
            )
        }
        SolTheme.applyCoverBitmap(
            cover,
            previewCoverBitmap(sample.variant, SolTheme.appearance.coverFill)
        )
        SolTheme.clipCover(cover)
        card.addView(cover)
        card.addView(
            SolTheme.body(activity, sample.title, spec.titleSp, bold = true)
                .apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, SolTheme.dp(activity, 6), 0, 0)
                    if (playing) setTextColor(SolTheme.accent)
                }
        )
        card.addView(
            SolTheme.caption(activity, sample.artist, spec.artistSp).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        return card
    }

    private val coverCache = HashMap<String, Bitmap>()

    /**
     * Capas de exemplo da prévia (2.2.0): pôsteres coloridos
     * desenhados na hora — céu em degradê, lua, montanhas/cidade
     * em camadas e silhueta — para a miniatura parecer capa de
     * verdade, como nas ilustrações, e não um bloco abstrato com
     * triângulo de play. Processadas pelo preenchimento escolhido.
     */
    fun previewCoverBitmap(variant: Int, fillMode: String): Bitmap {
        val key = "$variant|$fillMode"
        coverCache[key]?.let { return it }
        val palettes = listOf(
            intArrayOf(0xFFFFB020.toInt(), 0xFFFF7A1A.toInt(), 0xFF9D6BFF.toInt()),
            intArrayOf(0xFF2AD4C4.toInt(), 0xFF4DA3FF.toInt(), 0xFF1B0F33.toInt()),
            intArrayOf(0xFFFF5E9C.toInt(), 0xFFE040FB.toInt(), 0xFF4DA3FF.toInt()),
            intArrayOf(0xFF7ED957.toInt(), 0xFF2AD4C4.toInt(), 0xFF0B2E4F.toInt()),
            intArrayOf(0xFFFF5252.toInt(), 0xFFFF8A3D.toInt(), 0xFF2A0A2E.toInt()),
            intArrayOf(0xFFC3A6FF.toInt(), 0xFF7C4DFF.toInt(), 0xFF120A2E.toInt())
        )
        val colors = palettes[((variant % palettes.size) + palettes.size) %
            palettes.size]
        val size = 320
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Céu em degradê ocupando a capa inteira.
        paint.shader = LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            colors, null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        // Estrelas/pontos de luz determinísticos por variante.
        paint.color = 0xCCFFFFFF.toInt()
        var seed = 37 + variant * 101
        fun nextRand(mod: Int): Int {
            seed = (seed * 1103515245 + 12345) and 0x7fffffff
            return seed % mod
        }
        repeat(26) {
            val x = nextRand(size).toFloat()
            val y = nextRand(size * 2 / 3).toFloat()
            canvas.drawCircle(x, y, 1.6f + nextRand(3), paint)
        }
        // Lua/sol grande atrás da silhueta.
        paint.color = 0xF2FFFFFF.toInt()
        canvas.drawCircle(size * 0.68f, size * 0.30f, size * 0.17f, paint)
        paint.color = SolTheme.withAlpha(colors[0], 0x55)
        canvas.drawCircle(size * 0.68f, size * 0.30f, size * 0.23f, paint)
        // Montanhas/cidade em camadas.
        fun layer(baseY: Float, color: Int, peaks: IntArray) {
            paint.color = color
            val path = Path().apply {
                moveTo(0f, size.toFloat())
                lineTo(0f, baseY)
                peaks.forEachIndexed { i, peak ->
                    lineTo(
                        size * (i + 1f) / (peaks.size + 1f),
                        baseY - peak
                    )
                }
                lineTo(size.toFloat(), baseY)
                lineTo(size.toFloat(), size.toFloat())
                close()
            }
            canvas.drawPath(path, paint)
        }
        layer(
            size * 0.78f, SolTheme.withAlpha(0xFF120A24.toInt(), 0x8C),
            intArrayOf(46, 88, 34, 72, 52)
        )
        layer(
            size * 0.90f, SolTheme.withAlpha(0xFF0A0618.toInt(), 0xD9),
            intArrayOf(30, 58, 24, 66, 38)
        )
        // Nuvens suaves e cidade com janelas acesas: profundidade
        // de pôster, não só lua e montanha (2.3.0).
        paint.color = SolTheme.withAlpha(0xFFFFFFFF.toInt(), 0x38)
        for ((cloudX, cloudY, cloudR) in listOf(
            Triple(0.20f, 0.20f, 0.10f),
            Triple(0.30f, 0.17f, 0.07f),
            Triple(0.82f, 0.46f, 0.08f)
        )) {
            canvas.drawOval(
                size * (cloudX - cloudR), size * (cloudY - cloudR * 0.35f),
                size * (cloudX + cloudR), size * (cloudY + cloudR * 0.35f),
                paint
            )
        }
        paint.color = SolTheme.withAlpha(0xFF0A0618.toInt(), 0xB8)
        val buildingWidths = intArrayOf(34, 48, 28, 56, 40, 30)
        var buildingX = -6f
        buildingWidths.forEachIndexed { index, width ->
            val top = size * (0.66f + (index % 3) * 0.045f)
            canvas.drawRect(
                buildingX, top, buildingX + width, size.toFloat(), paint
            )
            paint.color = SolTheme.withAlpha(colors[0], 0xCC)
            var wy = top + 12f
            while (wy < size - 14f) {
                var wx = buildingX + 7f
                while (wx < buildingX + width - 8f) {
                    if ((wx.toInt() + wy.toInt() + variant * 13) % 3 != 0) {
                        canvas.drawRect(wx, wy, wx + 4f, wy + 6f, paint)
                    }
                    wx += 11f
                }
                wy += 15f
            }
            paint.color = SolTheme.withAlpha(0xFF0A0618.toInt(), 0xB8)
            buildingX += width + 7f
        }
        // Silhueta central (cabeça + ombros + cabelo espetado).
        paint.color = 0xE60D0718.toInt()
        val cx = size * 0.46f
        val headR = size * 0.115f
        val headY = size * 0.56f
        val hair = Path().apply {
            moveTo(cx - headR, headY)
            lineTo(cx - headR * 1.25f, headY - headR * 1.5f)
            lineTo(cx - headR * 0.45f, headY - headR * 0.95f)
            lineTo(cx - headR * 0.15f, headY - headR * 1.85f)
            lineTo(cx + headR * 0.35f, headY - headR * 1.0f)
            lineTo(cx + headR * 1.05f, headY - headR * 1.65f)
            lineTo(cx + headR, headY)
            close()
        }
        canvas.drawPath(hair, paint)
        canvas.drawCircle(cx, headY, headR, paint)
        val shoulders = Path().apply {
            moveTo(cx - size * 0.24f, size.toFloat())
            quadTo(
                cx - size * 0.20f, headY + headR * 1.15f,
                cx - headR * 0.55f, headY + headR * 1.05f
            )
            lineTo(cx + headR * 0.55f, headY + headR * 1.05f)
            quadTo(
                cx + size * 0.20f, headY + headR * 1.15f,
                cx + size * 0.24f, size.toFloat()
            )
            close()
        }
        canvas.drawPath(shoulders, paint)
        // Contorno de luz na cor da capa + gola da jaqueta:
        // a silhueta ganha volume em vez de recorte chapado.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = size * 0.012f
        paint.color = SolTheme.withAlpha(colors[0], 0xE6)
        canvas.drawArc(
            cx - headR, headY - headR, cx + headR, headY + headR,
            -55f, 150f, false, paint
        )
        paint.style = Paint.Style.FILL
        paint.color = SolTheme.withAlpha(colors[1], 0xD9)
        val collar = Path().apply {
            moveTo(cx - headR * 0.72f, headY + headR * 1.02f)
            lineTo(cx, size * 0.86f)
            lineTo(cx + headR * 0.72f, headY + headR * 1.02f)
            lineTo(cx + headR * 0.38f, headY + headR * 1.30f)
            lineTo(cx, size * 0.94f)
            lineTo(cx - headR * 0.38f, headY + headR * 1.30f)
            close()
        }
        canvas.drawPath(collar, paint)
        // Faixa de luz diagonal, clima de pôster.
        paint.color = SolTheme.withAlpha(0xFFFFFFFF.toInt(), 0x2E)
        val streak = Path().apply {
            moveTo(size * 0.08f, size.toFloat())
            lineTo(size * 0.52f, 0f)
            lineTo(size * 0.68f, 0f)
            lineTo(size * 0.28f, size.toFloat())
            close()
        }
        canvas.drawPath(streak, paint)
        val processed = CoverProcessor.process(bmp, fillMode)
        coverCache[key] = processed
        return processed
    }

    /** Seletor de cor personalizada: amostras grandes, toque aplica. */
    private fun showColorPicker(activity: Activity, onPicked: () -> Unit) {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                SolTheme.dp(activity, 20), SolTheme.dp(activity, 10),
                SolTheme.dp(activity, 20), SolTheme.dp(activity, 6)
            )
        }
        lateinit var dialog: AlertDialog
        val colors = Appearance.CUSTOM_COLORS
        var index = 0
        while (index < colors.size) {
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (j in 0 until 4) {
                if (index >= colors.size) break
                val (label, color) = colors[index]
                val swatch = Button(activity).apply {
                    text = if (SolTheme.appearance.accentCustom == color) "✓" else ""
                    textSize = 18f
                    setTextColor(ColorMath.onColor(color))
                    background = SolTheme.rounded(activity, color, 999)
                    contentDescription = label
                    layoutParams = LinearLayout.LayoutParams(
                        SolTheme.dp(activity, 56), SolTheme.dp(activity, 56)
                    ).apply {
                        setMargins(
                            SolTheme.dp(activity, 6), SolTheme.dp(activity, 6),
                            SolTheme.dp(activity, 6), SolTheme.dp(activity, 6)
                        )
                    }
                    setOnClickListener {
                        AppearanceStore.save(
                            activity,
                            SolTheme.appearance.copy(
                                colorMode = Appearance.COLOR_CUSTOM,
                                accentCustom = color,
                                download = SolTheme.appearance
                                    .effectiveDownload()
                                    .copy(accentCustom = 0)
                            )
                        )
                        Toast.makeText(
                            activity, "Cor $label aplicada ☀️", Toast.LENGTH_SHORT
                        ).show()
                        dialog.dismiss()
                        onPicked()
                    }
                }
                SolTheme.noBreak(swatch)
                rowView.addView(swatch)
                index++
            }
            container.addView(rowView)
        }
        val scroll = ScrollView(activity).apply { addView(container) }
        dialog = AlertDialog.Builder(activity)
            .setTitle("Cor personalizada")
            .setView(scroll)
            .setNeutralButton("Usar vermelho") { _, _ ->
                AppearanceStore.save(
                    activity,
                    SolTheme.appearance.copy(
                        colorMode = Appearance.COLOR_RED,
                        accentCustom = 0,
                        download = SolTheme.appearance
                            .effectiveDownload()
                            .copy(accentCustom = 0)
                    )
                )
                onPicked()
            }
            .setNegativeButton("Cancelar", null)
            .showMotion()
    }
}
