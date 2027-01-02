package com.sol.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView

/**
 * Lista de músicas (1.4.0): card com capa arredondada, indicador de
 * "tocando agora", coração de favorita e ViewHolder (sem findViewById
 * repetido nem alocações no bind).
 */
class SongAdapter(
    private val context: Context,
    private var songs: List<Song>
) : BaseAdapter() {

    /** Grade de capas (1.9.0); trocar exige recriar as views. */
    var gridMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    private var currentSongId: Long = -1L
    // 2.9.0: entrada animada só nos primeiros itens, uma vez
    // por música — rolagem/reciclagem não reanima nem pisca.
    private val enteredIds = HashSet<Long>()
    private var favoriteIds: Set<Long> = emptySet()

    private class Holder(val view: View, val grid: Boolean = false) {
        val cover: ImageView = view.findViewById(R.id.itemCover)
        val title: TextView = view.findViewById(R.id.itemTitle)
        val artist: TextView = view.findViewById(R.id.itemArtist)
        val duration: TextView = view.findViewById(R.id.itemDuration)
        val nowPlaying: EqBarsView = view.findViewById(R.id.itemNowPlaying)
        val favorite: ImageView = view.findViewById(R.id.itemFavorite)
        val durationBadge: TextView? =
            view.findViewById(R.id.itemDurationBadge)
    }

    fun update(newSongs: List<Song>) {
        // 2.6.2: mesma lista (ids na mesma ordem) não notifica —
        // a releitura do onResume no meio da rolagem relayoutava
        // a grade e os cartões piscavam/sobrepunham.
        val same = newSongs.size == songs.size &&
            newSongs.indices.all { newSongs[it].id == songs[it].id }
        songs = newSongs
        if (!same) {
            enteredIds.clear()
            notifyDataSetChanged()
        }
    }

    /** Atualiza destaque de tocando agora + favoritas sem trocar a lista. */
    fun updateState(currentId: Long, favorites: Set<Long>) {
        if (currentId == currentSongId && favorites == favoriteIds) return
        currentSongId = currentId
        favoriteIds = favorites
        notifyDataSetChanged()
    }

    override fun getCount(): Int = songs.size
    /** Lista exatamente como exibida (toque resolve por ela). */
    fun displayedSongs(): List<Song> = songs

    override fun getItem(position: Int): Any = songs[position]
    // O Android às vezes pergunta por uma posição que não existe (-1)
    // ao redesenhar a lista; sem esta guarda o app fechava.
    override fun getItemId(position: Int): Long =
        songs.getOrNull(position)?.id ?: -1L
    override fun hasStableIds(): Boolean = true

    /**
     * Muda só a altura, no mesmo objeto. Trocar o LayoutParams apaga
     * a marca com que o GridView sabe que a primeira célula ainda
     * não entrou na janela: ela aparecia, mas solta (cantos retos,
     * sem atualizar e invisível para a acessibilidade).
     */
    private fun setCellHeight(view: View, height: Int) {
        val params = view.layoutParams
        if (params == null) {
            view.layoutParams = android.widget.AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height
            )
        } else if (params.height != height) {
            params.height = height
        }
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val holder: Holder
        val view: View
        if (convertView == null ||
            (convertView.tag as? Holder)?.grid != gridMode
        ) {
            view = LayoutInflater.from(context).inflate(
                if (gridMode) R.layout.item_song_grid else R.layout.item_song,
                parent, false
            )
            holder = Holder(view, gridMode)
            view.tag = holder
            SolTheme.clipCover(
                holder.cover, SolTheme.appearance.coverRadiusDp
            )
            // 2.3.0: grade sem caixa pesada ao redor — a capa
            // manda, título/artista embaixo, como na ilustração.
            // Lista: cartão sólido limpo, sem linha colorida
            // ao redor (2.7.0).
            // 2.8.0: SolTheme.card() aplica o estilo escolhido
            // (arredondado / mais quadrado / vidro) de verdade.
            view.background = if (gridMode) {
                // Grade limpa; com contornos ligados, só a linha
                // colorida ao redor do cartão (2.9.0).
                if (SolTheme.appearance.outlines) {
                    NeoUi.glass(
                        context, SolTheme.appearance.cardRadiusDp,
                        SolTheme.surface, SolTheme.accent, 1.15f,
                        fillAlpha = 0
                    )
                } else null
            } else {
                SolTheme.card(context)
            }
            if (gridMode) {
                holder.cover.background = NeoUi.glass(
                    context, SolTheme.appearance.coverRadiusDp,
                    SolTheme.surface2, SolTheme.accent, 1.1f
                )
                // 2.8.0: sem botão de play sobre a capa — tocar
                // no cartão já toca. Só o indicador discreto da
                // música tocando (equalizador) continua.
            }
            if (!gridMode) {
                val compact = SolTheme.appearance.compact
                // 2.7.0: título em até 2 linhas (compacto: 1) —
                // menos reticências com a fonte grande dele.
                holder.title.maxLines = if (compact) 1 else 2
                val vPad = SolTheme.dp(context, if (compact) 5 else 9)
                view.setPadding(
                    SolTheme.dp(context, 10), vPad,
                    SolTheme.dp(context, 14), vPad
                )
                view.minimumHeight = SolTheme.dp(context, if (compact) 58 else 72)
                val coverSize = SolTheme.dp(context, if (compact) 44 else 54)
                holder.cover.layoutParams =
                    android.widget.LinearLayout.LayoutParams(coverSize, coverSize)
            }
        } else {
            view = convertView
            holder = view.tag as Holder
        }
        val song = songs[position]
        // 2.13.1: altura da célula FIXA a cada bind, medida
        // pela fonte real dele. Célula com altura variável
        // (título de 1 ou 2 linhas) quebra o GridView, que
        // pressupõe altura uniforme: colunas desalinhadas e
        // capa invadindo título/artista da vizinha.
        if (gridMode) {
            // A capa usa a largura real da coluna: quadrada em pé,
            // deitado e em tela grande (com largura estimada ela
            // virava retângulo e cortava a arte com ele deitado).
            val columnPx = (parent as? android.widget.GridView)
                ?.columnWidth ?: 0
            val metrics = context.resources.displayMetrics
            val coverPx = if (columnPx > 0) {
                columnPx - view.paddingLeft - view.paddingRight
            } else {
                SolTheme.dp(
                    context,
                    GridCellOps.coverDp(
                        metrics.widthPixels / metrics.density
                    )
                )
            }
            holder.cover.layoutParams =
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, coverPx
                )
            holder.title.minLines = 2
            holder.title.maxLines = 2
            val titleLinePx = kotlin.math.ceil(
                holder.title.paint.fontMetrics.let {
                    it.descent - it.ascent
                }
            ).toInt()
            val artistLinePx = kotlin.math.ceil(
                holder.artist.paint.fontMetrics.let {
                    it.descent - it.ascent
                }
            ).toInt()
            val cellPx = GridCellOps.cellHeightPx(
                coverPx,
                SolTheme.dp(context, 15),
                titleLinePx, artistLinePx
            )
            setCellHeight(view, cellPx)
        } else {
            val compact = SolTheme.appearance.compact
            val titleLines = if (compact) 1 else 2
            holder.title.minLines = titleLines
            holder.title.maxLines = titleLines
            val titleLinePx = kotlin.math.ceil(
                holder.title.paint.fontMetrics.let {
                    it.descent - it.ascent
                }
            ).toInt()
            val artistLinePx = kotlin.math.ceil(
                holder.artist.paint.fontMetrics.let {
                    it.descent - it.ascent
                }
            ).toInt()
            val vPad = SolTheme.dp(context, if (compact) 5 else 9)
            val needed = titleLines * titleLinePx +
                SolTheme.dp(context, 2) + artistLinePx + 2 * vPad
            setCellHeight(
                view,
                maxOf(
                    SolTheme.dp(context, if (compact) 58 else 72), needed
                )
            )
        }
        val isCurrent = song.id == currentSongId
        holder.title.text = song.title
        holder.title.setTextColor(if (isCurrent) SolTheme.accent else SolTheme.textPrimary)
        holder.title.setTypeface(null, Typeface.BOLD)
        holder.artist.text = songMetaLine(song.artist, song.album)
        holder.duration.text = MusicRepository.formatDuration(song.duration)
        holder.nowPlaying.visibility = if (isCurrent) View.VISIBLE else View.GONE
        // Na grade ficam brancas sobre a capa; na lista, na cor do tema.
        holder.nowPlaying.barColor =
            if (holder.grid) Color.WHITE else SolTheme.accent
        holder.nowPlaying.invalidate()
        holder.favorite.visibility = if (favoriteIds.contains(song.id)) View.VISIBLE else View.GONE
        holder.favorite.setColorFilter(SolTheme.accent)
        if (gridMode) {
            // Grade como na ilustração: play e duração sobre a capa.
            holder.duration.visibility = View.VISIBLE
            holder.durationBadge?.visibility = View.GONE
        }

        val cover = holder.cover
        // A view reciclada pode vir de um voo de capa: nunca
        // herdar a transparência dele.
        cover.alpha = 1f
        cover.invalidateOutline()
        if (cover.tag != song.id) {
            cover.tag = song.id
            // 2.6.2: enquanto a capa carrega, superfície neutra
            // na cor do tema (limpa a capa da música anterior da
            // view reciclada). A arte de exemplo só aparece se a
            // busca terminar sem capa — nunca piscando na rolagem.
            cover.scaleType = ImageView.ScaleType.CENTER_CROP
            cover.setPadding(0, 0, 0, 0)
            cover.imageTintList = null
            cover.clearColorFilter()
            cover.setImageBitmap(null)
            if (!gridMode) cover.setBackgroundColor(SolTheme.surface2)
            // 2.9.1: grade maior pede capa em resolução maior
            // (200px borrava nos 118dp em tela densa).
            AlbumArtLoader.loadAsync(
                context, song, if (gridMode) 480 else 200
            ) { bmp ->
                if (cover.tag != song.id) return@loadAsync
                when (coverDisplayState(true, bmp != null)) {
                    CoverDisplayState.COVER ->
                        // 2.5.2: proporcional sempre; Inteira sobre
                        // fundo das bordas, sem faixa preta/oval.
                        SolTheme.applyCoverBitmap(cover, bmp!!)
                    CoverDisplayState.NO_COVER ->
                        cover.setImageBitmap(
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
        }
        // 2.9.0: entrada em cascata só na primeira exibição dos
        // primeiros itens; reciclado na rolagem não reanima.
        if (position < 14 && enteredIds.add(song.id)) {
            Anim.fadeEnter(view, delayMs = position * 22L)
        } else {
            view.animate().cancel()
            view.alpha = 1f; view.translationY = 0f
            view.scaleX = 1f; view.scaleY = 1f
        }
        return view
    }
}


/** Lógica pura da célula da grade (2.13.1), testável na JVM. */
object GridCellOps {
    /**
     * Altura fixa da célula: capa + respiros + SEMPRE 2 linhas
     * de título + 1 de artista, independente do título real.
     * É o que mantém as colunas alinhadas no GridView.
     */
    fun cellHeightPx(
        coverPx: Int,
        spacingPx: Int,
        titleLinePx: Int,
        artistLinePx: Int
    ): Int = coverPx + spacingPx + 2 * titleLinePx + artistLinePx

    /**
     * Colunas que cabem com capas de uns 180dp; nunca menos de 2.
     * Com o celular deitado ([low]) a capa fica menor, para
     * aparecer inteira junto com o título.
     */
    fun columns(screenWidthDp: Float, low: Boolean = false): Int =
        ((screenWidthDp - 28 + 10) / if (low) 130 else 180)
            .toInt().coerceIn(2, 8)

    /** Capa quadrada da coluna, descontando o padding da célula. */
    fun coverDp(screenWidthDp: Float): Int {
        val count = columns(screenWidthDp)
        return ((screenWidthDp - 28 - 10 * (count - 1)) / count)
            .toInt().coerceAtLeast(118) - 4
    }
}
