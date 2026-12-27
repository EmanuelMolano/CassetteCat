package `in`.caffeinelabs.cassettecat

import `in`.caffeinelabs.cassettecat.data.playback.DeepSeekClient
import `in`.caffeinelabs.cassettecat.data.playback.DeepSeekException
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// A stand-in for DeepSeek, so no key or network is needed.
class DeepSeekTest {
    private val spanish = Locale.forLanguageTag("es-CO")
    private val sent = mutableListOf<List<String>>()
    private var authorization: String? = null

    // For each line, the language DeepSeek says it is in and the translation it gives.
    private fun deepSeek(status: Int = 200, answer: (String) -> Pair<String, String>? = { "en" to "es:$it" }) = DeepSeekClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            authorization = request.header("Authorization")
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val messages = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray
            val song = Json.parseToJsonElement(messages[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
            sent += song.values.map { it.jsonPrimitive.content }
            val content = buildJsonObject {
                song.forEach { (number, line) ->
                    answer(line.jsonPrimitive.content)?.let { (from, text) ->
                        putJsonArray(number) {
                            add(from)
                            add(text)
                        }
                    }
                }
            }.toString()
            val reply = buildJsonObject {
                putJsonArray("choices") {
                    addJsonObject {
                        put("finish_reason", "stop")
                        putJsonObject("message") { put("content", content) }
                    }
                }
            }.toString()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
                .body(reply.toResponseBody()).build()
        }.build(),
        "test-key"
    )

    @Test
    fun everyLineIsTranslatedAndRepeatsAreSentOnce() = runBlocking {
        val result = deepSeek().translate(listOf("Hello my friend", "", "Chorus", "Hello my friend"), spanish)
        assertEquals(listOf("es:Hello my friend", null, "es:Chorus", "es:Hello my friend"), result)
        assertEquals(listOf(listOf("Hello my friend", "Chorus")), sent)
        assertEquals("Bearer test-key", authorization)
    }

    @Test
    fun aSpanishSongGetsNothingUnderItEvenIfItComesBackReworded() = runBlocking {
        val result = deepSeek(answer = { "es" to "Otra forma de decirlo" }).translate(listOf("Hola", "Ya no"), spanish)
        assertEquals(listOf<String?>(null, null), result)
    }

    @Test
    fun theSameWordsAreNotShownTwice() = runBlocking {
        val result = deepSeek(answer = { "en" to "¿Qué más, mi amor?" }).translate(listOf("que mas mi amor"), spanish)
        assertEquals(listOf<String?>(null), result)
    }

    @Test
    fun anAnswerThatSkipsALineIsNotKept() {
        val result = runCatching {
            runBlocking { deepSeek(answer = { if (it == "Two") null else "en" to "x" }).translate(listOf("One", "Two"), spanish) }
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun anEmptyBalanceIsReported() {
        val error = runCatching { runBlocking { deepSeek(status = 402).translate(listOf("Hello"), spanish) } }.exceptionOrNull()
        assertEquals(402, (error as DeepSeekException).code)
    }
}
