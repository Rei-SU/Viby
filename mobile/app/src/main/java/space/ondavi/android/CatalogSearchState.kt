package space.ondavi.android

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray

internal val searchKinds = listOf(CatalogKind.Song, CatalogKind.Artist, CatalogKind.Album, CatalogKind.Playlist)

internal suspend fun MusicSource.searchAcrossKinds(query: String): List<CatalogEntry> = coroutineScope {
    val responses = searchKinds.map { kind ->
        async {
            try {
                Result.success(search(query, kind))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }.awaitAll()
    if (responses.all { it.isFailure }) responses.first().getOrThrow()
    responses.flatMap { it.getOrDefault(emptyList()) }
}

internal class RecentSearches(context: Context) {
    private val preferences = context.getSharedPreferences("recent_searches", Context.MODE_PRIVATE)

    fun read(): List<String> {
        val rows = try {
            JSONArray(preferences.getString("queries", "[]"))
        } catch (_: org.json.JSONException) {
            return emptyList()
        }
        return (0 until rows.length()).mapNotNull { rows.optString(it).trim().takeIf(String::isNotEmpty) }.take(8)
    }

    fun add(query: String): List<String> {
        val trimmed = query.trim()
        val recent = read()
        if (trimmed.isEmpty()) return recent
        val next = (listOf(trimmed) + recent.filterNot { it.equals(trimmed, ignoreCase = true) }).take(8)
        preferences.edit { putString("queries", JSONArray(next).toString()) }
        return next
    }

    fun clear() {
        preferences.edit { remove("queries") }
    }
}
