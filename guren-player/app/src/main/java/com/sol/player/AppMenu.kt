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
 * Configurações gerais: a tela aberta pela engrenagem do topo.
 *
 * 2.20.0, pedido do Fabricio: nome claro, sem botões repetidos
 * (Temas mora dentro da Personalização geral; Músicas, Baixar e
 * Playlists já estão nas abas) e o voltar de cada tela retorna
 * para cá, não para o início. Por isso esta tela continua aberta
 * por baixo do destino escolhido.
 */
enum class MenuAction {
    PERSONALIZACAO, CONFIGURACOES, NOTIFICACOES,
    ARMAZENAMENTO, SOBRE
}

data class MenuEntry(
    val action: MenuAction,
    val label: String,
    val description: String,
    val iconRes: Int
)

/** Estrutura pura do menu em tela inteira (testável na JVM). */
object AppMenuLogic {

    val ENTRIES: List<MenuEntry> = listOf(
        MenuEntry(
            MenuAction.PERSONALIZACAO, "Personalização geral",
            "Temas, cor, foto de fundo, cartões e capas",
            R.drawable.ic_palette
        ),
        MenuEntry(
            MenuAction.CONFIGURACOES, "Configurações avançadas",
            "Reprodução, downloads, biblioteca e backup",
            R.drawable.ic_settings
        ),
        MenuEntry(
            MenuAction.NOTIFICACOES, "Notificações",
            "Downloads concluídos e vídeos novos dos canais",
            R.drawable.ic_bell
        ),
        MenuEntry(
            MenuAction.ARMAZENAMENTO, "Armazenamento",
            "Espaço ocupado e o que dá para liberar",
            R.drawable.ic_folder
        ),
        MenuEntry(
            MenuAction.SOBRE, "Sobre e atualização",
            "Versão instalada, novidades e atualização automática",
            R.drawable.ic_update
        )
    )

    val GROUPS: List<Pair<String, List<MenuAction>>> = listOf(
        "Seu Multiplayer" to listOf(
            MenuAction.PERSONALIZACAO, MenuAction.CONFIGURACOES,
            MenuAction.NOTIFICACOES
        ),
        "Aplicativo" to listOf(
            MenuAction.ARMAZENAMENTO, MenuAction.SOBRE
        )
    )

    val HEADER_TITLE = "Configurações gerais"
    val HEADER_NOTE = "Tudo salvo neste celular"
}

object AppMenu {

    private const val BADGE_TAG = "menu_badge"
    private var openDialog: java.lang.ref.WeakReference<Dialog>? = null
    private var owner: java.lang.ref.WeakReference<Activity>? = null

    /** Visual mudou e a tela foi recriada: volta para cá. */
    private var reopen = false

    fun reopenAfterRecreate() {
        reopen = openDialog?.get()?.isShowing == true
        openDialog = null
    }

    fun takeReopen(): Boolean = reopen.also { reopen = false }

    /** Fecha se estiver aberta (destino em outra tela). */
    fun close() {
        try { openDialog?.get()?.dismiss() } catch (ignored: Exception) { }
        openDialog = null
    }

    /** Avisos lidos: o número some daqui também. */
    fun refreshBadge(unread: Int) {
        openDialog?.get()?.window?.decorView
            ?.findViewWithTag<TextView>(BADGE_TAG)?.let { badge ->
                badge.text = AppIconSpec.badgeText(unread)
                badge.visibility =
                    if (unread > 0) View.VISIBLE else View.GONE
            }
    }

    /**
     * Abre as configurações gerais. [onAction] abre o destino por
     * cima; voltar de lá cai aqui, e voltar daqui devolve ele
     * exatamente onde estava.
     */
    fun show(
        activity: Activity,
        unreadNotifications: Int =
            NotificationCenterStore(activity).unreadCount(),
        // Entrada extra da tela atual (ex.: Opções do Baixar).
        extraLabel: String? = null,
        extraDescription: String = "",
        onExtra: (() -> Unit)? = null,
        onAction: (MenuAction) -> Unit
    ) {
        // Aberto por uma tela que já morreu (girou, trocou a cor) não
        // conta: a janela dele foi embora junto.
        if (owner?.get() === activity &&
            openDialog?.get()?.isShowing == true
        ) return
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
                descriptionText = "Ícone do Multiplayer"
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
                    activity, AppMenuLogic.HEADER_TITLE, 21f
                ).apply { maxLines = 2 }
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
                        activity, entry,
                        badgeCount = if (
                            entry.action == MenuAction.NOTIFICACOES
                        ) unreadNotifications else 0
                    ) { onAction(entry.action) }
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
                        )
                    ) { onExtra() }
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
        openDialog = java.lang.ref.WeakReference(dialog)
        owner = java.lang.ref.WeakReference(activity)
        dialog.show()
        Anim.staggerChildren(content)
    }

    private fun entryView(
        activity: Activity,
        entry: MenuEntry,
        badgeCount: Int = 0,
        onClick: () -> Unit
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = SolTheme.dp(activity, 60)
            isClickable = true
            isFocusable = true
            contentDescription = entry.label +
                if (badgeCount > 0) ", $badgeCount não lidas" else ""
            background = SolTheme.ripple(
                SolTheme.rounded(
                    activity, android.graphics.Color.TRANSPARENT, 16
                )
            )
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
                SolTheme.withAlpha(SolTheme.accent, 0x2C),
                999
            )
            layoutParams = LinearLayout.LayoutParams(
                SolTheme.dp(activity, 44), SolTheme.dp(activity, 44)
            )
            addView(
                ImageView(activity).apply {
                    setImageResource(entry.iconRes)
                    setColorFilter(SolTheme.accent)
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
        if (entry.action == MenuAction.NOTIFICACOES) {
            // Mesmo número do selo sobre o ícone no topo.
            row.addView(
                TextView(activity).apply {
                    tag = BADGE_TAG
                    text = AppIconSpec.badgeText(badgeCount)
                    visibility =
                        if (badgeCount > 0) View.VISIBLE else View.GONE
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
        return row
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
        AppMenu.refreshBadge(unread)
        wrap.findViewWithTag<TextView>(BADGE_TAG)?.let { badge ->
            badge.text = AppIconSpec.badgeText(unread)
            badge.visibility =
                if (unread > 0) View.VISIBLE else View.GONE
        }
        wrap.contentDescription = description(unread)
    }

    private fun description(unread: Int): String =
        if (unread > 0) {
            "Abrir o menu, configurações gerais. " +
                "$unread notificações não lidas"
        } else {
            "Abrir o menu, configurações gerais"
        }
}
