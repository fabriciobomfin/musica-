package com.sol.player

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val duration: Long,
    val uri: String,
    val path: String,
    val folder: String,
    val dateAdded: Long = 0,
    /** Tamanho do arquivo (bytes); entra na chave de cache da capa. */
    val sizeBytes: Long = 0,
    /** DATE_MODIFIED do MediaStore (segundos); idem. */
    val dateModified: Long = 0
) {
    val folderName: String
        get() = folder.substringAfterLast('/').ifEmpty { "Músicas" }
}

/**
 * Linha de meta da música (2.7.0): artista • álbum, sem repetir
 * quando são o mesmo nome ("BLXCK • BLXCK" vira só "BLXCK").
 * Comparação sem caixa/espaços das pontas; vazio some da linha.
 */
fun songMetaLine(artist: String, album: String): String {
    val a = artist.trim()
    val b = album.trim()
    return when {
        a.isEmpty() -> b
        b.isEmpty() -> a
        a.equals(b, ignoreCase = true) -> a
        else -> "$a • $b"
    }
}

/**
 * Mesma biblioteca? (2.7.0) Compara o que a tela mostra; se a
 * releitura do onResume trouxer exatamente o mesmo, a tela não
 * precisa remontar nada. Baixou/editou/apagou -> muda e atualiza.
 */
fun sameLibrary(a: List<Song>, b: List<Song>): Boolean {
    if (a.size != b.size) return false
    for (i in a.indices) {
        val x = a[i]; val y = b[i]
        if (x.id != y.id || x.title != y.title ||
            x.artist != y.artist || x.album != y.album ||
            x.albumId != y.albumId ||
            x.duration != y.duration || x.dateAdded != y.dateAdded ||
            x.sizeBytes != y.sizeBytes ||
            x.dateModified != y.dateModified ||
            x.path != y.path || x.uri != y.uri ||
            x.folder != y.folder
        ) return false
    }
    return true
}
