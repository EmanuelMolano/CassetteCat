package `in`.caffeinelabs.cassettecat

import `in`.caffeinelabs.cassettecat.data.playback.DeepSeekClient
import `in`.caffeinelabs.cassettecat.data.playback.DeepSeekException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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
    private val sent = mutableListOf<List<String>>()
    private var authorization: String? = null

    private fun deepSeek(status: Int = 200, answer: (String) -> String? = { "es:$it" }) = DeepSeekClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            authorization = request.header("Authorization")
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val messages = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray
            val song = Json.parseToJsonElement(messages[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
            sent += song.values.map { it.jsonPrimitive.content }
            val content = buildJsonObject {
                song.forEach { (number, line) -> answer(line.jsonPrimitive.content)?.let { put(number, it) } }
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
        val result = deepSeek().translate(listOf("Hello my friend", "", "Chorus", "Hello my friend"), "Spanish (Colombia)")
        assertEquals(listOf("es:Hello my friend", null, "es:Chorus", "es:Hello my friend"), result)
        assertEquals(listOf(listOf("Hello my friend", "Chorus")), sent)
        assertEquals("Bearer test-key", authorization)
    }

    @Test
    fun linesAlreadyInYourLanguageGetNothingUnderThem() = runBlocking {
        val result = deepSeek(answer = { "" }).translate(listOf("Hola", "Adiós"), "Spanish (Colombia)")
        assertEquals(listOf<String?>(null, null), result)
    }

    @Test
    fun anAnswerThatSkipsALineIsNotKept() {
        val result = runCatching {
            runBlocking { deepSeek(answer = { if (it == "Two") null else "x" }).translate(listOf("One", "Two"), "Spanish") }
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun anEmptyBalanceIsReported() {
        val error = runCatching { runBlocking { deepSeek(status = 402).translate(listOf("Hello"), "Spanish") } }.exceptionOrNull()
        assertEquals(402, (error as DeepSeekException).code)
    }
}
