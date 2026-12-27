package `in`.caffeinelabs.cassettecat.data.playback

import com.google.android.gms.tasks.Task
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

internal sealed interface LyricsTranslation {
    data object None : LyricsTranslation
    data object Working : LyricsTranslation
    data object Failed : LyricsTranslation
    // lines matches source one to one; null where there is nothing to add.
    data class Done(val source: List<String>, val lines: List<String?>) : LyricsTranslation
}

// Translates on the phone. Only the language models are downloaded, once each, from Google.
internal object LyricsTranslator {
    suspend fun translate(source: List<String>): LyricsTranslation = try {
        val identifier = LanguageIdentification.getClient()
        val tag = try {
            identifier.identifyLanguage(source.joinToString("\n")).await()
        } finally {
            identifier.close()
        }
        // Romanized lyrics (such as ja-Latn) would translate as nonsense.
        val from = if (tag == "und" || tag.endsWith("-Latn")) null else TranslateLanguage.fromLanguageTag(tag)
        val to = TranslateLanguage.fromLanguageTag(Locale.getDefault().language) ?: TranslateLanguage.SPANISH
        if (from == null || from == to) LyricsTranslation.None else translate(source, from, to)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LyricsTranslation.Failed
    }

    private suspend fun translate(source: List<String>, from: String, to: String): LyricsTranslation {
        val options = TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()
        val translator = Translation.getClient(options)
        return try {
            translator.downloadModelIfNeeded().await()
            // Choruses repeat, so each distinct line is translated once.
            val cache = HashMap<String, String>()
            val lines = source.map { line ->
                if (line.isBlank()) {
                    null
                } else {
                    cache.getOrPut(line) { translator.translate(line).await() }
                        .takeUnless { it.equals(line, ignoreCase = true) }
                }
            }
            LyricsTranslation.Done(source, lines)
        } finally {
            translator.close()
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
        addOnCanceledListener { continuation.cancel() }
    }
}
