package com.sol.player

import android.content.Context

/** Últimas músicas tocadas (máx. 20, mais recente primeiro, sem duplicar). */
object RecentStore {
    private const val PREFS = "sol_player_recents"
    private const val KEY_IDS = "recent_ids"
    private const val MAX = 20

    fun ids(context: Context): List<Long> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_IDS, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.toLongOrNull() }
    }

    fun add(context: Context, songId: Long) {
        val current = ids(context).toMutableList()
        current.remove(songId)
        current.add(0, songId)
        val trimmed = current.take(MAX)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IDS, trimmed.joinToString(",")).apply()
    }

    /** Remove sem registrar reprodução (música excluída do celular). */
    fun remove(context: Context, songId: Long) {
        val remaining = SongRemovalOps.withoutId(ids(context), songId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_IDS, remaining.joinToString(",")).apply()
    }

    fun orderedSongs(context: Context, allSongs: List<Song>): List<Song> {
        val byId = allSongs.associateBy { it.id }
        return ids(context).mapNotNull { byId[it] }
    }
}
