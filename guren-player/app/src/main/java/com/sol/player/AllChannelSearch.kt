package com.sol.player

import java.text.Normalizer

/** Um vídeo encontrado na busca em todos os canais, com o canal dono. */
data class ChannelVideo(
    val channel: ChannelInfo,
    val video: VideoItem
)

/**
 * Lógica pura da busca em todos os canais (sem Android, testável na JVM):
 * normalizar o termo (sem acento/caixa), casar todas as palavras no
 * título, deduplicar por vídeo, agrupar por canal e decidir se a lista
 * de um canal precisa ser buscada de novo na rede.
 */
object AllChannelSearch {

    /** Tempo que a lista buscada nesta sessão é considerada fresca. */
    const val FRESH_TTL_MILLIS: Long = 10L * 60L * 1000L

    /** Minúsculas, sem acentos e com espaços colapsados. Puro. */
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("""\p{Mn}+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /** Palavras do termo já normalizadas (vazio se o termo for branco). */
    fun tokens(term: String): List<String> =
        normalize(term).split(' ').filter { it.isNotBlank() }

    /**
     * O título casa com o termo? Todas as palavras do termo precisam
     * aparecer no título (em qualquer ordem, sem acento/caixa).
     * Termo em branco não casa com nada: buscar exige um termo.
     */
    fun matches(term: String, title: String): Boolean {
        val words = tokens(term)
        if (words.isEmpty()) return false
        val normalizedTitle = normalize(title)
        return words.all { normalizedTitle.contains(it) }
    }

    /**
     * Procura o termo nos vídeos de todos os canais, na ordem recebida
     * (canal a canal, e dentro do canal na ordem da lista dele).
     * O mesmo vídeo em dois canais entra uma vez só, valendo o primeiro
     * canal da lista (quem chama põe o canal ativo primeiro).
     */
    fun search(
        term: String,
        channelsVideos: List<Pair<ChannelInfo, List<VideoItem>>>
    ): List<ChannelVideo> {
        if (tokens(term).isEmpty()) return emptyList()
        val seenVideoIds = HashSet<String>()
        val results = ArrayList<ChannelVideo>()
        for ((channel, videos) in channelsVideos) {
            for (video in videos) {
                if (matches(term, video.title) && seenVideoIds.add(video.videoId)) {
                    results.add(ChannelVideo(channel, video))
                }
            }
        }
        return results
    }

    /**
     * Agrupa os resultados por canal dono, preservando a ordem em que
     * os canais aparecem nos resultados.
     */
    fun groupResults(
        results: List<ChannelVideo>
    ): Map<ChannelInfo, List<ChannelVideo>> {
        val grouped = LinkedHashMap<String, MutableList<ChannelVideo>>()
        val channelById = LinkedHashMap<String, ChannelInfo>()
        for (result in results) {
            channelById.putIfAbsent(result.channel.id, result.channel)
            grouped.getOrPut(result.channel.id) { ArrayList() }.add(result)
        }
        val byChannel = LinkedHashMap<ChannelInfo, List<ChannelVideo>>()
        for ((channelId, items) in grouped) {
            byChannel[channelById.getValue(channelId)] = items
        }
        return byChannel
    }

    /**
     * A lista deste canal precisa vir da rede? Sim, se nunca foi buscada
     * nesta sessão ([lastFetchedAtMillis] <= 0 — cache pode estar velho
     * ou nem existir) ou se a última busca passou do TTL. Busca recente
     * não repete, mesmo se o canal voltou vazio. Puro.
     */
    fun needsFetch(
        lastFetchedAtMillis: Long,
        nowMillis: Long,
        ttlMillis: Long = FRESH_TTL_MILLIS
    ): Boolean {
        if (lastFetchedAtMillis <= 0L) return true
        if (nowMillis < lastFetchedAtMillis) return false
        return nowMillis - lastFetchedAtMillis >= ttlMillis
    }
}
