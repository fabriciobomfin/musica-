package com.sol.player

import android.content.Context

/**
 * Playlists salvas localmente em SharedPreferences, sem conta e sem internet.
 * Formato: playlist_<nome> = ids das musicas separados por virgula.
 */
object PlaylistStore {
    private const val PREFS = "sol_player_playlists"
    private const val KEY_NAMES = "playlist_names"

    fun listNames(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_NAMES, emptySet())?.sorted() ?: emptyList()
    }

    fun create(context: Context, name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet(KEY_NAMES, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (names.contains(clean)) return false
        names.add(clean)
        prefs.edit().putStringSet(KEY_NAMES, names).apply()
        return true
    }

    /** True se entrou; false se já estava (não duplica, 2.9.0). */
    fun addSong(context: Context, playlist: String, songId: Long): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = getIds(context, playlist).toMutableList()
        if (ids.contains(songId)) return false
        ids.add(songId)
        prefs.edit().putString("playlist_$playlist", ids.joinToString(",")).apply()
        return true
    }

    fun getIds(context: Context, playlist: String): List<Long> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("playlist_$playlist", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return LibraryOps.dedupeIds(
            raw.split(",").mapNotNull { it.toLongOrNull() }
        )
    }

    fun getSongs(context: Context, playlist: String, allSongs: List<Song>): List<Song> {
        // 1.11.0: preserva a ordem salva (fila salva como playlist, 54).
        val byId = allSongs.associateBy { it.id }
        return getIds(context, playlist).mapNotNull { byId[it] }
    }

    /** Grava a lista exata de ids, na ordem (54: salvar a fila). */
    fun setSongs(context: Context, playlist: String, ids: List<Long>) {
        create(context, playlist)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(
            "playlist_$playlist",
            LibraryOps.dedupeIds(ids).joinToString(",")
        ).apply()
    }

    fun removeSong(context: Context, playlist: String, songId: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val remaining = getIds(context, playlist).filterNot { it == songId }
        prefs.edit().putString("playlist_$playlist", remaining.joinToString(",")).apply()
    }

    /** Tira a música de todas as playlists (excluída do celular). */
    fun removeSongFromAll(context: Context, songId: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for (name in listNames(context)) {
            val remaining = SongRemovalOps.withoutId(getIds(context, name), songId)
            editor.putString("playlist_$name", remaining.joinToString(","))
        }
        editor.apply()
    }

    fun delete(context: Context, playlist: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet(KEY_NAMES, emptySet())?.toMutableSet() ?: mutableSetOf()
        names.remove(playlist)
        prefs.edit().remove("playlist_$playlist").putStringSet(KEY_NAMES, names).apply()
    }
}
