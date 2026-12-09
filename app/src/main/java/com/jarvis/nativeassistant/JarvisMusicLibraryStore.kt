package com.jarvis.nativeassistant

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.database.Cursor
import android.provider.OpenableColumns
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal object JarvisMusicLibraryStore {
    private const val PREFS = "jarvis_music_library_v1"
    private const val KEY_PLAYLISTS = "playlists"
    private const val KEY_STARTER_COLLECTIONS_SEEDED = "starter_collections_seeded"
    private val starterCollections = listOf("Favorites", "Happy Mix", "Chill Vibes", "Focus Mode")

    data class Track(val title: String, val uri: String)
    data class Playlist(val name: String, val tracks: List<Track>)

    @Synchronized fun playlists(context: Context): List<Playlist> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PLAYLISTS, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val p = array.optJSONObject(i) ?: return@mapNotNull null
                val name = p.optString("name").trim()
                if (name.isBlank()) return@mapNotNull null
                val rows = p.optJSONArray("tracks") ?: JSONArray()
                val tracks = (0 until rows.length()).mapNotNull { j ->
                    val t = rows.optJSONObject(j) ?: return@mapNotNull null
                    val title = t.optString("title").trim()
                    val uri = t.optString("uri").trim()
                    if (title.isBlank() || uri.isBlank()) null else Track(title, uri)
                }
                Playlist(name, tracks)
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized fun ensureStarterCollections(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_STARTER_COLLECTIONS_SEEDED, false)) return
        val current = playlists(context).toMutableList()
        starterCollections.forEach { starter ->
            if (current.none { it.name.equals(starter, ignoreCase = true) }) {
                current += Playlist(starter, emptyList())
            }
        }
        save(context, current)
        prefs.edit().putBoolean(KEY_STARTER_COLLECTIONS_SEEDED, true).apply()
    }

    @Synchronized fun createPlaylist(context: Context, name: String): Boolean {
        val clean = name.trim().take(40)
        if (clean.isBlank() || playlists(context).any { it.name.equals(clean, true) }) return false
        save(context, playlists(context) + Playlist(clean, emptyList()))
        return true
    }

    @Synchronized fun deletePlaylist(context: Context, name: String): Boolean {
        val old = playlists(context)
        val next = old.filterNot { it.name.equals(name, true) }
        if (next.size == old.size) return false
        save(context, next)
        return true
    }

    @Synchronized fun addTrack(context: Context, playlistName: String, title: String, uri: Uri): Boolean {
        val rows = playlists(context).toMutableList()
        val index = rows.indexOfFirst { it.name.equals(playlistName, true) }
        if (index < 0) return false
        val track = Track(title.trim().ifBlank { "Audio track" }.take(120), uri.toString())
        if (rows[index].tracks.any { it.uri == track.uri }) return false
        rows[index] = rows[index].copy(tracks = rows[index].tracks + track)
        save(context, rows)
        return true
    }

    @Synchronized fun removeTrack(context: Context, playlistName: String, uri: String): Boolean {
        val rows = playlists(context).toMutableList()
        val index = rows.indexOfFirst { it.name.equals(playlistName, true) }
        if (index < 0) return false
        val old = rows[index]
        val tracks = old.tracks.filterNot { it.uri == uri }
        if (tracks.size == old.tracks.size) return false
        rows[index] = old.copy(tracks = tracks)
        save(context, rows)
        return true
    }

    fun tracks(context: Context, playlistName: String): List<Track> =
        playlists(context).firstOrNull { it.name.equals(playlistName, true) }?.tracks.orEmpty()

    fun findPlaylist(context: Context, spoken: String): Playlist? {
        val q = normalize(spoken)
        return playlists(context).filter { normalize(it.name).isNotBlank() }
            .sortedByDescending { normalize(it.name).length }
            .firstOrNull { q.contains(normalize(it.name)) || normalize(it.name) == q }
    }

    fun findTrack(context: Context, spoken: String): Track? {
        val q = normalize(spoken)
        return playlists(context).flatMap { it.tracks }
            .sortedByDescending { normalize(it.title).length }
            .firstOrNull { normalize(it.title).isNotBlank() && (q.contains(normalize(it.title)) || normalize(it.title) == q) }
    }

    fun latestRecording(context: Context): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val projection = arrayOf(MediaStore.Audio.Media._ID)
            val selection = "${MediaStore.Audio.Media.RELATIVE_PATH}=?"
            val args = arrayOf(Environment.DIRECTORY_MUSIC + "/JARVIS Recordings/")
            val sort = "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
            return runCatching {
                context.contentResolver.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, args, sort
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        android.content.ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)
                        )
                    } else null
                }
            }.getOrNull()
        }
        val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "JARVIS Recordings")
        return directory.listFiles()?.filter { it.isFile && it.extension.equals("m4a", true) }
            ?.maxByOrNull { it.lastModified() }?.let { Uri.fromFile(it) }
    }

    fun displayName(context: Context, uri: Uri): String {
        var name = ""
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0).orEmpty()
            }
        }
        return name.ifBlank { uri.lastPathSegment?.substringAfterLast('/') ?: "Audio track" }
    }

    @Synchronized private fun save(context: Context, rows: List<Playlist>) {
        val array = JSONArray()
        rows.forEach { p ->
            val tracks = JSONArray()
            p.tracks.forEach { t -> tracks.put(JSONObject().put("title", t.title).put("uri", t.uri)) }
            array.put(JSONObject().put("name", p.name).put("tracks", tracks))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PLAYLISTS, array.toString()).apply()
    }

    private fun normalize(value: String) = value.lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
