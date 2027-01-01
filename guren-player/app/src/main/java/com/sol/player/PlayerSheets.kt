package com.sol.player

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Folha inferior no desenho do Lark Player (2.13.0): sobe sobre
 * a tela com cantos superiores arredondados, alça no topo,
 * título + fechar, conteúdo rolável em cartões agrupados e
 * linhas com ícone, título, descrição e valor/interruptor à
 * direita. Fundo é o do tema — foto de fundo, opacidade e
 * holofote valem, com véu de legibilidade; destaques na cor do
 * aplicativo/Cor musical/paleta da capa de quem abre.
 *
 * Voltar, tocar fora ou no X fecha a folha e devolve exatamente
 * onde ele estava, sem interromper a música.
 */
object LarkSheet {

    // 2.13.1: folhas abertas por tela, para dispensar todas
    // quando a tela morre (callback tardio abrindo folha em
    // activity destruída derrubava o processo).
    private val openDialogs =
        java.util.Collections.newSetFromMap(
            java.util.WeakHashMap<Dialog, Boolean>()
        )

    fun dismissAll() {
        openDialogs.toList().forEach { dialog ->
            try {
                // Tela morrendo: fecha já, sem animar a saída.
                (dialog as? MotionDialog)?.dismissImmediately()
                    ?: dialog.dismiss()
            } catch (ignored: Exception) {
            }
        }
        openDialogs.clear()
    }

    class Sheet(
        val dialog: Dialog,
        val content: LinearLayout,
        val scroll: ScrollView
    )

    fun show(
        activity: Activity,
        title: String,
        subtitle: String? = null,
        build: (Sheet) -> Unit
    ): Sheet {
        val dialog = MotionDialog(activity).apply {
            kind = MotionDialog.Kind.SHEET
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.screenBackground()
            // Cantos superiores arredondados recortando o fundo
            // (foto de fundo inclusa), como a folha do Lark.
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val radius = SolTheme.dp(activity, 28).toFloat()
                    outline.setRoundRect(
                        0, 0, view.width,
                        view.height + radius.toInt(), radius
                    )
                }
            }
            setPadding(
                SolTheme.dp(activity, 16), SolTheme.dp(activity, 8),
                SolTheme.dp(activity, 16), SolTheme.dp(activity, 14)
            )
            elevation = SolTheme.dp(activity, 18).toFloat()
        }

        // Alça de arrastar (visual, como no Lark).
        root.addView(View(activity).apply {
            background = SolTheme.rounded(
                activity, SolTheme.surface3, 999
            )
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 44), SolTheme.dp(activity, 5)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = SolTheme.dp(activity, 10)
            }
            contentDescription = null
        })

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Cabeçalho opaco: conteúdo rolando não vaza por
            // trás do título.
            background = SolTheme.screenBackground()
        }
        val titles = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(SolTheme.title(activity, title, 20f).apply {
                maxLines = 2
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
        header.addView(
            SolTheme.iconButton(
                activity, R.drawable.ic_close,
                SolTheme.textPrimary, 48, 13
            ).apply {
                contentDescription = "Fechar"
                setOnClickListener { dialog.dismiss() }
            }
        )
        root.addView(header)
        // Divisor sob o cabeçalho: linha rolando não encosta
        // mais no subtítulo parecendo sobreposição.
        root.addView(View(activity).apply {
            setBackgroundColor(SolTheme.borderSoft)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 1)
            ).apply {
                topMargin = SolTheme.dp(activity, 8)
                bottomMargin = SolTheme.dp(activity, 4)
            }
        })

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // 2.14.1: fundo opaco no conteúdo rolável — sem
            // isso as linhas fantasmavam/duplicavam ao rolar
            // sobre o player (vídeo dele), principalmente com
            // foto de fundo translúcida atrás.
            background = SolTheme.screenBackground()
            setPadding(0, SolTheme.dp(activity, 4), 0, SolTheme.dp(activity, 6))
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            background = SolTheme.screenBackground()
            addView(content)
        }
        root.addView(scroll)

        val sheet = Sheet(dialog, content, scroll)
        // 2.13.1: folha nunca derruba o app — se montar falhar,
        // registra no Último log e avisa, sem fechar tudo.
        try {
            build(sheet)
        } catch (t: Throwable) {
            DownloadLog.log(
                "Folha '" + title + "' falhou ao montar: " +
                    t.javaClass.simpleName + ": " + t.message
            )
            Toast.makeText(
                activity,
                "Não consegui abrir esta tela agora.",
                Toast.LENGTH_SHORT
            ).show()
            return sheet
        }
        // 2.13.1: altura máxima decidida ANTES de mostrar.
        // Antes o ajuste era num post{} depois de abrir: a folha
        // nascia alta, encolhia em seguida e as linhas pareciam
        // sobrepostas/espremidas com a fonte grande.
        val maxHeight = (activity.resources.displayMetrics
            .heightPixels * 0.88f).toInt()
        val widthSpec = View.MeasureSpec.makeMeasureSpec(
            activity.resources.displayMetrics.widthPixels,
            View.MeasureSpec.EXACTLY
        )
        root.measure(
            widthSpec,
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        if (root.measuredHeight > maxHeight) {
            val excess = root.measuredHeight - maxHeight
            scroll.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (scroll.measuredHeight - excess)
                    .coerceAtLeast(SolTheme.dp(activity, 220))
            )
        }

        // Remede com a altura já limitada: a subida começa
        // exatamente da altura real da folha.
        root.measure(
            widthSpec,
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )

        // Janela cheia com véu próprio: a folha sobe/desce
        // dentro dela, sem redimensionar janela no meio do
        // movimento (era isso que fantasmava as linhas ao
        // rolar, junto do fundo translúcido). O véu é quem
        // escurece atrás e recebe o toque fora para fechar.
        val scrim = View(activity).apply {
            setBackgroundColor(0x8C000000.toInt())
            isClickable = true
            contentDescription = "Fechar"
            setOnClickListener { dialog.dismiss() }
        }
        val container = FrameLayout(activity).apply {
            addView(
                scrim,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                root,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                )
            )
        }
        dialog.motionRoot = root
        dialog.motionScrim = scrim
        dialog.internalOnDismiss = { openDialogs.remove(dialog) }
        dialog.setContentView(container)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            setDimAmount(0f)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Formulário em folha: teclado empurra a folha
            // para cima em vez de cobrir o campo/botão.
            setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            )
        }
        dialog.setCanceledOnTouchOutside(true)
        if (activity.isFinishing || activity.isDestroyed) {
            return sheet
        }
        try {
            openDialogs.add(dialog)
            dialog.show()
        } catch (t: Throwable) {
            openDialogs.remove(dialog)
            DownloadLog.log(
                "Folha '" + title + "' falhou ao abrir: " +
                    t.javaClass.simpleName + ": " + t.message
            )
            return sheet
        }
        return sheet
    }

    /** Seção com título + cartão agrupado, como nas configurações do Lark. */
    fun section(
        activity: Activity,
        parent: LinearLayout,
        label: String
    ): LinearLayout = SettingsUi.section(activity, parent, label)

    private fun dividerIfNeeded(activity: Activity, parent: LinearLayout) {
        if (parent.childCount == 0) return
        parent.addView(View(activity).apply {
            setBackgroundColor(SolTheme.borderSoft)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 1)
            ).apply {
                marginStart = SolTheme.dp(activity, 62)
                marginEnd = SolTheme.dp(activity, 14)
            }
        })
    }

    private fun iconCircle(
        activity: Activity,
        iconRes: Int,
        accent: Int,
        danger: Boolean = false
    ): FrameLayout {
        val tint = if (danger) SolTheme.danger else accent
        return FrameLayout(activity).apply {
            background = SolTheme.rounded(
                activity,
                SolTheme.withAlpha(tint, 0x2E),
                999, SolTheme.withAlpha(tint, 0x55)
            )
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 42), SolTheme.dp(activity, 42)
            ).apply { marginEnd = SolTheme.dp(activity, 12) }
            addView(ImageView(activity).apply {
                setImageResource(iconRes)
                setColorFilter(tint)
                val pad = SolTheme.dp(activity, 10)
                setPadding(pad, pad, pad, pad)
                contentDescription = null
            }, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
    }

    private fun texts(
        activity: Activity,
        title: String,
        subtitle: String?,
        danger: Boolean = false,
        value: String? = null,
        valueColor: Int = SolTheme.accent
    ): LinearLayout {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        column.addView(SolTheme.body(activity, title, 15.5f, true).apply {
            setLineSpacing(0f, 1.2f)
            // 2.13.1: título nunca quebra no meio da palavra
            // ("Temporizad/or") — no máximo 2 linhas inteiras.
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (danger) setTextColor(SolTheme.danger)
        })
        if (!subtitle.isNullOrBlank()) {
            column.addView(SolTheme.caption(activity, subtitle, 13f).apply {
                setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                setLineSpacing(0f, 1.25f)
            })
        }
        if (!value.isNullOrBlank()) {
            // 2.13.1: valor embaixo do título, na cor de
            // destaque. À direita ele espremia a coluna de
            // texto até virar letra a letra na vertical
            // ("Qualidade do vídeo") com a fonte grande.
            column.addView(
                SolTheme.body(activity, value, 14f, true).apply {
                    setTextColor(valueColor)
                    setPadding(0, SolTheme.dp(activity, 3), 0, 0)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            )
        }
        return column
    }

    /**
     * Linha de ação Lark: ícone em círculo, título + descrição,
     * valor opcional e seta à direita. [helpKey] põe o "?" que
     * só explica, sem acionar a linha.
     */
    fun actionRow(
        activity: Activity,
        parent: LinearLayout,
        iconRes: Int,
        title: String,
        subtitle: String? = null,
        value: String? = null,
        accent: Int,
        helpKey: String? = null,
        danger: Boolean = false,
        showChevron: Boolean = true,
        action: () -> Unit
    ): View {
        dividerIfNeeded(activity, parent)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(activity, 62)
            background = SolTheme.ripple(
                SolTheme.rounded(activity, Color.TRANSPARENT, 14)
            )
            setPadding(
                SolTheme.dp(activity, 10), SolTheme.dp(activity, 10),
                SolTheme.dp(activity, 6), SolTheme.dp(activity, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            tag = title
            contentDescription = if (value.isNullOrBlank()) {
                title
            } else {
                "$title: $value"
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        row.addView(iconCircle(activity, iconRes, accent, danger))
        row.addView(
            texts(activity, title, subtitle, danger, value, accent),
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        if (helpKey != null) row.addView(HelpUi.button(activity, helpKey))
        if (showChevron) {
            row.addView(TextView(activity).apply {
                text = "›"
                textSize = 24f
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(SolTheme.textHint)
                layoutParams = LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 26),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
        }
        parent.addView(row)
        return row
    }

    /** Linha com interruptor; tocar na linha alterna, "?" só explica. */
    fun switchRow(
        activity: Activity,
        parent: LinearLayout,
        iconRes: Int,
        title: String,
        subtitle: String? = null,
        checked: Boolean,
        accent: Int,
        helpKey: String? = null,
        onChange: (Boolean) -> Unit
    ): View {
        dividerIfNeeded(activity, parent)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(activity, 62)
            background = SolTheme.ripple(
                SolTheme.rounded(activity, Color.TRANSPARENT, 14)
            )
            setPadding(
                SolTheme.dp(activity, 10), SolTheme.dp(activity, 10),
                SolTheme.dp(activity, 10), SolTheme.dp(activity, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            tag = title
        }
        row.addView(iconCircle(activity, iconRes, accent))
        row.addView(
            texts(activity, title, subtitle),
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        if (helpKey != null) row.addView(HelpUi.button(activity, helpKey))
        val toggle = Switch(activity).apply {
            isChecked = checked
            thumbTintList = android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(accent, SolTheme.textHint)
            )
            trackTintList = android.content.res.ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(
                    SolTheme.withAlpha(accent, 0x66),
                    SolTheme.surface3
                )
            )
            contentDescription = title
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.addView(toggle)
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        parent.addView(row)
        return row
    }


    /**
     * Confirmação destrutiva em folha (2.13.0): mensagem clara,
     * botão de excluir em vermelho e cancelar discreto — nada
     * de diálogo antigo com botão amarelo. Só age no toque.
     */
    fun confirmDanger(
        activity: Activity,
        title: String,
        message: String,
        confirmLabel: String,
        onConfirm: () -> Unit
    ) {
        show(activity, title) { sheet ->
            sheet.content.addView(
                SolTheme.body(activity, message, 15f).apply {
                    setLineSpacing(0f, 1.35f)
                    setPadding(
                        SolTheme.dp(activity, 4),
                        SolTheme.dp(activity, 10),
                        SolTheme.dp(activity, 4),
                        SolTheme.dp(activity, 4)
                    )
                }
            )
            val danger = SolTheme.dangerButton(activity, confirmLabel) {
                sheet.dialog.dismiss()
                onConfirm()
            }
            danger.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 54)
            ).apply { topMargin = SolTheme.dp(activity, 18) }
            sheet.content.addView(danger)
            val cancel = SolTheme.secondaryButton(activity, "Cancelar") {
                sheet.dialog.dismiss()
            }
            cancel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 54)
            ).apply { topMargin = SolTheme.dp(activity, 10) }
            sheet.content.addView(cancel)
        }
    }

    /**
     * Formulário em folha (2.13.0): mensagem, campos e botão
     * principal na identidade — substitui diálogo antigo com
     * campo e botão amarelo (salvar fila, editar, nova
     * playlist/coleção, letra manual).
     */
    fun form(
        activity: Activity,
        title: String,
        message: String?,
        body: View,
        confirmLabel: String,
        extraLabel: String? = null,
        onExtra: (() -> Unit)? = null,
        onConfirm: () -> Unit
    ) {
        show(activity, title) { sheet ->
            if (!message.isNullOrBlank()) {
                sheet.content.addView(
                    SolTheme.caption(activity, message, 13.5f).apply {
                        setLineSpacing(0f, 1.35f)
                        setPadding(
                            SolTheme.dp(activity, 4),
                            SolTheme.dp(activity, 8),
                            SolTheme.dp(activity, 4),
                            SolTheme.dp(activity, 2)
                        )
                    }
                )
            }
            sheet.content.addView(body)
            val confirm = SolTheme.primaryButton(activity, confirmLabel) {
                sheet.dialog.dismiss()
                onConfirm()
            }
            confirm.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 54)
            ).apply { topMargin = SolTheme.dp(activity, 16) }
            sheet.content.addView(confirm)
            if (extraLabel != null && onExtra != null) {
                val extra = SolTheme.secondaryButton(activity, extraLabel) {
                    sheet.dialog.dismiss()
                    onExtra()
                }
                extra.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    SolTheme.dp(activity, 54)
                ).apply { topMargin = SolTheme.dp(activity, 10) }
                sheet.content.addView(extra)
            }
            val cancel = SolTheme.secondaryButton(activity, "Cancelar") {
                sheet.dialog.dismiss()
            }
            cancel.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                SolTheme.dp(activity, 54)
            ).apply { topMargin = SolTheme.dp(activity, 10) }
            sheet.content.addView(cancel)
        }
    }
}

/**
 * Lógica pura da ficha nova e das configurações do player
 * (2.13.0), testável na JVM: ordem/visibilidade das ações,
 * campos de detalhes sem parede de texto e rótulos de estado.
 */
object SongSheetOps {

    data class InfoField(val label: String, val value: String)

    /**
     * Ações da ficha na ordem exibida. Nenhuma ação que a ficha
     * antiga tinha some: vídeo original/copiar link só com
     * registro de download, remover da coleção só dentro de uma
     * coleção, letra/compartilhar conforme a tela que abre.
     */
    fun actionKeys(
        hasVideo: Boolean,
        inCollection: Boolean,
        hasLyrics: Boolean,
        hasShare: Boolean,
        inPlaylist: Boolean = false
    ): List<String> {
        val keys = ArrayList<String>()
        keys.add("play_next")
        keys.add("add_queue")
        keys.add("favorite")
        keys.add("add_playlist")
        keys.add("add_collection")
        if (inCollection) keys.add("remove_collection")
        if (inPlaylist) keys.add("remove_playlist")
        if (hasLyrics) keys.add("lyrics")
        keys.add("edit")
        if (hasShare) keys.add("share")
        keys.add("ringtone")
        if (hasVideo) {
            keys.add("open_video")
            keys.add("copy_link")
        }
        keys.add("delete")
        return keys
    }

    /**
     * Detalhes em grade discreta: campo sem dado some em vez de
     * virar "não registrado" repetido; canal/baixada só aparecem
     * quando o registro de download casa com a música.
     */
    fun infoFields(
        durationLabel: String,
        sizeLabel: String?,
        formatLabel: String?,
        qualityLabel: String?,
        folder: String?,
        channelName: String?,
        downloadedAtLabel: String?,
        inLibrarySinceLabel: String?,
        plays: Int,
        lastPlayedLabel: String?
    ): List<InfoField> {
        val fields = ArrayList<InfoField>()
        fun add(label: String, value: String?) {
            if (!value.isNullOrBlank()) fields.add(InfoField(label, value))
        }
        add("Duração", durationLabel)
        add("Tamanho", sizeLabel)
        add("Formato", formatLabel)
        add("Qualidade", qualityLabel)
        add("Pasta", folder)
        add("Canal de origem", channelName)
        add("Baixada em", downloadedAtLabel)
        add("Na biblioteca desde", inLibrarySinceLabel)
        fields.add(
            InfoField(
                "Vezes ouvida",
                if (plays == 1) "1 vez" else "$plays vezes"
            )
        )
        add("Última vez", lastPlayedLabel)
        return fields
    }

    fun crossfadeLabel(seconds: Int): String =
        if (seconds <= 0) "Desligado" else "${seconds}s"

    fun speedLabel(speed: Float): String =
        if (speed == speed.toInt().toFloat()) {
            "${speed.toInt()}x"
        } else {
            "${speed}x"
        }

    /**
     * Item marcado no temporizador (2.14.0): restante fora da
     * lista (14 min) nunca marca "Desligado" com timer ativo;
     * sem correspondência, nenhum item marcado (-1).
     */
    fun sleepCheckedIndex(
        values: IntArray, active: Boolean, remainingMinutes: Int
    ): Int {
        if (!active) return values.indexOf(0).coerceAtLeast(0)
        return values.indexOf(remainingMinutes)
    }

    fun sleepLabel(active: Boolean, remainingMinutes: Int): String =
        if (!active) {
            "Desligado"
        } else {
            "Para em ${remainingMinutes.coerceAtLeast(1)} min"
        }
}

/** Ações que a tela que abre a ficha sabe fazer (nada se perde). */
class SongSheetActions(
    val isFavorite: Boolean,
    /** Null no player: a música da ficha já é a que está tocando. */
    val onPlayNow: (() -> Unit)? = null,
    val onPlayNext: () -> Unit,
    val onAddToQueue: () -> Unit,
    /** Alterna e devolve o novo estado, para a linha atualizar. */
    val onToggleFavorite: () -> Boolean,
    val onAddToPlaylist: () -> Unit,
    val onAddToCollection: () -> Unit,
    val onRemoveFromCollection: (() -> Unit)? = null,
    val onRemoveFromPlaylist: (() -> Unit)? = null,
    val onLyrics: (() -> Unit)? = null,
    val onEdit: () -> Unit,
    val onShare: (() -> Unit)? = null,
    val onDelete: () -> Unit
)

/**
 * Ficha da música remodelada (2.13.0), inspiração Lark: folha
 * inferior com capa à esquerda, título/artista, tocar agora em
 * destaque, ações em linhas com ícone, detalhes em grade e
 * excluir separado em vermelho. Substitui o diálogo antigo de
 * parede de texto do player e da biblioteca — as duas telas
 * abrem a mesma ficha, sem código duplicado divergindo.
 */
object SongSheetUi {

    /** Registro de download que casa com a música, se houver. */
    fun matchedRecord(
        activity: Activity,
        song: Song
    ): DownloadedRecord? {
        return try {
            val records = DownloadStore(activity).downloadedRecords()
                .filter { it.isAudio }
            val fileName = song.path.replace('\\', '/')
                .substringAfterLast('/')
            records.firstOrNull {
                it.uri.isNotBlank() && it.uri == song.uri
            } ?: records.firstOrNull {
                it.fileName.isNotBlank() &&
                    it.fileName.equals(fileName, ignoreCase = true)
            } ?: records.firstOrNull {
                it.title.isNotBlank() &&
                    normalizeForMatch(it.title) ==
                    normalizeForMatch(song.title) &&
                    (it.channelName.isBlank() ||
                        normalizeForMatch(it.channelName) ==
                        normalizeForMatch(song.folderName) ||
                        normalizeForMatch(it.channelName) ==
                        normalizeForMatch(song.artist))
            }
        } catch (ignored: Exception) {
            null
        }
    }

    private fun formatDateTime(ms: Long): String =
        java.text.SimpleDateFormat(
            "dd/MM/yyyy 'às' HH:mm", java.util.Locale("pt", "BR")
        ).format(java.util.Date(ms))

    fun show(
        activity: Activity,
        song: Song,
        accent: Int,
        actions: SongSheetActions
    ) {
        val record = matchedRecord(activity, song)
        val videoUrl = record?.videoId
            ?.takeIf { it.isNotBlank() }
            ?.let { "https://www.youtube.com/watch?v=$it" }
        var favorite = actions.isFavorite

        LarkSheet.show(activity, "Ficha da música") { sheet ->
            val content = sheet.content
            val dialog = sheet.dialog

            // Cabeçalho: capa à esquerda, título/artista ao lado.
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    SolTheme.dp(activity, 2), SolTheme.dp(activity, 6),
                    SolTheme.dp(activity, 2), SolTheme.dp(activity, 2)
                )
            }
            val cover = ImageView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 84), SolTheme.dp(activity, 84)
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(SolTheme.surface2)
                contentDescription = "Capa de ${song.title}"
                tag = song.id
            }
            SolTheme.clipCover(cover, 16)
            header.addView(cover)
            AlbumArtLoader.loadAsync(activity, song, 320) { bmp ->
                if (cover.tag != song.id) return@loadAsync
                when (coverDisplayState(true, bmp != null)) {
                    CoverDisplayState.COVER ->
                        SolTheme.applyCoverBitmap(cover, bmp!!)
                    CoverDisplayState.NO_COVER -> cover.setImageBitmap(
                        AppearanceUi.previewCoverBitmap(
                            (song.id % 6).toInt().let {
                                if (it < 0) it + 6 else it
                            },
                            Appearance.FILL_CROP
                        )
                    )
                    CoverDisplayState.LOADING -> Unit
                }
            }
            val headerTexts = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(SolTheme.dp(activity, 14), 0, 0, 0)
            }
            headerTexts.addView(
                SolTheme.title(activity, song.title, 19f).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            )
            if (song.artist.isNotBlank()) {
                headerTexts.addView(
                    SolTheme.body(activity, song.artist, 15f, true)
                        .apply {
                            setTextColor(accent)
                            maxLines = 1
                            ellipsize =
                                android.text.TextUtils.TruncateAt.END
                            setPadding(
                                0, SolTheme.dp(activity, 3), 0, 0
                            )
                        }
                )
            }
            val meta = songMetaLine(song.artist, song.album)
                .removePrefix(song.artist).trim()
                .removePrefix("•").trim()
            val metaLine = listOf(
                meta,
                MusicRepository.formatDuration(song.duration)
            ).filter { it.isNotBlank() }.joinToString(" • ")
            headerTexts.addView(
                SolTheme.caption(activity, metaLine, 13f).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, SolTheme.dp(activity, 3), 0, 0)
                }
            )
            header.addView(
                headerTexts,
                LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            )
            content.addView(header)

            // Tocar agora em destaque (na biblioteca); no player
            // a música já é a atual e o botão não aparece.
            if (actions.onPlayNow != null) {
                content.addView(
                    SolTheme.primaryButton(activity, "▶  Tocar agora") {
                        dialog.dismiss()
                        actions.onPlayNow.invoke()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            SolTheme.dp(activity, 54)
                        ).apply {
                            topMargin = SolTheme.dp(activity, 14)
                        }
                    }
                )
            }

            val actionsCard = LarkSheet.section(activity, content, "Ações")
            fun dismissThen(action: () -> Unit) {
                dialog.dismiss()
                action()
            }
            for (key in SongSheetOps.actionKeys(
                hasVideo = videoUrl != null,
                inCollection = actions.onRemoveFromCollection != null,
                inPlaylist = actions.onRemoveFromPlaylist != null,
                hasLyrics = actions.onLyrics != null,
                hasShare = actions.onShare != null
            )) {
                when (key) {
                    "play_next" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_next,
                        "Tocar a seguir",
                        "Entra logo depois da música atual",
                        accent = accent, showChevron = false
                    ) { dismissThen(actions.onPlayNext) }
                    "add_queue" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_queue,
                        "Adicionar à fila",
                        "Vai para o fim da fila de reprodução",
                        accent = accent, showChevron = false
                    ) { dismissThen(actions.onAddToQueue) }
                    "favorite" -> {
                        lateinit var row: View
                        fun paintFavorite() {
                            val icon = (row as? ViewGroup)
                                ?.getChildAt(0) as? ViewGroup
                            (icon?.getChildAt(0) as? ImageView)
                                ?.setImageResource(
                                    if (favorite) {
                                        R.drawable.ic_heart_filled
                                    } else {
                                        R.drawable.ic_heart
                                    }
                                )
                            val texts = (row as? ViewGroup)
                                ?.getChildAt(1) as? ViewGroup
                            (texts?.getChildAt(0) as? TextView)?.text =
                                if (favorite) {
                                    "Favoritada"
                                } else {
                                    "Favoritar"
                                }
                            (texts?.getChildAt(1) as? TextView)?.text =
                                if (favorite) {
                                    "Toque para tirar das favoritas"
                                } else {
                                    "Guarda nas favoritas"
                                }
                        }
                        row = LarkSheet.actionRow(
                            activity, actionsCard,
                            if (favorite) {
                                R.drawable.ic_heart_filled
                            } else {
                                R.drawable.ic_heart
                            },
                            if (favorite) "Favoritada" else "Favoritar",
                            if (favorite) {
                                "Toque para tirar das favoritas"
                            } else {
                                "Guarda nas favoritas"
                            },
                            accent = accent, showChevron = false
                        ) {
                            favorite = actions.onToggleFavorite()
                            paintFavorite()
                        }
                    }
                    "add_playlist" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_playlist,
                        "Adicionar à playlist", null,
                        accent = accent
                    ) { dismissThen(actions.onAddToPlaylist) }
                    "add_collection" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_folder,
                        "Adicionar à coleção",
                        "Coleção por tema, montada por você",
                        accent = accent
                    ) { dismissThen(actions.onAddToCollection) }
                    "remove_collection" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_close,
                        "Remover desta coleção",
                        "Sai da coleção, a música continua na biblioteca",
                        accent = accent, showChevron = false
                    ) {
                        dismissThen {
                            actions.onRemoveFromCollection?.invoke()
                        }
                    }
                    "remove_playlist" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_close,
                        "Remover desta playlist",
                        "Sai da playlist, a música continua na biblioteca",
                        accent = accent, showChevron = false
                    ) {
                        dismissThen {
                            actions.onRemoveFromPlaylist?.invoke()
                        }
                    }
                    "lyrics" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_lyrics,
                        "Letra",
                        "Sincronizada com a música, quando tiver",
                        accent = accent
                    ) { dismissThen { actions.onLyrics?.invoke() } }
                    "edit" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_edit,
                        "Editar",
                        "Título, artista e álbum",
                        accent = accent
                    ) { dismissThen(actions.onEdit) }
                    "share" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_share,
                        "Compartilhar",
                        "Manda o arquivo da música",
                        accent = accent, showChevron = false
                    ) { dismissThen { actions.onShare?.invoke() } }
                    "ringtone" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_bell,
                        "Definir como toque",
                        "Vira o toque de ligação do celular",
                        accent = accent, showChevron = false
                    ) { dismissThen { Ringtone.use(activity, song) } }
                    "open_video" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_youtube,
                        "Abrir vídeo original",
                        record?.channelName?.takeIf { it.isNotBlank() },
                        accent = accent, showChevron = false
                    ) {
                        dismissThen {
                            try {
                                activity.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse(videoUrl)
                                    )
                                )
                            } catch (ignored: Exception) {
                                Toast.makeText(
                                    activity,
                                    "Não consegui abrir o link.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                    "copy_link" -> LarkSheet.actionRow(
                        activity, actionsCard, R.drawable.ic_link,
                        "Copiar link do vídeo", null,
                        accent = accent, showChevron = false
                    ) {
                        val clipboard = activity.getSystemService(
                            Context.CLIPBOARD_SERVICE
                        ) as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText(
                                "Vídeo original", videoUrl
                            )
                        )
                        Toast.makeText(
                            activity, "Link copiado", Toast.LENGTH_SHORT
                        ).show()
                    }
                    "delete" -> Unit // cartão próprio, abaixo
                }
            }

            // Detalhes em grade de duas colunas.
            val detailsCard = LarkSheet.section(activity, content, "Detalhes")
            val sizeBytes = when {
                song.sizeBytes > 0 -> song.sizeBytes
                record != null && record.sizeBytes > 0 ->
                    record.sizeBytes
                else -> try {
                    File(song.path).length()
                } catch (ignored: Exception) {
                    0L
                }
            }
            val extension = song.path.substringAfterLast('.', "")
                .uppercase().takeIf { it.isNotBlank() }
            val formatLabel = listOfNotNull(
                extension,
                record?.formatLabel?.takeIf { it.isNotBlank() }
            ).joinToString(" • ").takeIf { it.isNotBlank() }
            val plays = PlayCountStore.counts(activity)[song.id] ?: 0
            val lastPlayed = LastPlayedStore.all(activity)[song.id] ?: 0L
            val fields = SongSheetOps.infoFields(
                durationLabel =
                    MusicRepository.formatDuration(song.duration),
                sizeLabel = if (sizeBytes > 0) {
                    StorageOps.formatBytes(sizeBytes)
                } else {
                    null
                },
                formatLabel = formatLabel,
                qualityLabel = null,
                folder = song.folder.takeIf { it.isNotBlank() },
                channelName = record?.channelName
                    ?.takeIf { it.isNotBlank() },
                downloadedAtLabel =
                    if (record != null && record.downloadedAt > 0) {
                        formatDateTime(record.downloadedAt)
                    } else {
                        null
                    },
                inLibrarySinceLabel = if (song.dateAdded > 0) {
                    formatDateTime(song.dateAdded * 1000)
                } else {
                    null
                },
                plays = plays,
                lastPlayedLabel = if (lastPlayed > 0) {
                    formatDateTime(lastPlayed)
                } else {
                    null
                }
            )
            val grid = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    SolTheme.dp(activity, 14), SolTheme.dp(activity, 8),
                    SolTheme.dp(activity, 14), SolTheme.dp(activity, 10)
                )
            }
            detailsCard.addView(grid)
            // Qualidade real do arquivo entra quando a leitura
            // terminar, sem travar a folha.
            fun renderGrid(extra: SongSheetOps.InfoField?) {
                grid.removeAllViews()
                val all = if (extra == null) {
                    fields
                } else {
                    fields.toMutableList().apply {
                        val at = indexOfFirst { it.label == "Formato" }
                        add(if (at >= 0) at + 1 else size, extra)
                    }
                }
                var index = 0
                while (index < all.size) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            if (index > 0) {
                                topMargin = SolTheme.dp(activity, 12)
                            }
                        }
                    }
                    for (column in 0..1) {
                        val field = all.getOrNull(index + column)
                        val cell = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                            ).apply {
                                if (column == 0) {
                                    marginEnd = SolTheme.dp(activity, 12)
                                }
                            }
                        }
                        if (field != null) {
                            cell.addView(
                                SolTheme.caption(
                                    activity,
                                    field.label.uppercase(), 11f
                                ).apply {
                                    setTextColor(SolTheme.textHint)
                                    typeface = Typeface.create(
                                        Typeface.DEFAULT, Typeface.BOLD
                                    )
                                    letterSpacing = 0.06f
                                }
                            )
                            cell.addView(
                                SolTheme.body(
                                    activity, field.value, 14.5f, true
                                ).apply {
                                    setPadding(
                                        0, SolTheme.dp(activity, 2), 0, 0
                                    )
                                    setLineSpacing(0f, 1.25f)
                                    setTextIsSelectable(true)
                                }
                            )
                        }
                        row.addView(cell)
                    }
                    grid.addView(row)
                    index += 2
                }
            }
            renderGrid(null)
            Thread {
                val extra = try {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(
                            activity, Uri.parse(song.uri)
                        )
                        val bitrate = retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_BITRATE
                        )?.toLongOrNull()
                        val mime = retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_MIMETYPE
                        )
                        val parts = ArrayList<String>()
                        if (bitrate != null && bitrate > 0) {
                            parts.add("${bitrate / 1000} kbps")
                        }
                        if (!mime.isNullOrBlank()) parts.add(mime)
                        if (parts.isEmpty()) {
                            null
                        } else {
                            SongSheetOps.InfoField(
                                "Qualidade",
                                parts.joinToString(" • ")
                            )
                        }
                    } finally {
                        try {
                            retriever.release()
                        } catch (ignored: Exception) {
                        }
                    }
                } catch (ignored: Exception) {
                    null
                }
                if (extra != null) {
                    activity.runOnUiThread {
                        if (dialog.isShowing) renderGrid(extra)
                    }
                }
            }.start()

            // Excluir separado, em vermelho, com confirmação na
            // tela que abre (nunca apaga sem ele confirmar).
            val dangerCard = LarkSheet.section(activity, content, "Arquivo")
            LarkSheet.actionRow(
                activity, dangerCard, R.drawable.ic_trash,
                "Excluir do celular",
                "Apaga o arquivo de música do celular",
                accent = accent, danger = true, showChevron = false
            ) { dismissThen(actions.onDelete) }
        }
    }
}

/** Devolutivas para o player atualizar os controles visíveis. */
class PlayerSettingsCallbacks(
    val onEqualizer: () -> Unit,
    val onLyrics: () -> Unit,
    val onSpeedChanged: () -> Unit,
    val onSleepChanged: () -> Unit,
    val onBeatChanged: (Boolean) -> Unit
)

/**
 * Configurações de reprodução no desenho do Lark (2.13.0),
 * abertas pela engrenagem do player: folha inferior agrupada
 * (Som / Reprodução / Downloads) com tudo que já existia —
 * equalizador, crossfade, volume nivelado, pular silêncio,
 * velocidade, temporizador, visual da batida, letra e
 * qualidade de download. 2.13.1: é aqui que moram velocidade,
 * temporizador, equalizador e volume — a barra e o "A seguir"
 * saíram do player a pedido dele. Mudar aqui vale na hora e a
 * folha fica no mesmo lugar da rolagem.
 */
object PlayerSettingsUi {

    fun show(
        activity: Activity,
        accent: Int,
        callbacks: PlayerSettingsCallbacks
    ) {
        LarkSheet.show(
            activity, "Configurações de reprodução",
            "Vale na hora, sem sair do player"
        ) { sheet ->
            var rendering = false
            var renderImpl: (Boolean) -> Unit = {}
            fun render(keepScroll: Boolean = false) {
                // 2.13.1: reconstruir fora da entrega do toque,
                // com rede de segurança (ver QueueUi).
                if (rendering) return
                rendering = true
                sheet.content.post {
                    rendering = false
                    try {
                        renderImpl(keepScroll)
                    } catch (t: Throwable) {
                        DownloadLog.log(
                            "Configurações do player falharam: " +
                                t.javaClass.simpleName + ": " +
                                t.message
                        )
                    }
                }
            }

            fun renderNow(keepScroll: Boolean = false) {
                val scrollY = if (keepScroll) sheet.scroll.scrollY else 0
                val content = sheet.content
                content.removeAllViews()

                // ---- Som ----
                val sound = LarkSheet.section(activity, content, "Som")
                LarkSheet.actionRow(
                    activity, sound, R.drawable.ic_equalizer,
                    "Equalizador",
                    "Graves, médios e agudos do seu jeito",
                    value = PlayerManager.eqStateLabel(),
                    accent = accent, helpKey = "equalizador"
                ) {
                    sheet.dialog.dismiss()
                    callbacks.onEqualizer()
                }
                LarkSheet.actionRow(
                    activity, sound, R.drawable.ic_crossfade,
                    "Crossfade",
                    "Mistura o fim com a próxima música",
                    value = SongSheetOps.crossfadeLabel(
                        PlayerManager.crossfadeSeconds
                    ),
                    accent = accent, helpKey = "crossfade"
                ) {
                    val options = SolSettings.CROSSFADE_OPTIONS
                    val labels = options.map {
                        if (it == 0) "Desligado" else "$it segundos"
                    }
                    HelpUi.choiceDialog(
                        activity, "Crossfade", "crossfade", labels,
                        options.indexOf(PlayerManager.crossfadeSeconds)
                            .coerceAtLeast(0)
                    ) { which ->
                        PlayerManager.setCrossfadeSeconds(
                            activity, options[which]
                        )
                        Toast.makeText(
                            activity,
                            if (options[which] == 0) {
                                "Crossfade desligado"
                            } else {
                                "Crossfade de ${options[which]}s ligado"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                        render(keepScroll = true)
                    }
                }
                LarkSheet.switchRow(
                    activity, sound, R.drawable.ic_volume,
                    "Volume nivelado",
                    "Uma música não estoura depois da outra",
                    checked = PlayerManager.normalizeVolume,
                    accent = accent, helpKey = "volume_nivelado"
                ) { checked ->
                    PlayerManager.setNormalizeVolume(activity, checked)
                }
                LarkSheet.switchRow(
                    activity, sound, R.drawable.ic_next,
                    "Pular silêncio",
                    "Corta o silêncio do começo e do fim",
                    checked = PlayerManager.skipSilence,
                    accent = accent, helpKey = "pular_silencio"
                ) { checked ->
                    PlayerManager.setSkipSilence(activity, checked)
                }

                // Volume do aparelho (2.13.1: saiu da barra do
                // player, mora aqui na engrenagem).
                run {
                    val audio = activity.getSystemService(
                        Context.AUDIO_SERVICE
                    ) as android.media.AudioManager
                    val volumeBox = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(
                            SolTheme.dp(activity, 14),
                            SolTheme.dp(activity, 12),
                            SolTheme.dp(activity, 14),
                            SolTheme.dp(activity, 8)
                        )
                    }
                    volumeBox.addView(
                        SolTheme.body(activity, "Volume", 15.5f, true)
                    )
                    val seek = android.widget.SeekBar(activity).apply {
                        max = audio.getStreamMaxVolume(
                            android.media.AudioManager.STREAM_MUSIC
                        )
                        progress = audio.getStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC
                        )
                        contentDescription = "Volume"
                        progressDrawable = NeoUi.progress(
                            activity, accent
                        )
                        thumb = NeoUi.thumb(activity, accent)
                        setOnSeekBarChangeListener(
                            object :
                                android.widget.SeekBar
                                    .OnSeekBarChangeListener {
                                override fun onProgressChanged(
                                    sb: android.widget.SeekBar?,
                                    progress: Int,
                                    fromUser: Boolean
                                ) {
                                    if (fromUser) {
                                        audio.setStreamVolume(
                                            android.media.AudioManager
                                                .STREAM_MUSIC,
                                            progress, 0
                                        )
                                    }
                                }

                                override fun onStartTrackingTouch(
                                    sb: android.widget.SeekBar?
                                ) {
                                }

                                override fun onStopTrackingTouch(
                                    sb: android.widget.SeekBar?
                                ) {
                                }
                            }
                        )
                    }
                    volumeBox.addView(seek)
                    sound.addView(volumeBox)
                }

                // ---- Reprodução ----
                val playback = LarkSheet.section(
                    activity, content, "Reprodução"
                )
                LarkSheet.actionRow(
                    activity, playback, R.drawable.ic_speed,
                    "Velocidade",
                    "Mais rápido ou mais devagar, sem mudar o tom",
                    value = SongSheetOps.speedLabel(
                        PlayerManager.playbackSpeed
                    ),
                    accent = accent, helpKey = "velocidade"
                ) {
                    val speeds = PlayerManager.speedOptions
                    HelpUi.choiceDialog(
                        activity, "Velocidade", "velocidade",
                        speeds.map { SongSheetOps.speedLabel(it) },
                        speeds.indexOf(PlayerManager.playbackSpeed)
                            .coerceAtLeast(0)
                    ) { which ->
                        PlayerManager.setSpeed(speeds[which])
                        callbacks.onSpeedChanged()
                        render(keepScroll = true)
                    }
                }
                LarkSheet.actionRow(
                    activity, playback, R.drawable.ic_timer,
                    "Temporizador",
                    "Para de tocar sozinho depois do tempo",
                    value = SongSheetOps.sleepLabel(
                        PlayerManager.sleepTimerActive,
                        PlayerManager.sleepTimerRemainingMinutes()
                    ),
                    accent = accent, helpKey = "timer_sono"
                ) {
                    val labels = listOf(
                        "Desligado", "15 min", "30 min",
                        "45 min", "60 min"
                    )
                    val values = intArrayOf(0, 15, 30, 45, 60)
                    val current = if (!PlayerManager.sleepTimerActive) {
                        0
                    } else {
                        PlayerManager.sleepTimerRemainingMinutes()
                    }
                    HelpUi.choiceDialog(
                        activity, "Temporizador", "timer_sono",
                        labels,
                        SongSheetOps.sleepCheckedIndex(
                            values,
                            PlayerManager.sleepTimerActive, current
                        )
                    ) { which ->
                        PlayerManager.setSleepTimer(values[which])
                        callbacks.onSleepChanged()
                        Toast.makeText(
                            activity,
                            if (values[which] == 0) {
                                "Temporizador desligado"
                            } else {
                                "Para de tocar em ${values[which]} min"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                        render(keepScroll = true)
                    }
                }
                LarkSheet.switchRow(
                    activity, playback, R.drawable.ic_beat,
                    "Visual que reage à batida",
                    "Visual seguindo a música no player",
                    checked = SolTheme.appearance.beatVisualizer,
                    accent = accent, helpKey = "visual_batida"
                ) { checked ->
                    AppearanceStore.save(
                        activity,
                        SolTheme.appearance.copy(beatVisualizer = checked)
                    )
                    callbacks.onBeatChanged(checked)
                }
                // Estilo do visual: prévias animadas tocáveis,
                // aplicam na hora no player atrás da folha, sem
                // reconstruir a folha nem pular a rolagem.
                playback.addView(
                    SolTheme.body(
                        activity, "Estilo do visual da batida",
                        15.5f, true
                    ).apply {
                        setPadding(
                            SolTheme.dp(activity, 14),
                            SolTheme.dp(activity, 12),
                            SolTheme.dp(activity, 14),
                            SolTheme.dp(activity, 2)
                        )
                    }
                )
                playback.addView(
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
                playback.addView(
                    BeatStylePicker.build(
                        activity, accent,
                        ColorMath.lighten(accent, 0.35f)
                    ) { styleId ->
                        AppearanceStore.save(
                            activity,
                            SolTheme.appearance.copy(
                                beatStyle = styleId
                            )
                        )
                        callbacks.onBeatChanged(
                            SolTheme.appearance.beatVisualizer
                        )
                    }.apply {
                        setPadding(
                            SolTheme.dp(activity, 12), 0,
                            SolTheme.dp(activity, 12),
                            SolTheme.dp(activity, 12)
                        )
                    }
                )
                LarkSheet.actionRow(
                    activity, playback, R.drawable.ic_lyrics,
                    "Letra",
                    "Abrir a letra sincronizada desta música",
                    accent = accent
                ) {
                    sheet.dialog.dismiss()
                    callbacks.onLyrics()
                }
                LarkSheet.switchRow(
                    activity, playback, R.drawable.ic_search,
                    "Buscar letra automaticamente",
                    "Procura no LRCLIB ao abrir a letra",
                    checked = SolSettings.lyricsAutoSearch(activity),
                    accent = accent, helpKey = "letra_automatica"
                ) { checked ->
                    SolSettings.setLyricsAutoSearch(activity, checked)
                }

                // ---- Downloads ----
                val downloads = LarkSheet.section(
                    activity, content, "Downloads"
                )
                LarkSheet.actionRow(
                    activity, downloads, R.drawable.ic_download,
                    "Qualidade do áudio",
                    "Vale para os próximos downloads de música",
                    value = DownloadQuality.audioLabel(
                        SolSettings.audioQuality(activity)
                    ),
                    accent = accent, helpKey = "qualidade_audio"
                ) {
                    HelpUi.choiceDialog(
                        activity, "Qualidade do áudio",
                        "qualidade_audio",
                        DownloadQuality.AUDIO_LABELS,
                        DownloadQuality.AUDIO_OPTIONS.indexOf(
                            SolSettings.audioQuality(activity)
                        ).coerceAtLeast(0)
                    ) { which ->
                        SolSettings.setAudioQuality(
                            activity,
                            DownloadQuality.AUDIO_OPTIONS[which]
                        )
                        render(keepScroll = true)
                    }
                }
                LarkSheet.actionRow(
                    activity, downloads, R.drawable.ic_youtube,
                    "Qualidade do vídeo",
                    "Vale para os próximos downloads de vídeo",
                    value = DownloadQuality.videoLabel(
                        SolSettings.videoQuality(activity)
                    ),
                    accent = accent, helpKey = "qualidade_video"
                ) {
                    HelpUi.choiceDialog(
                        activity, "Qualidade do vídeo",
                        "qualidade_video",
                        DownloadQuality.VIDEO_LABELS,
                        DownloadQuality.VIDEO_OPTIONS.indexOf(
                            SolSettings.videoQuality(activity)
                        ).coerceAtLeast(0)
                    ) { which ->
                        SolSettings.setVideoQuality(
                            activity,
                            DownloadQuality.VIDEO_OPTIONS[which]
                        )
                        render(keepScroll = true)
                    }
                }

                if (keepScroll && scrollY > 0) {
                    sheet.scroll.post { sheet.scroll.scrollTo(0, scrollY) }
                }
            }
            renderImpl = { renderNow(it) }
            render()
        }
    }
}
