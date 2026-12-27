package `in`.caffeinelabs.cassettecat

import `in`.caffeinelabs.cassettecat.data.playback.DeepLClient
import `in`.caffeinelabs.cassettecat.data.playback.DeepLException
import `in`.caffeinelabs.cassettecat.data.playback.deeplTarget
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// A stand-in for DeepL, so no key or network is needed.
class DeepLTest {
    private val batches = mutableListOf<List<String>>()
    private val hosts = mutableListOf<String>()

    private fun deepl(detected: String = "EN", status: Int = 200) = DeepLClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val sent = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            val texts = Json.parseToJsonElement(sent).jsonObject.getValue("text").jsonArray.map { it.jsonPrimitive.content }
            batches += texts
            hosts += request.url.host
            val reply = buildJsonObject {
                putJsonArray("translations") {
                    texts.forEach {
                        addJsonObject {
                            put("detected_source_language", detected)
                            put("text", "es:$it")
                        }
                    }
                }
            }.toString()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("test")
                .body(reply.toResponseBody()).build()
        }.build(),
        "test-key:fx"
    )

    @Test
    fun everyLineIsTranslatedAndRepeatsAreSentOnce() = runBlocking {
        val result = deepl().translate(listOf("Hello my friend", "", "Chorus", "Hello my friend"), "ES-419")
        assertEquals(listOf("es:Hello my friend", null, "es:Chorus", "es:Hello my friend"), result)
        assertEquals(2, batches.sumOf { it.size })
        assertEquals("api-free.deepl.com", hosts.first())
    }

    @Test
    fun aSongAlreadyInYourLanguageStopsAfterAFewLines() = runBlocking {
        val result = deepl(detected = "ES").translate(List(20) { "Verso $it" }, "ES-419")
        assertEquals(List<String?>(20) { null }, result)
        assertEquals(listOf(5), batches.map { it.size })
    }

    @Test
    fun longSongsGoInBatches() = runBlocking {
        val result = deepl().translate(List(120) { "Line $it" }, "ES-419")
        assertEquals("es:Line 119", result.last())
        assertTrue(batches.all { it.size <= 50 })
        assertEquals(120, batches.sumOf { it.size })
    }

    @Test
    fun aSpentAllowanceIsReported() {
        val error = runCatching { runBlocking { deepl(status = 456).translate(listOf("Hello"), "ES") } }.exceptionOrNull()
        assertEquals(456, (error as DeepLException).code)
    }

    @Test
    fun theTargetFollowsThePhone() {
        assertEquals("ES-419", deeplTarget(Locale("es", "CO")))
        assertEquals("ES", deeplTarget(Locale("es", "ES")))
        assertEquals("EN-US", deeplTarget(Locale("en", "US")))
    }
}
