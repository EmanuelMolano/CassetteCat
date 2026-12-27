package `in`.caffeinelabs.cassettecat.data.backup

import android.content.Context
import `in`.caffeinelabs.cassettecat.data.playback.CachedLyrics
import `in`.caffeinelabs.cassettecat.data.streaming.sharedJson
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

// Leaves room under the restore limit for the rest of the backup.
private const val MAX_LYRICS_BYTES = 24L * 1024 * 1024
// Only names the app itself writes are accepted, so a backup file can't write anywhere else.
private val LYRICS_NAME = Regex("[0-9a-f]{32}")
private val TRANSLATION_NAME = Regex("[0-9a-f]{64}")
private val translationSerializer = ListSerializer(String.serializer().nullable)

internal data class LyricsInBackup(val lyrics: Map<String, CachedLyrics>, val translations: Map<String, List<String?>>)

/** The lyrics saved on the phone and their translations, each kept as one file per song. */
internal class LyricsBackup(private val lyricsDir: File, private val translationsDir: File) {
    constructor(context: Context) : this(File(context.filesDir, "lyrics"), File(context.noBackupFilesDir, "translations"))

    fun collect(maxBytes: Long = MAX_LYRICS_BYTES): LyricsInBackup {
        var left = maxBytes
        fun fits(file: File): Boolean {
            val size = file.length() + 100
            if (size > left) return false
            left -= size
            return true
        }
        // Translations go first, as they were paid for, then lyrics picked by hand, then the newest.
        val translations = translationsDir.listFiles().orEmpty()
            .filter { TRANSLATION_NAME.matches(it.name) }
            .sortedByDescending { it.lastModified() }
            .mapNotNull { file ->
                val lines = runCatching { sharedJson.decodeFromString(translationSerializer, file.readText()) }.getOrNull()
                if (lines == null || !fits(file)) null else file.name to lines
            }
            .toMap()
        val lyrics = lyricsDir.listFiles().orEmpty()
            .filter { it.extension == "json" && LYRICS_NAME.matches(it.nameWithoutExtension) }
            .mapNotNull { file -> read(file)?.takeIf { it.syncedLyrics != null || it.plainLyrics != null }?.let { file to it } }
            .sortedWith(
                compareBy<Pair<File, CachedLyrics>> { it.second.chosenFrom == null }.thenByDescending { it.first.lastModified() }
            )
            .filter { fits(it.first) }
            .associate { (file, saved) -> file.nameWithoutExtension to saved }
        return LyricsInBackup(lyrics, translations)
    }

    /** Adds what the backup holds. Songs that only this phone has are left as they are. */
    fun restore(lyrics: Map<String, CachedLyrics>, translations: Map<String, List<String?>>) {
        lyricsDir.mkdirs()
        lyrics.forEach { (name, saved) ->
            if (!LYRICS_NAME.matches(name)) return@forEach
            val file = File(lyricsDir, "$name.json")
            // Lyrics picked by hand here aren't replaced by ones that were only looked up.
            if (saved.chosenFrom == null && read(file)?.chosenFrom != null) return@forEach
            runCatching { file.writeText(sharedJson.encodeToString(CachedLyrics.serializer(), saved)) }
        }
        translationsDir.mkdirs()
        translations.forEach { (name, lines) ->
            if (!TRANSLATION_NAME.matches(name)) return@forEach
            runCatching { File(translationsDir, name).writeText(sharedJson.encodeToString(translationSerializer, lines)) }
        }
    }

    private fun read(file: File): CachedLyrics? =
        runCatching { sharedJson.decodeFromString(CachedLyrics.serializer(), file.readText()) }.getOrNull()
}
