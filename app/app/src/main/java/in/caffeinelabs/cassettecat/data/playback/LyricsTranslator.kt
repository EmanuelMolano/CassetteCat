package `in`.caffeinelabs.cassettecat.data.playback

import android.content.Context
import `in`.caffeinelabs.cassettecat.data.streaming.CredentialStore
import `in`.caffeinelabs.cassettecat.data.streaming.sharedHttpClient
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

internal sealed interface LyricsTranslation {
    data object None : LyricsTranslation
    data object Working : LyricsTranslation
    data object NoKey : LyricsTranslation
    data object BadKey : LyricsTranslation
    data object NoBalance : LyricsTranslation
    data object Failed : LyricsTranslation
    // lines matches source one to one; null where there is nothing to add.
    data class Done(val source: List<String>, val lines: List<String?>) : LyricsTranslation
}

// Each song is sent to DeepSeek once; after that its translation is read from the phone.
internal class LyricsTranslator(context: Context) {
    private val credentials = CredentialStore(context)
    // Left out of Android's cloud backup.
    private val folder = File(context.noBackupFilesDir, "translations")
    private val serializer = ListSerializer(String.serializer().nullable)

    suspend fun cached(source: List<String>): LyricsTranslation? = withContext(Dispatchers.IO) {
        runCatching { Json.decodeFromString(serializer, file(source, language()).readText()) }
            .getOrNull()
            ?.takeIf { it.size == source.size }
            ?.let { result(source, it) }
    }

    suspend fun translate(source: List<String>): LyricsTranslation {
        val key = withContext(Dispatchers.IO) { credentials.getDeepSeekKey() } ?: return LyricsTranslation.NoKey
        val language = language()
        val file = file(source, language)
        // A request already paid for carries on if the lyrics are closed, and is joined rather than sent again.
        val job = pending.getOrPut(file.name) {
            scope.async(start = CoroutineStart.LAZY) { fetch(source, language, key, file) }
        }
        job.invokeOnCompletion { pending.remove(file.name, job) }
        return job.await()
    }

    private suspend fun fetch(source: List<String>, language: String, key: String, file: File): LyricsTranslation =
        try {
            val lines = DeepSeekClient(http, key).translate(source, language)
            runCatching {
                folder.mkdirs()
                file.writeText(Json.encodeToString(serializer, lines))
            }
            result(source, lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepSeekException) {
            when (e.code) {
                401 -> LyricsTranslation.BadKey
                402 -> LyricsTranslation.NoBalance
                else -> LyricsTranslation.Failed
            }
        } catch (e: Exception) {
            LyricsTranslation.Failed
        }

    private fun result(source: List<String>, lines: List<String?>): LyricsTranslation =
        if (lines.all { it == null }) LyricsTranslation.None else LyricsTranslation.Done(source, lines)

    // Such as "Spanish (Colombia)".
    private fun language() = Locale.getDefault().getDisplayName(Locale.ENGLISH)

    private fun file(source: List<String>, language: String): File {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest((language + "\n" + source.joinToString("\n")).toByteArray())
        return File(folder, bytes.joinToString("") { "%02x".format(it) })
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val pending = ConcurrentHashMap<String, Deferred<LyricsTranslation>>()
        // A whole song takes longer to answer than the app's other requests.
        val http by lazy {
            sharedHttpClient.newBuilder()
                .callTimeout(120, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()
        }
    }
}
