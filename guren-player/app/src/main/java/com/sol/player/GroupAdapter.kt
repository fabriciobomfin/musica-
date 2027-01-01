package com.sol.player

import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

data class GroupItem(
    val name: String,
    val count: Int,
    val songs: List<Song>,
    /** Playlist automática (1.8.0): marcada na lista e sem apagar. */
    val automatic: Boolean = false,
    /** Mantém a ordem própria (ex.: Mais tocadas) em vez de ordenar. */
    val preserveOrder: Boolean = false,
    /** "manual", "auto", "smart", "collection", "artist",
     *  "album" ou "folder" (2.9.0). */
    val kind: String = "manual",
    /** Id da regra/coleção quando kind é smart/collection. */
    val kindId: String = ""
)

/**
 * Playlists/artistas/álbuns/pastas (2.9.0): cartão no estilo
 * escolhido, mosaico com até 4 capas distintas da playlist (ou
 * capa representativa circular do artista), nome em até 2 linhas,
 * contagem + duração total. Sem play sobre a arte; contorno
 * colorido só se a opção estiver ligada.
 */
class GroupAdapter(
    private val context: Context,
    private var groups: List<GroupItem>
) : BaseAdapter() {

    private class Holder(val view: View) {
        val coverWrap: FrameLayout =
            view.findViewById(R.id.groupCoverWrap)
        val title: TextView = view.findViewById(R.id.groupTitle)
        val count: TextView = view.findViewById(R.id.groupCount)
        var boundKey: String = ""
    }

    private val enteredKeys = HashSet<String>()

    fun update(newGroups: List<GroupItem>) {
        val same = newGroups.map { it.kind + it.name } ==
            groups.map { it.kind + it.name }
        groups = newGroups
        if (!same) enteredKeys.clear()
        notifyDataSetChanged()
    }

    override fun getCount(): Int = groups.size
    override fun getItem(position: Int): Any = groups[position]
    override fun getItemId(position: Int): Long =
        groups.getOrNull(position)
            ?.let { (it.kind + it.name).hashCode().toLong() } ?: -1L
    override fun hasStableIds(): Boolean = true

    override fun getView(
        position: Int, convertView: View?, parent: ViewGroup
    ): View {
        val holder: Holder
        val view: View
        if (convertView == null) {
            view = LayoutInflater.from(context)
                .inflate(R.layout.item_group, parent, false)
            holder = Holder(view)
            view.tag = holder
        } else {
            view = convertView
            holder = view.tag as Holder
        }
        val group = groups[position]
        // Cartão no estilo escolhido (+ contornos se ligados).
        view.background = SolTheme.card(context)
        // 2.9.1: regra/coleção/automática em cartão compacto
        // (capa 44dp, menos respiro) para as playlists dele
        // terem destaque. Reciclado sempre reajusta os tamanhos.
        val compact = group.kind in listOf("smart", "collection", "auto")
        val coverDp = if (compact) 52 else 72
        // 2.10.0: altura FIXA por tipo. O GridView recicla linhas
        // assumindo altura uniforme; cartão compacto/normal com
        // wrap_content sobrepunha texto na rolagem (vídeo 20/12).
        // 2.11.0: altura fixa por tipo, mas crescendo com a
        // fonte do aparelho (1,3x dele cortava nome/contagem).
        val fontScale = context.resources.configuration.fontScale
            .coerceIn(1f, 1.5f)
        val cardHeightDp = ((if (compact) 72 else 96) * fontScale)
            .toInt()
        view.layoutParams = android.widget.AbsListView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            SolTheme.dp(context, cardHeightDp)
        )
        holder.coverWrap.layoutParams = LinearLayout.LayoutParams(
            SolTheme.dp(context, coverDp), SolTheme.dp(context, coverDp)
        )
        val vPad = SolTheme.dp(context, if (compact) 7 else 10)
        view.setPadding(
            SolTheme.dp(context, 10), vPad,
            SolTheme.dp(context, 12), vPad
        )
        view.minimumHeight = SolTheme.dp(context, cardHeightDp)
        holder.title.textSize = if (compact) 15f else 16.5f
        holder.title.maxLines = 2
        holder.count.maxLines = if (compact) 1 else 2
        holder.title.text = group.name
        holder.title.setTextColor(SolTheme.textPrimary)
        val songs = LibraryOps.dedupeSongs(group.songs)
        val totalMs = songs.sumOf { it.duration }
        val count = songs.size
        val countText = if (count == 1) "1 música"
            else "$count músicas"
        val base = if (totalMs > 0) {
            "$countText • ${formatTotalTime(totalMs)}"
        } else countText
        holder.count.text = when (group.kind) {
            "smart" -> "✨ Regra • $countText"
            "collection" -> "🗂 Coleção • $countText"
            "auto" -> "✨ Automática • $countText"
            else -> if (group.automatic) {
                "✨ Automática • $base"
            } else base
        }
        holder.count.setTextColor(SolTheme.textSecondary)

        val mosaic = LibraryOps.mosaicSongs(songs)
        val key = group.kind + "|" + group.name + "|" + coverDp + "|" +
            mosaic.joinToString(",") { it.id.toString() }
        if (holder.boundKey != key) {
            holder.boundKey = key
            buildCover(holder.coverWrap, group, mosaic, key, coverDp)
        }
        // 2.10.0: entrada só com fade, sem translationY — subir
        // cartão reciclado na rolagem gerava fantasma/sobreposição.
        if (position < 12 && enteredKeys.add(key)) {
            Anim.fadeEnter(view, delayMs = position * 22L)
        } else {
            view.animate().cancel()
            view.alpha = 1f; view.translationY = 0f
            view.scaleX = 1f; view.scaleY = 1f
        }
        return view
    }

    /**
     * Artista/álbum/pasta: capa representativa (artista circular).
     * Playlist: mosaico 2x2 de capas distintas; com menos de 4,
     * grade proporcional sem repetir capa.
     */
    private fun buildCover(
        wrap: FrameLayout, group: GroupItem,
        mosaic: List<Song>, key: String, coverDp: Int = 76
    ) {
        wrap.removeAllViews()
        if (group.kind == "artist") {
            // Círculo de verdade, sem quadrado atrás.
            wrap.background = null
            SolTheme.clipCircle(wrap)
        } else {
            wrap.background = NeoUi.glass(
                context, SolTheme.appearance.coverRadiusDp,
                SolTheme.surface2, SolTheme.accent, 1.1f
            )
            SolTheme.clipCover(wrap, SolTheme.appearance.coverRadiusDp)
        }
        val size = SolTheme.dp(context, coverDp)
        if (mosaic.isEmpty()) {
            wrap.addView(noteIcon(size))
            return
        }
        val playlistLike = group.kind in
            listOf("manual", "auto", "smart", "collection")
        if (!playlistLike || mosaic.size == 1) {
            val cover = coverImage(mosaic.first(), size, key, group)
            if (group.kind == "artist") SolTheme.clipCircle(cover)
            wrap.addView(
                cover, FrameLayout.LayoutParams(size, size)
            )
            return
        }
        val cells = mosaic.take(4)
        val cols = if (cells.size == 2) 2 else 2
        val rows = (cells.size + cols - 1) / cols
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        var index = 0
        for (r in 0 until rows) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (c in 0 until cols) {
                if (index >= cells.size) break
                val cellSize = size / cols
                val cellHeight = size / rows
                row.addView(
                    coverImage(cells[index], cellSize, key, group),
                    LinearLayout.LayoutParams(cellSize, cellHeight)
                )
                index++
            }
            column.addView(
                row, LinearLayout.LayoutParams(size, size / rows)
            )
        }
        wrap.addView(column, FrameLayout.LayoutParams(size, size))
    }

    private fun noteIcon(size: Int): ImageView =
        ImageView(context).apply {
            setImageResource(R.drawable.ic_music_note)
            setColorFilter(SolTheme.textHint)
            scaleType = ImageView.ScaleType.CENTER
            val pad = (size * 0.29f).toInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = FrameLayout.LayoutParams(size, size)
        }

    private fun coverImage(
        song: Song, size: Int, key: String, group: GroupItem
    ): ImageView {
        val cover = ImageView(context).apply {
            contentDescription = "Capa de ${group.name}"
            scaleType = ImageView.ScaleType.CENTER_CROP
            // Carregando = neutro, sem arte de exemplo piscando.
            setImageDrawable(null)
            background = SolTheme.rounded(
                context, SolTheme.surface3, 0
            )
        }
        // 2.10.0: tag identifica o pedido. Antes o callback era
        // descartado se cover.parent == null — e capa em cache
        // responde SÍNCRONO, antes do addView, então a capa nunca
        // aparecia (cartões escuros do vídeo). Tag não depende de pai.
        cover.tag = key + "|" + song.id
        AlbumArtLoader.loadAsync(context, song, 320) { bmp ->
            if (cover.tag != key + "|" + song.id) return@loadAsync
            if (bmp != null) {
                SolTheme.applyCoverBitmap(cover, bmp)
            } else {
                // Sem capa de verdade: arte gerada, variando por
                // grupo (não a mesma pra todos).
                val variant = (group.name.hashCode() % 6 + 6) % 6
                SolTheme.applyCoverBitmap(
                    cover,
                    AppearanceUi.previewCoverBitmap(
                        variant, Appearance.FILL_CROP
                    )
                )
            }
        }
        return cover
    }
}
