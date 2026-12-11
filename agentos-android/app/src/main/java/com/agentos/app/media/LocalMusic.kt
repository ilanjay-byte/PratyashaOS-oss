package com.agentos.app.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.agentos.app.deviceowner.DeviceOwnerManager
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

private const val TAG = "LocalMusic"

/** A song stored on the phone, as Android's media index (MediaStore) knows it. */
data class LocalTrack(
    val id: Long,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val fileName: String,
    val durationMs: Long,
)

/**
 * The user's own songs: anything MediaStore marks as music (FLAC, MP3, AAC, …), wherever it
 * was copied. Read-only, on-device. Needs READ_MEDIA_AUDIO (Android 13+), which AgentOS grants
 * itself as Device Owner; on a phone where it isn't Device Owner the app asks for it.
 */
object LocalMusicLibrary {
    private val permission =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAccess(context: Context): Boolean {
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) return true
        DeviceOwnerManager.grantPermissionSilently(context, permission)
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun tracks(context: Context): List<LocalTrack> {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DURATION,
        )
        val out = mutableListOf<LocalTrack>()
        context.contentResolver.query(
            collection, projection, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += LocalTrack(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    title = cleanTitle(c.getString(1).orEmpty()),
                    artist = c.getString(2).orEmpty().takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty(),
                    album = c.getString(3).orEmpty(),
                    fileName = c.getString(4).orEmpty(),
                    durationMs = c.getLong(5),
                )
            }
        }
        return out
    }
}

/**
 * Picks songs for a spoken query, best first. Pure, so it's unit-tested.
 *
 * A title match beats an artist or album match: exact title, then title starting with the
 * query, then title containing it, then artist/album containing it, then every query word
 * found somewhere in title/artist/album/file name. Case, punctuation, a file extension and a
 * trailing "song"/"songs"/"music" are ignored, so "play oru kana song" finds "Oru Kana.flac".
 * A blank query returns nothing; the caller treats that as "the whole library".
 */
object LocalMusicMatcher {
    private val fillerTail = Regex("""\s+(?:songs?|tracks?|music|flac|mp3)$""")

    fun normalize(s: String): String =
        s.lowercase()
            .replace(Regex("""\.(flac|mp3|m4a|aac|ogg|opus|wav)$"""), "")
            .replace(Regex("""[^\p{L}\p{Nd}]+"""), " ")
            .trim()

    fun match(query: String, tracks: List<LocalTrack>): List<LocalTrack> {
        var q = normalize(query)
        while (fillerTail.containsMatchIn(q)) q = q.replace(fillerTail, "").trim()
        q = q.removePrefix("the song ").removePrefix("song ").trim()
        if (q.isEmpty()) return emptyList()
        val words = q.split(' ')
        return tracks.mapNotNull { t ->
            val title = normalize(t.title.ifBlank { t.fileName })
            val artist = normalize(t.artist)
            val album = normalize(t.album)
            val all = listOf(title, artist, album, normalize(t.fileName)).joinToString(" ")
            val score = when {
                title == q -> 5
                title.startsWith("$q ") -> 4
                " $title ".contains(" $q ") -> 3
                (artist.isNotEmpty() && " $artist ".contains(" $q ")) || (album.isNotEmpty() && " $album ".contains(" $q ")) -> 2
                words.all { w -> " $all ".contains(" $w ") } -> 1
                else -> 0
            }
            if (score > 0) t to score else null
        }.sortedByDescending { it.second }.map { it.first }
    }
}

/** Plays a queue of the user's own songs through [JamendoPlaybackService] (media3, FLAC-capable). */
class LocalMusicPlayer private constructor(private val appContext: Context) : NativeMediaControl {

    fun play(queue: List<LocalTrack>) {
        require(queue.isNotEmpty())
        val intent = Intent(appContext, JamendoPlaybackService::class.java).apply {
            putStringArrayListExtra(JamendoPlaybackService.EXTRA_QUEUE_URIS, ArrayList(queue.map { it.uri }))
            putStringArrayListExtra(JamendoPlaybackService.EXTRA_QUEUE_TITLES, ArrayList(queue.map { it.displayTitle() }))
            putStringArrayListExtra(JamendoPlaybackService.EXTRA_QUEUE_ARTISTS, ArrayList(queue.map { it.artist }))
        }
        // Set before starting, so the first transition is reported to this queue, not a stale one.
        JamendoPlaybackService.setOnTrackChangedListener { title, artist ->
            NowPlayingRegistry.updateTrackIfActive(this, title, artist.ifBlank { "On this phone" })
        }
        JamendoPlaybackService.setOnPlaybackEndedListener { NowPlayingRegistry.markEndedIfActive(this) }
        JamendoPlaybackService.setOnPlaybackErrorListener { NowPlayingRegistry.markErroredIfActive(this) }
        if (JamendoPlaybackService.isActive()) appContext.startService(intent) else ContextCompat.startForegroundService(appContext, intent)
        val first = queue.first()
        NowPlayingRegistry.setActive(PROVIDER, this, title = first.displayTitle(), subtitle = first.artist.ifBlank { "On this phone" }, mediaType = "music")
        Log.i(TAG, "Playing ${queue.size} local track(s), starting with \"${first.displayTitle()}\"")
    }

    override suspend fun pause(): Boolean = JamendoPlaybackService.pauseActive()
    override suspend fun resume(): Boolean = JamendoPlaybackService.resumeActive()
    override suspend fun stop(): Boolean {
        val stopped = JamendoPlaybackService.stopActive()
        NowPlayingRegistry.clearIfActive(this)
        return stopped
    }
    override suspend fun skip(): Boolean = JamendoPlaybackService.skipToNextActive()

    companion object {
        const val PROVIDER = "Your music"
        @Volatile private var instance: LocalMusicPlayer? = null
        fun get(context: Context): LocalMusicPlayer =
            instance ?: synchronized(this) { instance ?: LocalMusicPlayer(context.applicationContext).also { instance = it } }
    }
}

/**
 * Drops a download site's watermark from a title tag: "Oru Kana :: isaiwave.com" → "Oru Kana".
 * Also "Song - site.in", "Song | site.net", "Song [site.com]", "Song (www.site.com)".
 */
internal fun cleanTitle(raw: String): String {
    val site = """(?:www\.)?[\w-]+(?:\.[\w-]+)*\.(?:com|in|net|org|co|cc|io|info|me|ws|biz|to|fm)"""
    return raw
        .replace(Regex("""\s*[\[(]\s*$site\s*[\])]\s*$""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s*(?:::|[-|@~:])\s*$site\s*$""", RegexOption.IGNORE_CASE), "")
        .trim()
        .ifEmpty { raw.trim() }
}

internal fun LocalTrack.displayTitle(): String = title.ifBlank { fileName.substringBeforeLast('.') }

/**
 * play_local_music: with a query, the matching songs (best first; the rest of the library
 * follows, so "next" keeps going); without one, the whole library shuffled.
 */
class LocalMusicExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.PLAY_LOCAL_MUSIC, appContext) {
            val query = (parameters["query"] as? ParamValue.StringValue)?.value?.takeIf { it.isNotBlank() }
            val result = playLocal(appContext, query)
                ?: error(
                    if (query == null) "No songs found on this phone. Copy music into the Music folder, then try again."
                    else "No song on this phone matches \"$query\".",
                )
            result
        }

    companion object {
        /** Plays and returns the tool output, or null when nothing matched. Shared with
         *  play_archive_media, which tries the user's own songs before the online catalogs. */
        fun playLocal(context: Context, query: String?): Map<String, ParamValue>? {
            check(LocalMusicLibrary.hasAccess(context)) { "AgentOS needs permission to read music on this phone." }
            val library = LocalMusicLibrary.tracks(context)
            if (library.isEmpty()) return null
            val queue = if (query == null) {
                library.shuffled()
            } else {
                val hits = LocalMusicMatcher.match(query, library)
                if (hits.isEmpty()) return null
                hits + (library - hits.toSet())
            }
            LocalMusicPlayer.get(context).play(queue)
            val first = queue.first()
            return mapOf(
                "title" to first.displayTitle().asParam(),
                "creator" to first.artist.asParam(),
                "queued" to queue.size.asParam(),
                "shuffled" to (query == null).asParam(),
                "format" to first.fileName.substringAfterLast('.', "").uppercase().asParam(),
                "source" to "your music".asParam(),
            )
        }
    }
}
