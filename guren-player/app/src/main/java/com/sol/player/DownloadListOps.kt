package com.sol.player

/**
 * 1.11.2: filtro rápido e ordenação da lista de download.
 * Funções puras/testáveis na JVM — a tela só fornece os estados
 * (novo, baixado, já tem) de cada vídeo.
 */
enum class DownloadListFilter(val label: String) {
    TODOS("Todos"),
    NOVOS("Novos"),
    NAO_BAIXADOS("Não baixados"),
    BAIXADOS("Baixados");

    companion object {
        fun fromName(name: String?): DownloadListFilter =
            entries.firstOrNull { it.name == name } ?: TODOS
    }
}

enum class DownloadListSort(val label: String) {
    RECENTES("Recentes"),
    MAIS_VISTOS("Mais vistos");

    companion object {
        fun fromName(name: String?): DownloadListSort =
            entries.firstOrNull { it.name == name } ?: RECENTES
    }
}

object DownloadListOps {
    // 2.6.1: compilado 1x, não a cada célula do Baixar.
    private val WHITESPACE = Regex("""\s+""")

    /**
     * Aplica o filtro rápido. "Não baixados" exclui também quem já
     * tem a música equivalente na biblioteca (selo Já tem): o filtro
     * serve para achar o que falta baixar.
     */
    fun <T> filter(
        rows: List<T>,
        filter: DownloadListFilter,
        isNew: (T) -> Boolean,
        audioDownloaded: (T) -> Boolean,
        videoDownloaded: (T) -> Boolean,
        hasEquivalent: (T) -> Boolean
    ): List<T> = when (filter) {
        DownloadListFilter.TODOS -> rows
        DownloadListFilter.NOVOS -> rows.filter {
            isNew(it) && !audioDownloaded(it)
        }
        DownloadListFilter.NAO_BAIXADOS -> rows.filter {
            !audioDownloaded(it) && !hasEquivalent(it)
        }
        DownloadListFilter.BAIXADOS -> rows.filter {
            audioDownloaded(it) || videoDownloaded(it)
        }
    }

    /**
     * 1.12.1: filtro "Sem Shorts" — devolve a lista sem os Shorts
     * e quantos foram ocultados (para o status mostrar). Puro.
     */
    fun <T> hideShorts(
        rows: List<T>,
        isShort: (T) -> Boolean
    ): Pair<List<T>, Int> {
        val kept = rows.filter { !isShort(it) }
        return kept to (rows.size - kept.size)
    }

    /**
     * Ordena a lista. Recentes mantém a ordem que veio do canal
     * (já é do mais novo para o mais antigo) quando não há data;
     * com data conhecida, o mais novo fica no topo. Mais vistos
     * usa as visualizações do texto de meta; sem número conhecido,
     * vai para o fim sem bagunçar o resto (ordenação estável).
     */
    fun <T> sort(
        rows: List<T>,
        sort: DownloadListSort,
        publishedAt: (T) -> Long,
        meta: (T) -> String
    ): List<T> = when (sort) {
        DownloadListSort.RECENTES ->
            if (rows.any { publishedAt(it) > 0L }) {
                rows.sortedByDescending { publishedAt(it) }
            } else {
                rows
            }
        DownloadListSort.MAIS_VISTOS ->
            rows.sortedByDescending { parseViews(meta(it)) }
    }

    /**
     * Visualizações a partir do meta ("2,4 mi de visualizações",
     * "1,2 mil visualizações", "73 visualizações", "2.4M views").
     * -1 quando não dá para saber.
     */
    fun parseViews(meta: String?): Long {
        if (meta.isNullOrBlank()) return -1L
        // YouTube usa espaço não-quebrável ("1,2 mi vezes").
        val text = meta.lowercase().replace('\u00A0', ' ')
        val match = Regex(
            """([\d]+(?:[.,][\d]+)*)\s*(mi|mil|m|k)?\s*(?:de\s+)?(?:visualiza|views)"""
        ).find(text) ?: return -1L
        val rawNumber = match.groupValues[1]
        val number = when {
            // "1.462.848 visualizações": pontos de milhar.
            Regex("""\d{1,3}(\.\d{3})+""").matches(rawNumber) ->
                rawNumber.replace(".", "").toDoubleOrNull()
            // "2,4 mi": vírgula decimal.
            rawNumber.contains(',') ->
                rawNumber.replace(".", "").replace(',', '.')
                    .toDoubleOrNull()
            else -> rawNumber.toDoubleOrNull()
        } ?: return -1L
        val multiplier = when (match.groupValues[2]) {
            "mi", "m" -> 1_000_000.0
            "mil", "k" -> 1_000.0
            else -> 1.0
        }
        return (number * multiplier).toLong()
    }

    /**
     * Meta curto para o card: "2,4 mi de visualizações • há 2 anos"
     * vira "2,4 mi views • há 2 anos", sem corte feio na tela.
     */
    fun shortMeta(meta: String?): String {
        if (meta.isNullOrBlank()) return ""
        return meta
            .replace(" de visualizações", " views")
            .replace(" visualizações", " views")
            .replace(" de visualizacoes", " views")
            .replace(" visualizacoes", " views")
            .replace(WHITESPACE, " ")
            .trim()
    }
}
