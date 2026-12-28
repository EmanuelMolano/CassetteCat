@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package `in`.caffeinelabs.cassettecat.ui.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.PowerManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.graphics.scale
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import `in`.caffeinelabs.cassettecat.R
import `in`.caffeinelabs.cassettecat.data.library.MusicSource
import `in`.caffeinelabs.cassettecat.data.library.SongMetadataOverridesRepository
import `in`.caffeinelabs.cassettecat.data.playback.EmbeddedLyricsLoader
import `in`.caffeinelabs.cassettecat.data.playback.LocalLrcLoader
import `in`.caffeinelabs.cassettecat.data.playback.LrcLibClient
import `in`.caffeinelabs.cassettecat.data.playback.LyricLine
import `in`.caffeinelabs.cassettecat.data.playback.LyricsLookupResult
import `in`.caffeinelabs.cassettecat.data.playback.LyricsTranslation
import `in`.caffeinelabs.cassettecat.data.playback.LyricsTranslator
import `in`.caffeinelabs.cassettecat.data.playback.extractLyrics
import `in`.caffeinelabs.cassettecat.data.playback.parseLrc
import `in`.caffeinelabs.cassettecat.data.playback.resolveArtworkBitmap
import `in`.caffeinelabs.cassettecat.data.playback.toSessionSong
import `in`.caffeinelabs.cassettecat.data.settings.AppPreferencesRepository
import `in`.caffeinelabs.cassettecat.data.settings.ExternalService
import `in`.caffeinelabs.cassettecat.data.settings.ServiceSettingsRepository
import `in`.caffeinelabs.cassettecat.data.streaming.decodeSampledBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the lyrics widget in step with the player, with or without the app open.
 * Everything here runs on the main thread, which the player requires.
 */
internal class LyricsWidgetController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: Player,
    private val serverLyrics: suspend (String) -> String?
) : Player.Listener {

    private val lrcLib by lazy { LrcLibClient(context) }
    private val localLrc by lazy { LocalLrcLoader(context) }
    private val embedded by lazy { EmbeddedLyricsLoader(context) }
    private val translator by lazy { LyricsTranslator(context) }
    private val power by lazy { context.getSystemService(PowerManager::class.java) }

    // Everything below belongs to the song named by songKey.
    private var songKey: String? = null
    private var lookedUp = false
    private var lyrics: LyricsLookupResult? = null
    private var sourceLines: List<String> = emptyList()
    private var translated: List<String?>? = null
    private var translationSettled = false
    private var note: Int? = null
    private var coverKey: String? = null
    private var cover: Bitmap? = null

    private var loadJob: Job? = null
    private var coverJob: Job? = null
    private var tickJob: Job? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                // A translation that failed for lack of network gets another try.
                if (note == R.string.lyrics_translation_failed) translationSettled = false
                refresh()
            } else {
                tickJob?.cancel()
            }
        }
    }

    fun start() {
        ContextCompat.registerReceiver(
            context,
            screen,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        player.addListener(this)
        LyricsWidgetProvider.onWidgetsAdded = { refresh() }
        LyricsWidgetProvider.onLyricsChosen = ::reload
    }

    fun stop() {
        LyricsWidgetProvider.onWidgetsAdded = null
        LyricsWidgetProvider.onLyricsChosen = null
        player.removeListener(this)
        runCatching { context.unregisterReceiver(screen) }
        loadJob?.cancel()
        coverJob?.cancel()
        tickJob?.cancel()
        LyricsWidgetProvider.current?.let { LyricsWidgetProvider.show(context, it.copy(isPlaying = false)) }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_TRACKS_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY
            )
        ) refresh()
    }

    private fun refresh() {
        if (LyricsWidgetProvider.widgetIds(context).isEmpty()) {
            loadJob?.cancel()
            tickJob?.cancel()
            forget()
            songKey = null
            return
        }
        val item = player.currentMediaItem
        val key = item?.let {
            val metadata = player.mediaMetadata
            listOf(it.mediaId, metadata.title, metadata.artist, metadata.albumTitle).joinToString("|")
        }
        if (key != songKey) {
            loadJob?.cancel()
            forget()
            songKey = key
        }
        loadCover()
        // Nothing is looked up or paid for while the screen is off.
        if (item != null && power.isInteractive) load(item)
        draw()
    }

    // The listener picked or timed other lyrics, maybe for the song that is playing.
    private fun reload() {
        loadJob?.cancel()
        loadJob = null
        forget()
        refresh()
    }

    private fun forget() {
        lookedUp = false
        lyrics = null
        sourceLines = emptyList()
        translated = null
        translationSettled = false
        note = null
    }

    private fun loadCover() {
        val metadata = player.mediaMetadata
        val data = metadata.artworkData
        val uri = metadata.artworkUri
        val artist = metadata.artist?.toString()
        val album = metadata.albumTitle?.toString()
        val key = "$songKey|$uri|${data?.size}"
        if (key == coverKey) return
        coverKey = key
        cover = null
        coverJob?.cancel()
        if (player.currentMediaItem == null) return
        coverJob = scope.launch {
            cover = withContext(Dispatchers.Default) {
                val bitmap = data?.let { runCatching { decodeSampledBitmap(it, maxDimension = COVER_SIZE) }.getOrNull() }
                    ?: runCatching { resolveArtworkBitmap(context, uri, artist, album) }.getOrNull()
                bitmap?.scale(COVER_SIZE, COVER_SIZE)
            }
            draw()
        }
    }

    private fun load(item: MediaItem) {
        if (loadJob?.isActive == true || (lookedUp && translationSettled)) return
        loadJob = scope.launch {
            try {
                if (!lookedUp) {
                    // Skipping through songs shouldn't start a search for each one.
                    delay(SETTLE_MS)
                    // Null until the player has read the file; its next event comes back here.
                    val found = lookUp(item) ?: return@launch
                    lyrics = found.result
                    sourceLines = found.result?.syncedLyrics?.takeIf { it.isNotEmpty() }?.map { it.text }
                        ?: found.result?.plainLyrics?.lines().orEmpty()
                    lookedUp = true
                    draw()
                }
                translate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A lookup that fails leaves the song without lyrics rather than stopping the player.
                lookedUp = true
                translationSettled = true
                draw()
            }
        }
    }

    private class Found(val result: LyricsLookupResult?)

    // Same order as the player screen: hand-picked, then the file or the server, then LRCLIB.
    private suspend fun lookUp(item: MediaItem): Found? {
        val song = SongMetadataOverridesRepository.getInstance(context).applyTo(item.toSessionSong())
        if (song.source == MusicSource.Radio) return Found(null)
        val local = song.takeIf { it.source == MusicSource.Local }
        withContext(Dispatchers.IO) { lrcLib.chosenLyrics(song.artist, song.title, song.album) }
            ?.let { return Found(it.first) }

        val tracksRead = !player.currentTracks.isEmpty || player.playbackState == Player.STATE_IDLE
        val inTracks = extractLyrics(player.currentTracks)?.takeIf { it.isNotBlank() }
        suspend fun fromLrcFile(): LyricsLookupResult? {
            val file = local ?: return null
            val withPath = file.copy(filePath = filePathOf(file.contentUri))
            return localLrc.loadFor(withPath)?.let { LyricsLookupResult(syncedLyrics = it) }
        }
        suspend fun fromSongFile(): LyricsLookupResult? =
            (inTracks ?: local?.let { embedded.loadFor(it) }?.takeIf { it.isNotBlank() })?.let(::fromText)

        val lrcFirst = AppPreferencesRepository(context).preferences.first().localLrcPriority
        val onDevice = if (lrcFirst) fromLrcFile() ?: fromSongFile() else fromSongFile() ?: fromLrcFile()
        if (onDevice != null) return Found(onDevice)
        if (song.source == MusicSource.Subsonic || song.source == MusicSource.Jellyfin) {
            serverLyrics(song.id)?.let { return Found(fromText(it)) }
        }
        if (local != null && !tracksRead) return null
        val online = ServiceSettingsRepository(context).settings.first().isEnabled(ExternalService.LRCLIB)
        return Found(if (online) lrcLib.fetchLyrics(song.artist, song.title, song.album) else null)
    }

    private fun fromText(text: String): LyricsLookupResult {
        val timed = parseLrc(text)
        return if (timed.isNotEmpty()) LyricsLookupResult(syncedLyrics = timed) else LyricsLookupResult(plainLyrics = text)
    }

    private suspend fun filePathOf(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            @Suppress("DEPRECATION")
            val column = MediaStore.Audio.Media.DATA
            context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    private suspend fun translate() {
        if (translationSettled) return
        val wanted = sourceLines.any { it.isNotBlank() } &&
            AppPreferencesRepository(context).preferences.first().translateLyrics
        if (!wanted) {
            translationSettled = true
            return
        }
        val result = translator.cached(sourceLines) ?: run {
            // A new translation costs money, so it waits until the song is actually played.
            if (!player.playWhenReady) return
            note = R.string.lyrics_translating
            draw()
            translator.translate(sourceLines)
        }
        translationSettled = true
        translated = (result as? LyricsTranslation.Done)?.lines
        note = when (result) {
            LyricsTranslation.NoKey -> R.string.lyrics_translation_no_key
            LyricsTranslation.BadKey -> R.string.lyrics_translation_bad_key
            LyricsTranslation.NoBalance -> R.string.lyrics_translation_no_balance
            LyricsTranslation.Failed -> R.string.lyrics_translation_failed
            else -> null
        }
        draw()
    }

    private fun draw() {
        if (LyricsWidgetProvider.widgetIds(context).isEmpty()) return
        val metadata = player.mediaMetadata
        val item = player.currentMediaItem
        val synced = lyrics?.syncedLyrics?.takeIf { it.isNotEmpty() }
        val body = when {
            item == null -> LyricsBody.Message(R.string.lyrics_widget_idle)
            item.mediaId.startsWith("radio:") -> LyricsBody.Message(R.string.lyrics_widget_radio)
            !lookedUp -> LyricsBody.Message(R.string.lyrics_widget_searching)
            synced != null -> currentLine(synced)
            !lyrics?.plainLyrics.isNullOrBlank() -> LyricsBody.Full(
                sourceLines.mapIndexed { i, text -> text to translated?.getOrNull(i) }
                    .filter { it.first.isNotBlank() },
                note
            )
            else -> LyricsBody.Message(R.string.lyrics_widget_none)
        }
        LyricsWidgetProvider.show(
            context,
            LyricsWidgetState(
                title = item?.let { metadata.title?.toString() },
                artist = item?.let { metadata.artist?.toString() },
                isPlaying = player.isPlaying,
                art = cover,
                body = body
            )
        )
        schedule(synced)
    }

    private fun currentLine(synced: List<LyricLine>): LyricsBody.Line {
        val position = player.currentPosition
        val index = synced.indexOfLast { it.timestampMs <= position }
        return LyricsBody.Line(
            current = synced.getOrNull(index)?.text ?: "♪",
            translation = translated?.getOrNull(index),
            next = synced.getOrNull(index + 1)?.text,
            note = note
        )
    }

    // Sleeps until the next line, only while music plays and the screen is on.
    private fun schedule(synced: List<LyricLine>?) {
        tickJob?.cancel()
        if (synced == null || !player.isPlaying || !power.isInteractive) return
        val position = player.currentPosition
        val next = synced.firstOrNull { it.timestampMs > position } ?: return
        val wait = ((next.timestampMs - position) / player.playbackParameters.speed).toLong()
        tickJob = scope.launch {
            delay(wait.coerceIn(MIN_TICK_MS, MAX_TICK_MS))
            draw()
        }
    }

    private companion object {
        const val COVER_SIZE = 128
        const val SETTLE_MS = 800L
        const val MIN_TICK_MS = 50L
        // Checks in now and then in case the player drifts from the clock.
        const val MAX_TICK_MS = 5_000L
    }
}
