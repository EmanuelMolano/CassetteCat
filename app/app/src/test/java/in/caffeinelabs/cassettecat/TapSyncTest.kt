package `in`.caffeinelabs.cassettecat

import `in`.caffeinelabs.cassettecat.data.playback.LyricLine
import `in`.caffeinelabs.cassettecat.data.playback.activeLyricIndex
import `in`.caffeinelabs.cassettecat.data.playback.parseLrc
import `in`.caffeinelabs.cassettecat.data.playback.tapMark
import `in`.caffeinelabs.cassettecat.data.playback.tapSyncLines
import `in`.caffeinelabs.cassettecat.data.playback.tapSyncLrc
import org.junit.Assert.assertEquals
import org.junit.Test

class TapSyncTest {
    @Test
    fun plainTextSkipsBlankLinesAndSectionNames() {
        assertEquals(
            listOf("First verse", "Second verse (again)"),
            tapSyncLines("[Verse 1]\n  First verse \n\n[Chorus]\nSecond verse (again)\n")
        )
    }

    @Test
    fun timedTextLosesItsTimes() {
        assertEquals(
            listOf("First verse", "Second verse"),
            tapSyncLines("[ar:Someone]\n[00:12.30]First <00:13.00>verse\n[00:16.80]Second verse")
        )
    }

    @Test
    fun partlyTimedTextKeepsEveryLine() {
        assertEquals(listOf("First", "Second"), tapSyncLines("[00:12.30]First\nSecond"))
    }

    @Test
    fun repeatedVerseIsMarkedEachTimeItIsSung() {
        assertEquals(
            listOf("Chorus", "Verse", "Chorus"),
            tapSyncLines("[00:10.00][00:30.00]Chorus\n[00:20.00]Verse")
        )
    }

    @Test
    fun marksAllowForReactionTimeAndNeverGoBack() {
        assertEquals(11_800L, tapMark(12_000L, null))
        assertEquals(0L, tapMark(100L, null))
        assertEquals(12_000L, tapMark(12_050L, 12_000L))
    }

    @Test
    fun marksBecomeLrcThatReadsBack() {
        val lrc = tapSyncLrc(listOf("First", "Second", "Third"), listOf(12_300L, 76_800L))
        assertEquals("[00:12.30]First\n[01:16.80]Second", lrc)
        assertEquals(listOf(LyricLine(12_300L, "First"), LyricLine(76_800L, "Second")), parseLrc(lrc))
    }

    @Test
    fun activeVerseFollowsThePosition() {
        val lines = listOf(LyricLine(1_000L, "First"), LyricLine(5_000L, "Second"))
        assertEquals(-1, activeLyricIndex(lines, 500L))
        assertEquals(0, activeLyricIndex(lines, 4_999L))
        assertEquals(1, activeLyricIndex(lines, 9_000L))
    }
}
