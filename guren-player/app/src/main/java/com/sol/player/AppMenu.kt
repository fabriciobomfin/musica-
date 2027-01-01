package com.sol.player

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Menu em tela inteira (2.12.0), aberto pelo ícone do Cloud Player
 * no canto superior esquerdo — substitui a barra lateral antiga
 * a pedido do Fabricio, no desenho da tela de configurações do
 * Lark Player: cabeçalho com ícone/nome e itens em cartões
 * agrupados e limpos, na identidade do Cloud Player (tema, foto
 * de fundo/opacidade/holofote e Cor musical valendo).
 *
 * Conteúdo preservado, na ordem lógica de sempre: Temas,
 * Personalização geral, Configurações e Notificações primeiro,
 * com o selo de não lidas no item Notificações. Voltar retorna
 * exatamente para a tela/aba onde ele estava (é um diálogo em
 * tela cheia sobre a Activity atual: rolagem, busca, estado do
 * Baixar, música e downloads não são tocados; abrir nunca faz
 * tocar sozinho).
 */
enum class MenuAction {
    TEMAS, PERSONALIZACAO, CONFIGURACOES, NOTIFICACOES,
    BIBLIOTECA, BAIXAR, PLAYLISTS, ARMAZENAMENTO, SOBRE
}

data class MenuEntry(
    val action: MenuAction,
    val label: String,
    val description: String,
    val iconRes: Int,
    val highlighted: Boolean = false
)

/** Estrutura pura do menu em tela inteira (testável na JVM). */
object AppMenuLogic {

    /**
     * Ordem pedida pelo Fabricio: Temas, Personalização geral,
     * Configurações e Notificações primeiro. Abaixo, os acessos
     * úteis de sempre, sem duplicar destino.
     */
    val ENTRIES: List<MenuEntry> = listOf(
        MenuEntry(
            MenuAction.TEMAS, "Temas",
            "Salve sua personalização e volte a ela com um toque",
            R.drawable.ic_sparkles, highlighted = true
        ),
        MenuEntry(
            MenuAction.PERSONALIZACAO, "Personalização geral",
            "Cor, foto de fundo, cartões, capas e área Baixar",
            R.drawable.ic_palette
        ),
        MenuEntry(
            MenuAction.CONFIGURACOES, "Configurações",
            "Reprodução, downloads, biblioteca e backup",
            R.drawable.ic_settings
        ),
        MenuEntry(
            MenuAction.NOTIFICACOES, "Notificações",
            "Downloads concluídos e vídeos novos dos canais",
            R.drawable.ic_bell
        ),
        MenuEntry(
            MenuAction.BIBLIOTECA, "Biblioteca",
            "Suas músicas baixadas",
            R.drawable.ic_music_note
        ),
        MenuEntry(
            MenuAction.BAIXAR, "Baixar",
            "Canais, busca no YouTube e downloads",
            R.drawable.ic_download
        ),
        MenuEntry(
            MenuAction.PLAYLISTS, "Playlists e coleções",
            "Suas listas e coleções por tema",
            R.drawable.ic_playlist
        ),
        MenuEntry(
            MenuAction.ARMAZENAMENTO, "Armazenamento",
            "Espaço ocupado e arquivos grandes",
            R.drawable.ic_folder
        ),
        MenuEntry(
            MenuAction.SOBRE, "Sobre",
            "Versão do Cloud Player e atualização",
            R.drawable.ic_history
        )
    )

    /** Agrupamento em cartões, como nas configurações do Lark. */
    val GROUPS: List<Pair<String, List<MenuAction>>> = listOf(
        "Seu Cloud Player" to listOf(
            MenuAction.TEMAS, MenuAction.PERSONALIZACAO,
            MenuAction.CONFIGURACOES, MenuAction.NOTIFICACOES
        ),
        "Sua música" to listOf(
            MenuAction.BIBLIOTECA, MenuAction.BAIXAR,
            MenuAction.PLAYLISTS
        ),
        "Aplicativo" to listOf(
            MenuAction.ARMAZENAMENTO, MenuAction.SOBRE
        )
    )

    val HEADER_TITLE = "Cloud Player"
    val HEADER_SUBTITLE = "Suas músicas, do seu jeito"
    val HEADER_NOTE = "Tudo salvo neste celular"
}

object AppMenu {

    /**
     * Abre o menu em tela inteira. [current] destaca onde ele já
     * está; [onAction] decide o destino de cada acesso na tela
     * atual. Voltar fecha e devolve ele exatamente onde estava.
     */
    fun show(
        activity: Activity,
        current: MenuAction? = null,
        unreadNotifications: Int =
            NotificationCenterStore(activity).unreadCount(),
        // Entrada extra da tela atual (ex.: Opções do Baixar),
        // sem duplicar destino do menu.
        extraLabel: String? = null,
        extraDescription: String = "",
        onExtra: (() -> Unit)? = null,
        onAction: (MenuAction) -> Unit
    ) {
        val dialog = MotionDialog(
            activity,
            android.R.style.Theme_Black_NoTitleBar_Fullscreen
        ).apply {
            kind = MotionDialog.Kind.SCREEN
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SolTheme.screenBackground()
            setPadding(
                SolTheme.dp(activity, 18), SolTheme.dp(activity, 14),
                SolTheme.dp(activity, 18), SolTheme.dp(activity, 14)
            )
        }

        // Cabeçalho: voltar + ícone + nome, sem conta/perfil.
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            ImageButton(activity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(SolTheme.textPrimary)
                background = SolTheme.ripple(
                    SolTheme.rounded(
                        activity, SolTheme.surface2, 999
                    )
                )
                contentDescription = "Voltar"
                setPadding(
                    SolTheme.dp(activity, 11),
                    SolTheme.dp(activity, 11),
                    SolTheme.dp(activity, 11),
                    SolTheme.dp(activity, 11)
                )
                layoutParams = LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 44),
                    SolTheme.dp(activity, 44)
                )
                setOnClickListener { dialog.dismiss() }
            }
        )
        header.addView(
            AppIcon.build(
                activity, 52, showBadge = false,
                descriptionText = "Ícone do Cloud Player"
            ),
            LinearLayout.LayoutParams(
                SolTheme.dp(activity, 52), SolTheme.dp(activity, 52)
            ).apply { marginStart = SolTheme.dp(activity, 12) }
        )
        val headerTexts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(activity, 12), 0, 0, 0)
            addView(
                SolTheme.title(
                    activity, AppMenuLogic.HEADER_TITLE, 23f
                ).apply { maxLines = 1 }
            )
            addView(
                SolTheme.caption(
                    activity, AppMenuLogic.HEADER_SUBTITLE, 13f
                ).apply {
                    setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                    setLineSpacing(0f, 1.25f)
                }
            )
            addView(
                SolTheme.caption(
                    activity, AppMenuLogic.HEADER_NOTE, 12f
                ).apply {
                    setTextColor(SolTheme.accent)
                    setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                }
            )
        }
        header.addView(
            headerTexts,
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        root.addView(header)

        // Cartões agrupados, estilo configurações do Lark.
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val entriesByAction = AppMenuLogic.ENTRIES
            .associateBy { it.action }
        for ((groupTitle, actions) in AppMenuLogic.GROUPS) {
            content.addView(
                SolTheme.caption(activity, groupTitle, 12.5f).apply {
                    typeface = Typeface.create(
                        Typeface.DEFAULT, Typeface.BOLD
                    )
                    setTextColor(SolTheme.accent)
                    setPadding(
                        SolTheme.dp(activity, 6),
                        SolTheme.dp(activity, 18),
                        SolTheme.dp(activity, 6),
                        SolTheme.dp(activity, 8)
                    )
                }
            )
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = SolTheme.cardElevated(activity, 20)
                setPadding(
                    SolTheme.dp(activity, 6), SolTheme.dp(activity, 6),
                    SolTheme.dp(activity, 6), SolTheme.dp(activity, 6)
                )
            }
            actions.forEachIndexed { index, action ->
                val entry = entriesByAction[action]
                    ?: return@forEachIndexed
                if (index > 0) {
                    card.addView(
                        View(activity).apply {
                            setBackgroundColor(SolTheme.borderSoft)
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            SolTheme.dp(activity, 1)
                        ).apply {
                            marginStart = SolTheme.dp(activity, 58)
                            marginEnd = SolTheme.dp(activity, 10)
                        }
                    )
                }
                card.addView(
                    entryView(
                        activity, entry, entry.action == current,
                        badgeCount = if (
                            entry.action == MenuAction.NOTIFICACOES
                        ) unreadNotifications else 0
                    ) {
                        dialog.dismiss()
                        onAction(entry.action)
                    }
                )
            }
            if (groupTitle == AppMenuLogic.GROUPS.last().first &&
                extraLabel != null && onExtra != null
            ) {
                card.addView(
                    View(activity).apply {
                        setBackgroundColor(SolTheme.borderSoft)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        SolTheme.dp(activity, 1)
                    ).apply {
                        marginStart = SolTheme.dp(activity, 58)
                        marginEnd = SolTheme.dp(activity, 10)
                    }
                )
                card.addView(
                    entryView(
                        activity,
                        MenuEntry(
                            MenuAction.CONFIGURACOES, extraLabel,
                            extraDescription,
                            R.drawable.ic_download
                        ),
                        isCurrent = false
                    ) {
                        dialog.dismiss()
                        onExtra()
                    }
                )
            }
            content.addView(card)
        }

        // Tema em uso, no rodapé do menu.
        content.addView(
            SolTheme.caption(
                activity,
                "Tema em uso: " + AppThemeStore.currentLabel(activity),
                12.5f
            ).apply {
                setPadding(
                    SolTheme.dp(activity, 6), SolTheme.dp(activity, 16),
                    SolTheme.dp(activity, 6), SolTheme.dp(activity, 4)
                )
                setLineSpacing(0f, 1.25f)
            }
        )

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
        }
        // Entrada na linguagem única (surge com cascata) e
        // saída pelo mesmo caminho ao voltar/escolher destino;
        // os cartões agrupados surgem em cascata só com fade.
        dialog.show()
        Anim.staggerChildren(content)
    }

    private fun entryView(
        activity: Activity,
        entry: MenuEntry,
        isCurrent: Boolean,
        badgeCount: Int = 0,
        onClick: () -> Unit
    ): View {
        val highlighted = entry.highlighted
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(activity, 60)
            isClickable = true
            isFocusable = true
            contentDescription = entry.label +
                (if (badgeCount > 0) {
                    ", $badgeCount não lidas"
                } else "") +
                if (isCurrent) ", tela atual" else ""
            background = when {
                highlighted -> SolTheme.ripple(
                    accentSoftCard(activity)
                )
                isCurrent -> SolTheme.ripple(
                    SolTheme.rounded(
                        activity,
                        SolTheme.withAlpha(SolTheme.accent, 0x2E), 16
                    )
                )
                else -> SolTheme.ripple(
                    SolTheme.rounded(
                        activity,
                        android.graphics.Color.TRANSPARENT, 16
                    )
                )
            }
            setPadding(
                SolTheme.dp(activity, 12), SolTheme.dp(activity, 10),
                SolTheme.dp(activity, 10), SolTheme.dp(activity, 10)
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
        // Ícone em círculo tingido, como nas configurações do Lark.
        val iconWrap = android.widget.FrameLayout(activity).apply {
            background = SolTheme.rounded(
                activity,
                SolTheme.withAlpha(
                    SolTheme.accent,
                    if (highlighted || isCurrent) 0x38 else 0x22
                ),
                999
            )
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 44), SolTheme.dp(activity, 44)
            )
            addView(
                ImageView(activity).apply {
                    setImageResource(entry.iconRes)
                    setColorFilter(
                        if (highlighted || isCurrent) {
                            SolTheme.accent
                        } else {
                            SolTheme.textSecondary
                        }
                    )
                    contentDescription = null
                },
                android.widget.FrameLayout.LayoutParams(
                    SolTheme.dp(activity, 24),
                    SolTheme.dp(activity, 24),
                    Gravity.CENTER
                )
            )
        }
        row.addView(iconWrap)
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(SolTheme.dp(activity, 13), 0, 0, 0)
            addView(
                SolTheme.body(activity, entry.label, 16f, true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(0f, 1.15f)
                    if (highlighted) setTextColor(SolTheme.accent)
                }
            )
            addView(
                SolTheme.caption(activity, entry.description, 12.5f)
                    .apply {
                        setPadding(0, SolTheme.dp(activity, 2), 0, 0)
                        setLineSpacing(0f, 1.25f)
                    }
            )
        }
        row.addView(
            texts,
            LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        )
        if (badgeCount > 0) {
            // Mesmo número do selo sobre o ícone no topo.
            row.addView(
                TextView(activity).apply {
                    text = if (badgeCount > 99) "99+"
                        else badgeCount.toString()
                    textSize = 12f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    typeface = Typeface.create(
                        Typeface.DEFAULT, Typeface.BOLD
                    )
                    setTextColor(0xFFFFFFFF.toInt())
                    background = NeoUi.badge(activity)
                    setPadding(
                        SolTheme.dp(activity, 8),
                        SolTheme.dp(activity, 3),
                        SolTheme.dp(activity, 8),
                        SolTheme.dp(activity, 3)
                    )
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        if (isCurrent) {
            row.addView(
                TextView(activity).apply {
                    text = "✓"
                    textSize = 16f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    typeface = Typeface.create(
                        Typeface.DEFAULT, Typeface.BOLD
                    )
                    setTextColor(SolTheme.accent)
                },
                LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 28),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        } else {
            row.addView(
                TextView(activity).apply {
                    text = "›"
                    textSize = 20f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(SolTheme.textHint)
                },
                LinearLayout.LayoutParams(
                    SolTheme.dp(activity, 24),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        return row
    }

    /** Fundo suave de destaque para a linha de Temas. */
    private fun accentSoftCard(
        activity: Activity
    ): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable
                .Orientation.TL_BR,
            intArrayOf(
                SolTheme.withAlpha(SolTheme.accent, 0x38),
                SolTheme.withAlpha(SolTheme.accent, 0x1A)
            )
        ).apply {
            cornerRadius = SolTheme.dp(activity, 16).toFloat()
        }
}

/**
 * Engrenagem do topo (2.12.0): é ela que abre o menu em tela
 * inteira, como no Lark. O selo de notificações não lidas fica
 * nela — inteiro, acima e do ladinho, sem corte e sem duplicar
 * no ícone do aplicativo (que agora só faz a animaçãozinha).
 */
object GearButton {

    private const val BADGE_TAG = "gear_badge"

    fun build(
        activity: Activity,
        sizeDp: Int = 48,
        accent: Int = SolTheme.accent,
        iconColor: Int = SolTheme.textPrimary,
        unread: Int = NotificationCenterStore(activity).unreadCount(),
        onClick: () -> Unit
    ): android.widget.FrameLayout {
        val wrap = android.widget.FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            contentDescription = description(unread)
            setOnClickListener { onClick() }
        }
        wrap.addView(
            ImageView(activity).apply {
                setImageResource(R.drawable.ic_settings)
                setColorFilter(iconColor)
                contentDescription = null
                val pad = SolTheme.dp(activity, 11)
                setPadding(pad, pad, pad, pad)
            },
            android.widget.FrameLayout.LayoutParams(
                SolTheme.dp(activity, sizeDp),
                SolTheme.dp(activity, sizeDp)
            )
        )
        val badge = TextView(activity).apply {
            tag = BADGE_TAG
            text = AppIconSpec.badgeText(unread)
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            background = NeoUi.badge(activity, accent)
            minWidth = SolTheme.dp(activity, AppIconSpec.BADGE_MIN_DP)
            minHeight = SolTheme.dp(activity, AppIconSpec.BADGE_MIN_DP)
            setPadding(
                SolTheme.dp(activity, 5), SolTheme.dp(activity, 2),
                SolTheme.dp(activity, 5), SolTheme.dp(activity, 2)
            )
            elevation = SolTheme.dp(
                activity, AppIconSpec.BADGE_ELEVATION_DP
            ).toFloat()
            visibility = if (unread > 0) View.VISIBLE else View.GONE
        }
        wrap.addView(
            badge,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            )
        )
        return wrap
    }

    fun refresh(activity: Activity, wrap: View?) {
        if (wrap == null) return
        val unread = NotificationCenterStore(activity).unreadCount()
        wrap.findViewWithTag<TextView>(BADGE_TAG)?.let { badge ->
            badge.text = AppIconSpec.badgeText(unread)
            badge.visibility =
                if (unread > 0) View.VISIBLE else View.GONE
        }
        wrap.contentDescription = description(unread)
    }

    private fun description(unread: Int): String =
        if (unread > 0) {
            "Abrir o menu do Cloud Player. " +
                "$unread notificações não lidas"
        } else {
            "Abrir o menu do Cloud Player"
        }
}
