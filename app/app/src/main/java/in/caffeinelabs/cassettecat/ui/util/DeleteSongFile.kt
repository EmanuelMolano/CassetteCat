package `in`.caffeinelabs.cassettecat.ui.util

import android.Manifest
import android.app.Activity
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import `in`.caffeinelabs.cassettecat.data.library.Song
import `in`.caffeinelabs.cassettecat.ui.components.AppDialog
import `in`.caffeinelabs.cassettecat.ui.components.PillStyle
import `in`.caffeinelabs.cassettecat.ui.playback.PlaybackViewModel
import java.io.File
import `in`.caffeinelabs.cassettecat.R as AppR

/** Asks before deleting a song's file, then takes the song out of the queue. */
@Composable
internal fun rememberDeleteFromDevice(playbackViewModel: PlaybackViewModel, onFinished: () -> Unit): (Song) -> Unit {
    var asking by remember { mutableStateOf<Song?>(null) }
    val delete = rememberSongDeleter(onDeleted = playbackViewModel::removeDeletedSong, onFinished = onFinished)
    asking?.let { song ->
        AppDialog(
            title = stringResource(AppR.string.library_delete_song_title, song.title),
            message = stringResource(AppR.string.library_delete_song_message),
            onDismiss = { asking = null },
            dismissLabel = stringResource(AppR.string.action_cancel),
            confirmLabel = stringResource(AppR.string.action_delete),
            confirmStyle = PillStyle.DESTRUCTIVE,
            onConfirm = {
                asking = null
                delete(song)
            }
        )
    }
    return { asking = it }
}

/** [onFinished] runs however it ends; [onDeleted] only once the file is really gone. */
@Composable
fun rememberSongDeleter(onDeleted: (String) -> Unit = {}, onFinished: () -> Unit): (Song) -> Unit {
    val resolver = LocalContext.current.contentResolver
    // Saved, as Android can kill the screen while its prompt is open.
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    val systemDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) pendingId?.let(onDeleted)
        pendingId = null
        onFinished()
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val uri = pendingUri
        if (granted && uri != null) {
            val unlisted = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
            // Android 10 can drop the song from its list and still leave the file.
            val file = pendingPath?.let(::File)
            file?.delete()
            if (file?.exists() == false || (file == null && unlisted)) pendingId?.let(onDeleted)
        }
        pendingId = null
        pendingUri = null
        pendingPath = null
        onFinished()
    }
    return { song ->
        pendingId = song.id
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val request = MediaStore.createDeleteRequest(resolver, listOf(song.contentUri))
            systemDelete.launch(IntentSenderRequest.Builder(request.intentSender).build())
        } else {
            pendingUri = song.contentUri
            pendingPath = song.filePath
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
}
