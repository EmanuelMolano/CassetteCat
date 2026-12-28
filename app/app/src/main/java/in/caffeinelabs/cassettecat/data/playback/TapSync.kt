package `in`.caffeinelabs.cassettecat.data.playback

// People tap a little after hearing a verse start.
internal const val TAP_DELAY_MS = 200L

// A whole line in brackets is a section name or an LRC header, not something sung.
private val BRACKETED_LINE_REGEX = Regex("""\[[^\]]*]""")
private val STAMP_REGEX = Regex("""\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?]|<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")

/** The verses to mark, from text that may be plain, already timed, or a bit of both. */
internal fun tapSyncLines(text: String): List<String> {
    val sung = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !BRACKETED_LINE_REGEX.matches(it) }
    // Fully timed text is read as LRC, which puts repeated verses where they are sung.
    // With any untimed line that would drop it, so the times are only stripped.
    val lines = if (sung.all { parseLrc(it).isNotEmpty() }) parseLrc(text).map { it.text } else sung
    return lines.map { it.replace(STAMP_REGEX, "").trim() }.filter { it.isNotEmpty() }
}

/** The time to store for a tap made at [positionMs], never before the previous verse. */
internal fun tapMark(positionMs: Long, previousMs: Long?): Long =
    (positionMs - TAP_DELAY_MS).coerceAtLeast(previousMs ?: 0L)

/** LRC for the verses marked so far; unmarked verses have no time to write. */
internal fun tapSyncLrc(lines: List<String>, marks: List<Long>): String =
    lrcText(lines.zip(marks) { line, time -> LyricLine(time, line) })

/** The verse being sung at [positionMs], or -1 before the first one. */
internal fun activeLyricIndex(lines: List<LyricLine>, positionMs: Long): Int =
    lines.indexOfLast { it.timestampMs <= positionMs }
