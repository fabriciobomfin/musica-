package com.sol.player

import android.content.Context

/** Favoritas salvas localmente em SharedPreferences, sem conta e sem internet. */
object FavoritesStore {
    private const val PREFS = "sol_player_favorites"
    private const val KEY_IDS = "favorite_ids"

    fun ids(context: Context): Set<Long> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_IDS, emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()
    }

    fun isFavorite(context: Context, songId: Long): Boolean = songId in ids(context)

    /** Substitui o conjunto (usado na importação de backup já mesclada). */
    fun setAll(context: Context, ids: Set<Long>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_IDS, ids.map { it.toString() }.toSet()).apply()
    }

    /** Remove sem alternar (música excluída do celular). */
    fun remove(context: Context, songId: Long) {
        setAll(context, SongRemovalOps.withoutId(ids(context), songId))
    }

    /** Retorna true se ficou favorita, false se foi removida. */
    fun toggle(context: Context, songId: Long): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = ids(context).toMutableSet()
        val nowFav = if (current.contains(songId)) {
            current.remove(songId); false
        } else {
            current.add(songId); true
        }
        prefs.edit().putStringSet(KEY_IDS, current.map { it.toString() }.toSet()).apply()
        return nowFav
    }
}
