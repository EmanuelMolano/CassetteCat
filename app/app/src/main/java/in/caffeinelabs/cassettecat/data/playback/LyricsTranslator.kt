package `in`.caffeinelabs.cassettecat.data.playback

import android.content.Context
import `in`.caffeinelabs.cassettecat.data.streaming.CredentialStore
import `in`.caffeinelabs.cassettecat.data.streaming.sharedHttpClient
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    data object QuotaUsed : LyricsTranslation
    data object Failed : LyricsTranslation
    // lines matches source one to one; null where there is nothing to add.
    data class Done(val source: List<String>, val lines: List<String?>) : LyricsTranslation
}

// Each song is sent to DeepL once; after that its translation is read from the phone.
internal class LyricsTranslator(context: Context) {
    private val credentials = CredentialStore(context)
    // Left out of Android's cloud backup.
    private val folder = File(context.noBackupFilesDir, "translations")
    private val serializer = ListSerializer(String.serializer().nullable)

    suspend fun cached(source: List<String>): LyricsTranslation? = withContext(Dispatchers.IO) {
        runCatching { Json.decodeFromString(serializer, file(source, target()).readText()) }
            .getOrNull()
            ?.takeIf { it.size == source.size }
            ?.let { result(source, it) }
    }

    suspend fun translate(source: List<String>): LyricsTranslation = withContext(Dispatchers.IO) {
        val key = credentials.getDeepLKey() ?: return@withContext LyricsTranslation.NoKey
        val target = target()
        try {
            val lines = DeepLClient(sharedHttpClient, key).translate(source, target)
            runCatching {
                folder.mkdirs()
                file(source, target).writeText(Json.encodeToString(serializer, lines))
            }
            result(source, lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeepLException) {
            when (e.code) {
                403 -> LyricsTranslation.BadKey
                456 -> LyricsTranslation.QuotaUsed
                else -> LyricsTranslation.Failed
            }
        } catch (e: Exception) {
            LyricsTranslation.Failed
        }
    }

    private fun result(source: List<String>, lines: List<String?>): LyricsTranslation =
        if (lines.all { it == null }) LyricsTranslation.None else LyricsTranslation.Done(source, lines)

    private fun target() = deeplTarget(Locale.getDefault())

    private fun file(source: List<String>, target: String): File {
        val bytes = MessageDigest.getInstance("SHA-256").digest((target + "\n" + source.joinToString("\n")).toByteArray())
        return File(folder, bytes.joinToString("") { "%02x".format(it) })
    }
}
