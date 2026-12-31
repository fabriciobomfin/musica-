package com.sol.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Navegação no topo (2.14.1, esclarecimento do Fabricio):
 * a hub antiga que ficava embaixo, agora na parte de cima,
 * com exatamente quatro itens fixos — Músicas, Baixar,
 * Playlists, Artistas — no estilo da barra inferior antiga
 * (ícone + nome, selecionado preenchido). Sem fileira de
 * chips deslizante e sem Álbuns/Pastas (para ele são a mesma
 * coisa que Artistas; fica só Artistas). Embaixo, só o mini
 * player. O app continua abrindo em Músicas (baixadas).
 */
enum class NavDest(val label: String, val iconRes: Int) {
    MUSICAS("Músicas", R.drawable.ic_music_note),
    BAIXAR("Baixar", R.drawable.ic_download),
    PLAYLISTS("Playlists", R.drawable.ic_playlist),
    ARTISTAS("Artistas", R.drawable.ic_artist)
}

/** Lógica pura da navegação (testável na JVM). */
object TopNavLogic {
    /** Destino inicial do app: músicas baixadas, não Baixar. */
    val START: NavDest = NavDest.MUSICAS

    /** Os quatro itens fixos do topo, nesta ordem. */
    val ORDER: List<NavDest> = listOf(
        NavDest.MUSICAS, NavDest.BAIXAR,
        NavDest.PLAYLISTS, NavDest.ARTISTAS
    )

    /**
     * Voltar do Android: de outro destino volta para Músicas
     * antes de sair; em Músicas, sai (null).
     */
    fun backTarget(current: NavDest): NavDest? =
        if (current == NavDest.MUSICAS) null else NavDest.MUSICAS

    /**
     * Destino a partir do extra de abertura; desconhecido ou
     * destino antigo removido (Álbuns/Pastas/Favoritas/Recentes
     * das versões de chips) cai em Músicas, sem tela morta.
     */
    fun fromName(name: String?): NavDest =
        NavDest.values().firstOrNull { it.name == name } ?: START

    /** Posição na barra (Músicas 0, Baixar 1, Playlists 2...). */
    fun indexOf(dest: NavDest): Int = ORDER.indexOf(dest)

    /** Direção do deslize entre dois destinos da barra. */
    fun direction(from: NavDest, to: NavDest): Int =
        MotionMath.direction(indexOf(from), indexOf(to))

    /** Quanto o conteúdo desliza entre dois destinos. */
    fun slideDp(from: NavDest, to: NavDest): Int =
        MotionMath.tabSlideDp(indexOf(from), indexOf(to))
}

object TopNav {
    const val EXTRA_DEST = "com.sol.player.extra.NAV_DEST"
    const val EXTRA_FROM = "com.sol.player.extra.NAV_FROM"
    const val EXTRA_MOTION = "com.sol.player.extra.NAV_MOTION"

    /**
     * Barra de navegação de quatro itens fixos, no estilo da
     * antiga barra inferior: cartão/pílula arredondada ao
     * redor da fileira, cada item com ícone acima do nome,
     * selecionado preenchido na cor do app/Cor musical e os
     * demais discretos. Larguras iguais (sem rolar), nome em
     * uma linha sem truncar com a fonte grande dele.
     * [current] destacado; tocar nele não faz nada (não
     * reseta a tela nem a rolagem).
     */
    fun buildBar(
        context: Context,
        current: NavDest,
        colors: DownloadColors? = null,
        onSelect: (NavDest) -> Unit
    ): View {
        val accent = colors?.accent ?: SolTheme.accent
        val onAccent = colors?.onAccent ?: SolTheme.onAccent
        val surface = colors?.surface2 ?: SolTheme.surface2
        val secondary = colors?.textSecondary ?: SolTheme.textSecondary
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = NeoUi.pill(context, false, accent, surface)
            setPadding(
                SolTheme.dp(context, 4), SolTheme.dp(context, 4),
                SolTheme.dp(context, 4), SolTheme.dp(context, 4)
            )
        }
        for (dest in TopNavLogic.ORDER) {
            val selected = dest == current
            val fg = if (selected) onAccent else secondary
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = dest.label +
                    if (selected) ", tela atual" else ""
                if (selected) {
                    background = NeoUi.pill(context, true, accent, surface)
                }
                setPadding(
                    SolTheme.dp(context, 2), SolTheme.dp(context, 6),
                    SolTheme.dp(context, 2), SolTheme.dp(context, 5)
                )
                setOnClickListener {
                    Anim.press(this)
                    if (!selected) onSelect(dest)
                }
            }
            item.addView(
                ImageView(context).apply {
                    setImageResource(dest.iconRes)
                    setColorFilter(fg)
                    importantForAccessibility =
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(
                    SolTheme.dp(context, 22), SolTheme.dp(context, 22)
                )
            )
            item.addView(
                TextView(context).apply {
                    text = dest.label
                    textSize = 12f
                    maxLines = 1
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(fg)
                    typeface = Typeface.create(
                        Typeface.DEFAULT,
                        if (selected) Typeface.BOLD else Typeface.NORMAL
                    )
                    importantForAccessibility =
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = SolTheme.dp(context, 2) }
            )
            bar.addView(
                item,
                LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            )
        }
        return bar
    }

    /**
     * Vai para um destino da biblioteca preservando as telas
     * abertas. Sem animação do sistema: quem desliza é o
     * conteúdo da biblioteca, na direção da ordem da barra
     * (cabeçalho e barra ficam parados, como no Lark).
     */
    fun goLibrary(
        activity: Activity,
        dest: NavDest,
        from: NavDest = NavDest.BAIXAR
    ) {
        val intent = Intent(activity, MainActivity::class.java).apply {
            putExtra(EXTRA_DEST, dest.name)
            putExtra(EXTRA_FROM, from.name)
            putExtra(EXTRA_MOTION, true)
            addFlags(
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        Anim.startActivityNoTransition(activity, intent)
    }

    /**
     * Vai para Baixar preservando busca/canal já abertos. O
     * Baixar tem animação própria de seção ao entrar; aqui só
     * registramos de onde veio e tiramos a do sistema.
     */
    fun goDownload(
        activity: Activity,
        from: NavDest = NavDest.MUSICAS
    ) {
        val intent = Intent(activity, DownloadActivity::class.java).apply {
            putExtra(EXTRA_FROM, from.name)
            putExtra(EXTRA_MOTION, true)
            addFlags(
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        Anim.startActivityNoTransition(activity, intent)
    }
}
