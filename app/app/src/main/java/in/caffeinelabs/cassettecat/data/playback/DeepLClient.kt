package `in`.caffeinelabs.cassettecat.data.playback

import `in`.caffeinelabs.cassettecat.data.streaming.await
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class DeepLException(val code: Int) : IOException("DeepL error $code")

internal fun deeplTarget(locale: Locale): String = when (val language = locale.language) {
    "", "es" -> if (locale.country == "ES") "ES" else "ES-419"
    "en" -> if (locale.country == "GB") "EN-GB" else "EN-US"
    "pt" -> if (locale.country == "PT") "PT-PT" else "PT-BR"
    "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "ZH-HANT" else "ZH-HANS"
    "iw" -> "HE"
    "in" -> "ID"
    else -> language.uppercase(Locale.ROOT)
}

// Translates lyric lines with the listener's own DeepL key.
internal class DeepLClient(private val http: OkHttpClient, private val key: String) {
    private class Line(val text: String, val from: String)

    /** One entry per source line, null where there is nothing to add. */
    suspend fun translate(source: List<String>, target: String): List<String?> {
        val distinct = source.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) return List(source.size) { null }
        // The whole song goes as context, which DeepL does not bill, so each line is read in its setting.
        val context = source.joinToString("\n")
        val language = target.substringBefore('-')
        val done = HashMap<String, Line>()
        suspend fun add(lines: List<String>) {
            lines.chunked(BATCH).forEach { batch ->
                batch.zip(request(batch, target, context)).forEach { (line, result) -> done[line] = result }
            }
        }
        // A few long lines first, so a song already in your language costs next to nothing.
        val sample = distinct.sortedByDescending { it.length }.take(SAMPLE)
        add(sample)
        if (sample.all { done[it]?.from.equals(language, ignoreCase = true) }) return List(source.size) { null }
        add(distinct - sample.toSet())
        return source.map { line ->
            done[line]
                ?.takeUnless { it.from.equals(language, ignoreCase = true) || it.text.equals(line, ignoreCase = true) }
                ?.text
        }
    }

    private suspend fun request(texts: List<String>, target: String, context: String): List<Line> {
        // Free keys end in ":fx" and have their own address; try the other one if a key is refused.
        val hosts = listOf("api-free.deepl.com", "api.deepl.com")
            .let { if (key.endsWith(":fx")) it else it.reversed() }
        var (code, body) = post(hosts[0], texts, target, context)
        if (code == 403) post(hosts[1], texts, target, context).let { code = it.first; body = it.second }
        // Latin American Spanish is not offered everywhere.
        if (code == 400 && target == "ES-419") return request(texts, "ES", context)
        if (code != 200) throw DeepLException(code)
        val translations = Json.parseToJsonElement(body).jsonObject.getValue("translations").jsonArray
        if (translations.size != texts.size) throw IOException("DeepL sent ${translations.size} of ${texts.size} lines")
        return translations.map {
            val item = it.jsonObject
            Line(
                item.getValue("text").jsonPrimitive.content,
                item.getValue("detected_source_language").jsonPrimitive.content
            )
        }
    }

    private suspend fun post(host: String, texts: List<String>, target: String, context: String): Pair<Int, String> {
        val json = buildJsonObject {
            putJsonArray("text") { texts.forEach { add(it) } }
            put("target_lang", target)
            put("context", context)
        }.toString()
        val request = Request.Builder()
            .url("https://$host/v2/translate")
            .header("Authorization", "DeepL-Auth-Key $key")
            .post(json.toRequestBody("application/json".toMediaType()))
            .build()
        return http.newCall(request).await().use { response ->
            withContext(Dispatchers.IO) { response.code to response.body.string() }
        }
    }

    private companion object {
        const val BATCH = 50
        const val SAMPLE = 5
    }
}
