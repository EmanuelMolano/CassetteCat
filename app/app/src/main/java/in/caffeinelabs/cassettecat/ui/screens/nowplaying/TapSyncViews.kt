package `in`.caffeinelabs.cassettecat.ui.screens.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import `in`.caffeinelabs.cassettecat.R as AppR
import `in`.caffeinelabs.cassettecat.data.library.Song
import `in`.caffeinelabs.cassettecat.data.playback.LyricLine
import `in`.caffeinelabs.cassettecat.data.playback.activeLyricIndex
import `in`.caffeinelabs.cassettecat.data.playback.lrcText
import `in`.caffeinelabs.cassettecat.data.playback.tapMark
import `in`.caffeinelabs.cassettecat.data.playback.tapSyncLrc
import `in`.caffeinelabs.cassettecat.ui.components.AppDialog
import `in`.caffeinelabs.cassettecat.ui.playback.PlaybackViewModel
import `in`.caffeinelabs.cassettecat.ui.theme.IbmPlexMonoFontFamily
import `in`.caffeinelabs.cassettecat.ui.theme.SpaceGroteskFontFamily

private const val REWIND_MS = 5_000L

// Pausing just before the end keeps the next song from starting while verses are left.
private const val END_GUARD_MS = 700L

/** Plays [song] from [positionMs], whether or not it is still the current one. */
internal fun PlaybackViewModel.playSongFrom(song: Song, positionMs: Long) {
    if (playbackState.value.currentSong?.id != song.id) playFromQueue(song)
    seekTo(positionMs)
    if (!playbackState.value.playWhenReady) togglePlayPause()
}

private fun clockText(ms: Long): String =
    "%d:%02d".format(java.util.Locale.US, ms / 60_000, (ms / 1000) % 60)

// The same digits the saved LRC will have, without its brackets.
private fun markText(ms: Long): String = lrcText(listOf(LyricLine(ms, ""))).trim('[', ']')

/** Full screen where each verse of [lines] is timed with a tap while [song] plays. */
@Composable
internal fun TapSyncDialog(
    song: Song,
    lines: List<String>,
    playbackViewModel: PlaybackViewModel,
    onFinished: (String) -> Unit,
    onCancel: () -> Unit
) {
    var marks by remember { mutableStateOf(emptyList<Long>()) }
    var confirmLeave by remember { mutableStateOf(false) }
    val state by playbackViewModel.playbackState.collectAsStateWithLifecycle()
    val positionMs by playbackViewModel.positionMs.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    val sameSong = state.currentSong?.id == song.id
    val playing = sameSong && state.playWhenReady
    val durationMs = if (sameSong && state.durationMs > 0) state.durationMs else song.durationMs
    val atEnd = sameSong && durationMs > 0 && positionMs >= durationMs - END_GUARD_MS

    fun leave() {
        if (marks.isEmpty()) onCancel() else confirmLeave = true
    }

    fun finish() {
        playbackViewModel.pause()
        onFinished(tapSyncLrc(lines, marks))
    }

    fun mark(atMs: Long) {
        if (!playing || marks.size >= lines.size) return
        marks = marks + tapMark(atMs, marks.lastOrNull())
        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        if (marks.size == lines.size) finish()
    }

    LaunchedEffect(Unit) { playbackViewModel.playSongFrom(song, 0L) }
    LaunchedEffect(atEnd, playing) {
        if (atEnd && playing) playbackViewModel.pause()
    }
    LaunchedEffect(marks.size) {
        listState.animateScrollToItem((marks.size - 2).coerceAtLeast(0))
    }

    Dialog(
        onDismissRequest = ::leave,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(AppR.string.tap_sync_button),
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        stringResource(AppR.string.lrclib_track_artist, song.title, song.artist),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(onClick = ::leave) {
                    Text(stringResource(AppR.string.action_cancel), color = MaterialTheme.colorScheme.tertiary)
                }
            }

            Spacer(Modifier.height(10.dp))
            val progress = if (sameSong && durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val small = MaterialTheme.typography.labelSmall.copy(fontFamily = IbmPlexMonoFontFamily)
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(clockText(if (sameSong) positionMs else 0L), style = small, color = muted)
                Text(stringResource(AppR.string.tap_sync_progress, marks.size, lines.size), style = small, color = muted)
                Text(clockText(durationMs), style = small, color = muted)
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(lines) { index, line ->
                    if (index == marks.size) {
                        NextVerse(line)
                    } else {
                        val time = marks.getOrNull(index)
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                time?.let(::markText) ?: "--:--",
                                modifier = Modifier.width(72.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = IbmPlexMonoFontFamily),
                                color = if (time != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                line,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (!sameSong || atEnd) {
                Text(
                    stringResource(if (!sameSong) AppR.string.tap_sync_other_song else AppR.string.tap_sync_ended),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    TextButton(onClick = {
                        marks = emptyList()
                        playbackViewModel.playSongFrom(song, 0L)
                    }) {
                        Text(stringResource(AppR.string.tap_sync_restart), color = MaterialTheme.colorScheme.tertiary)
                    }
                    if (marks.isNotEmpty()) {
                        TextButton(onClick = ::finish) {
                            Text(stringResource(AppR.string.tap_sync_keep), color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }

            // The time is taken as the finger lands, not when it lifts.
            val interaction = remember { MutableInteractionSource() }
            var pressedAtMs by remember { mutableStateOf<Long?>(null) }
            LaunchedEffect(interaction) {
                interaction.interactions.collect {
                    if (it is PressInteraction.Press) pressedAtMs = playbackViewModel.exactPositionMs()
                    if (it is PressInteraction.Cancel) pressedAtMs = null
                }
            }
            Button(
                onClick = {
                    mark(pressedAtMs ?: playbackViewModel.exactPositionMs())
                    pressedAtMs = null
                },
                enabled = playing && !atEnd,
                interactionSource = interaction,
                modifier = Modifier.fillMaxWidth().height(96.dp),
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                )
            ) {
                Text(
                    stringResource(AppR.string.tap_sync_mark),
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(
                    stringResource(AppR.string.tap_sync_undo),
                    enabled = marks.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) { marks = marks.dropLast(1) }
                SmallButton(
                    stringResource(if (playing) AppR.string.tap_sync_pause else AppR.string.tap_sync_resume),
                    enabled = sameSong && !atEnd,
                    modifier = Modifier.weight(1f)
                ) { playbackViewModel.togglePlayPause() }
                SmallButton(
                    stringResource(AppR.string.tap_sync_back),
                    enabled = sameSong,
                    modifier = Modifier.weight(1f)
                ) {
                    val target = (playbackViewModel.exactPositionMs() - REWIND_MS).coerceAtLeast(0L)
                    // Verses marked after that point are heard, and marked, again.
                    marks = marks.filter { it < target }
                    playbackViewModel.playSongFrom(song, target)
                }
            }
        }
    }

    if (confirmLeave) {
        AppDialog(
            title = stringResource(AppR.string.tap_sync_leave_title),
            message = stringResource(AppR.string.tap_sync_leave_message),
            onDismiss = { confirmLeave = false },
            confirmLabel = stringResource(AppR.string.tap_sync_leave),
            onConfirm = onCancel,
            dismissLabel = stringResource(AppR.string.tap_sync_stay)
        )
    }
}

@Composable
private fun NextVerse(line: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(2.dp, MaterialTheme.colorScheme.tertiary, RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            stringResource(AppR.string.tap_sync_next),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.tertiary
        )
        Text(
            line,
            fontFamily = SpaceGroteskFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SmallButton(label: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
    ) {
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The timed [lines] with the one being sung highlighted, to check them against the music. */
@Composable
internal fun TapSyncPreview(
    lines: List<LyricLine>,
    playbackViewModel: PlaybackViewModel,
    modifier: Modifier = Modifier
) {
    val positionMs by playbackViewModel.positionMs.collectAsStateWithLifecycle()
    val active = activeLyricIndex(lines, positionMs)
    val listState = rememberLazyListState()
    LaunchedEffect(active) {
        listState.animateScrollToItem((active - 2).coerceAtLeast(0))
    }
    LazyColumn(
        state = listState,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(lines) { index, line ->
            val current = index == active
            Text(
                line.text,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                fontSize = if (current) 19.sp else 14.sp,
                color = if (current) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
