package com.sol.player

import java.text.Normalizer

/**
 * Biblioteca sem duplicação (2.9.0): dedupe por ID/caminho na
 * leitura, agrupamento de artista/álbum por nome normalizado
 * (BLXCK/blxck/espaços/<unknown> viram um grupo só) e capas do
 * mosaico distintas. Nada apaga arquivo: é só exibição/agrupação.
 * Puro/testável na JVM.
 */
object LibraryOps {

    /** Chave de nome: sem acento/caixa/espaço repetido/pontuação. */
    fun nameKey(raw: String): String {
        val s = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase().trim()
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        return if (s in UNKNOWN_KEYS) "" else s
    }

    private val UNKNOWN_KEYS = setOf(
        "", "unknown", "artista desconhecido", "album desconhecido",
        "desconhecido", "sem artista", "sem album"
    )

    fun isUnknownName(raw: String): Boolean = nameKey(raw).isEmpty()

    /**
     * Mesmo arquivo nunca aparece duas vezes: dedupe por
     * MediaStore ID e por caminho (releitura/pastas sobrepostas).
     * Mantém a primeira ocorrência, ordem preservada.
     */
    fun dedupeSongs(songs: List<Song>): List<Song> {
        // 2.14.0: caminho é sensível a caixa (pastas BLXCK/blxck
        // são arquivos diferentes) e uma linha descartada não
        // consome o ID/caminho de uma música legítima seguinte.
        val seenIds = HashSet<Long>()
        val seenPaths = HashSet<String>()
        return songs.filter { song ->
            val pathKey = song.path.trim()
            val dupId = song.id > 0 && song.id in seenIds
            val dupPath = pathKey.isNotEmpty() && pathKey in seenPaths
            if (dupId || dupPath) {
                false
            } else {
                if (song.id > 0) seenIds.add(song.id)
                if (pathKey.isNotEmpty()) seenPaths.add(pathKey)
                true
            }
        }
    }

    /**
     * Decisão por linha do MediaStore (2.14.0): música baixada
     * nunca some por metadado fraco. Duração 0 (não extraída),
     * DATA nulo e IS_MUSIC=0 com mime de áudio continuam na
     * biblioteca; só sai o que não é áudio ou é som curtíssimo
     * conhecido (toque/efeito < 1s com duração medida).
     * Retorna null = manter; senão o motivo do descarte.
     */
    fun libraryRowDropReason(
        isMusic: Int, durationMs: Long, mimeType: String?
    ): String? {
        val audioMime = mimeType?.startsWith("audio/") == true
        if (isMusic == 0 && !audioMime) return "nao-musica"
        if (durationMs in 1..999) return "curta"
        return null
    }

    /** Busca da biblioteca: sem acento/caixa, inclui a pasta. */
    fun matchesLibrarySearch(song: Song, query: String): Boolean {
        val q = nameKey(query)
        if (q.isEmpty()) return true
        return nameKey(song.title).contains(q) ||
            nameKey(song.artist).contains(q) ||
            nameKey(song.album).contains(q) ||
            nameKey(song.folderName).contains(q)
    }

    /** IDs de playlist sem repetir, ordem preservada. */
    fun dedupeIds(ids: List<Long>): List<Long> = ids.distinct()

    /**
     * Agrupa por artista/álbum/pasta normalizado. O nome exibido
     * é a grafia mais comum do grupo (desconhecido ganha rótulo
     * claro); músicas dedupadas por ID dentro do grupo.
     */
    fun groupByName(
        songs: List<Song>,
        unknownLabel: String,
        selector: (Song) -> String
    ): List<GroupItem> {
        val groups = LinkedHashMap<String, MutableList<Song>>()
        for (song in dedupeSongs(songs)) {
            groups.getOrPut(nameKey(selector(song))) { ArrayList() }
                .add(song)
        }
        return groups.entries.map { (key, members) ->
            val display = if (key.isEmpty()) {
                unknownLabel
            } else {
                members.map { selector(it).trim() }
                    .filter { it.isNotEmpty() }
                    .groupingBy { it }.eachCount()
                    .maxByOrNull { it.value }?.key ?: unknownLabel
            }
            GroupItem(display, members.size, members)
        }.sortedBy { nameKey(it.name).ifEmpty { "zzzz" } }
    }

    /**
     * Artista efetivo (2.10.0): metadado de alguns downloads traz
     * o TÍTULO da música como artista ("Morte | Big Bad Wolf
     * Song...", "Kono Dio Da!..."), poluindo Artistas com grupos
     * de 1 música. Se o artista parece título e o álbum/pasta
     * aponta um canal conhecido, agrupa pelo canal.
     */
    fun looksLikeTitleArtist(song: Song): Boolean {
        val artist = song.artist.trim()
        if (artist.isEmpty() || isUnknownName(artist)) return true
        if (artist.contains('|')) return true
        val a = nameKey(artist); val t = nameKey(song.title)
        if (a.isNotEmpty() && a == t) return true
        // Artista longo contido no título = título disfarçado.
        return a.split(' ').size >= 3 && t.contains(a)
    }

    fun groupArtists(songs: List<Song>): List<GroupItem> {
        val clean = dedupeSongs(songs)
        // Canais/artistas confiáveis: aparecem como álbum/pasta
        // ou têm 2+ músicas com o mesmo artista.
        val artistCounts = clean.groupingBy { nameKey(it.artist) }.eachCount()
        // Canal confiável: álbum == pasta (padrão dos downloads)
        // ou nome que é artista de 2+ músicas. Álbum comum (título
        // do disco) NÃO vira artista.
        val known = HashSet<String>()
        for (song in clean) {
            if ((artistCounts[nameKey(song.artist)] ?: 0) >= 2) {
                known.add(nameKey(song.artist))
            }
            if (!isUnknownName(song.album) &&
                nameKey(song.album) == nameKey(song.folderName)
            ) {
                known.add(nameKey(song.album))
            }
        }
        return groupByName(clean, "Artista desconhecido") { song ->
            val artist = song.artist.trim()
            val suspicious = looksLikeTitleArtist(song) ||
                ((artistCounts[nameKey(artist)] ?: 0) == 1 &&
                    nameKey(artist) !in known)
            if (!suspicious) {
                artist
            } else {
                listOf(song.album, song.folderName)
                    .firstOrNull {
                        it.isNotBlank() && !isUnknownName(it) &&
                            nameKey(it) in known &&
                            nameKey(it) != nameKey(song.title)
                    } ?: artist
            }
        }
    }

    /**
     * Capas do mosaico: até 4 músicas com capa provavelmente
     * distinta (álbum diferente ou título diferente) — nunca a
     * mesma capa repetida 4x havendo outras.
     */
    fun mosaicSongs(songs: List<Song>, max: Int = 4): List<Song> {
        val seen = HashSet<String>()
        val out = ArrayList<Song>()
        for (song in dedupeSongs(songs)) {
            val coverKey = if (song.albumId > 0) {
                "album:${song.albumId}:${nameKey(song.title)}"
            } else {
                "song:${song.id}"
            }
            // Mesmo álbum + mesmo título = mesma capa provável;
            // títulos diferentes do mesmo canal têm capas próprias
            // embutidas, então entram.
            if (seen.add(coverKey)) out.add(song)
            if (out.size >= max) break
        }
        return out
    }
}
