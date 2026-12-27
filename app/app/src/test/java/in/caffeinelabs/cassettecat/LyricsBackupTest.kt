package `in`.caffeinelabs.cassettecat

import `in`.caffeinelabs.cassettecat.data.backup.LyricsBackup
import `in`.caffeinelabs.cassettecat.data.playback.CachedLyrics
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LyricsBackupTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val lyricsName = "a".repeat(32)
    private val translationName = "b".repeat(64)

    private fun phone(name: String): Pair<LyricsBackup, File> {
        val root = folder.newFolder(name)
        return LyricsBackup(File(root, "lyrics"), File(root, "translations")) to root
    }

    @Test
    fun lyricsAndTranslationsReachAnotherPhone() {
        val (old, _) = phone("old")
        old.restore(mapOf(lyricsName to CachedLyrics(plainLyrics = "Hello")), mapOf(translationName to listOf("Hola", null)))
        val saved = old.collect()

        val (new, _) = phone("new")
        new.restore(saved.lyrics, saved.translations)

        assertEquals(saved, new.collect())
        assertEquals("Hello", new.collect().lyrics.getValue(lyricsName).plainLyrics)
        assertEquals(listOf("Hola", null), new.collect().translations.getValue(translationName))
    }

    @Test
    fun aBackupCannotWriteOutsideTheLyricsFolders() {
        val (backup, root) = phone("phone")
        backup.restore(mapOf("../stolen" to CachedLyrics(plainLyrics = "x")), mapOf("../stolen2" to listOf("x")))
        assertFalse(File(root, "stolen.json").exists())
        assertFalse(File(root, "stolen2").exists())
    }

    @Test
    fun lyricsPickedByHandAreKept() {
        val (backup, _) = phone("phone")
        backup.restore(mapOf(lyricsName to CachedLyrics(plainLyrics = "mine", chosenFrom = "me")), emptyMap())
        backup.restore(mapOf(lyricsName to CachedLyrics(plainLyrics = "looked up")), emptyMap())
        assertEquals("mine", backup.collect().lyrics.getValue(lyricsName).plainLyrics)
    }

    @Test
    fun translationsGoFirstWhenThereIsNotRoomForAll() {
        val (backup, _) = phone("phone")
        backup.restore(mapOf(lyricsName to CachedLyrics(plainLyrics = "x".repeat(500))), mapOf(translationName to listOf("Hola")))
        val saved = backup.collect(maxBytes = 300)
        assertTrue(saved.lyrics.isEmpty())
        assertEquals(1, saved.translations.size)
    }
}
