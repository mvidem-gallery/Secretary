package com.notifilter.data.remote

import com.notifilter.dataset.DatasetRow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import retrofit2.HttpException

/** DTOs and the Retrofit interface against the contract examples, over a fake OkHttp transport (no sockets). */
class ServerApiTest {
    private val parse = Json.Default

    /** Records the request and answers with [code] and [body]. */
    private class Transport(var code: Int = 200, var body: String = "{}") : Interceptor {
        var request: Request? = null
        var requestBody: String = ""

        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            request = req
            requestBody = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() } ?: ""
            return Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fake")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private fun api(transport: Transport, token: String = "tok"): ServerApi {
        val client = OkHttpClient.Builder().addInterceptor(BearerInterceptor(token)).addInterceptor(transport).build()
        return ServerClientFactory.create("https://example.test/v1/".toHttpUrl(), client)
    }

    @Test fun `health parses and carries the bearer token`() = runTest {
        val t = Transport(body = """{"status":"ok","version":"1.2.3"}""")
        val h = api(t, "abc").getHealth()
        assertEquals(HealthResponse("ok", "1.2.3"), h)
        assertEquals("GET", t.request!!.method)
        assertEquals("https://example.test/v1/health", t.request!!.url.toString())
        assertEquals("Bearer abc", t.request!!.header("Authorization"))
    }

    @Test fun `model with a trained model`() = runTest {
        val t = Transport(
            body = """{"trained":true,"model_version":"2026-12-06T03:00Z",
                "metrics":{"recall_important":0.98,"precision_noise":0.93},"threshold":0.15}""",
        )
        val m = api(t).getModel()
        assertEquals(ModelStatus(true, "2026-12-06T03:00Z", ModelMetrics(0.98, 0.93), 0.15), m)
        assertEquals("/v1/model", t.request!!.url.encodedPath)
    }

    @Test fun `model not trained has null version and metrics`() = runTest {
        val m = api(Transport(body = """{"trained":false,"model_version":null,"metrics":null,"threshold":0.15}""")).getModel()
        assertEquals(false, m.trained)
        assertNull(m.modelVersion)
        assertNull(m.metrics)
    }

    @Test fun `unknown server fields are ignored`() = runTest {
        val m = api(Transport(body = """{"trained":false,"model_version":null,"metrics":null,"threshold":0.2,"extra":1}""")).getModel()
        assertEquals(0.2, m.threshold, 0.0)
    }

    @Test fun `classify request uses the contract field names and nulls`() = runTest {
        val t = Transport(body = """{"model_version":"v1","results":[{"id":"a","p_important":0.12}]}""")
        val r = api(t).classify(
            ClassifyRequest(listOf(ClassifyItem("a", "com.shop", "Shop", null, "marketing", "Title", "Text"))),
        )
        assertEquals(ClassifyResponse("v1", listOf(ClassifyResult("a", 0.12))), r)
        assertEquals("POST", t.request!!.method)
        assertEquals("/v1/classify", t.request!!.url.encodedPath)
        val item = parse.parseToJsonElement(t.requestBody).jsonObject["items"]!!.jsonArray[0].jsonObject
        assertEquals(
            setOf("id", "app", "app_label", "category", "channel", "title", "text"),
            item.keys,
        )
        assertEquals(JsonNull, item["category"])
        assertEquals("marketing", item["channel"]!!.jsonPrimitive.content)
    }

    @Test fun `classify refuses 0 and more than 20 items`() {
        val item = ClassifyItem("a", "p", "P", null, null, "t", "x")
        assertThrows(IllegalArgumentException::class.java) { ClassifyRequest(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { ClassifyRequest(List(21) { item }) }
        ClassifyRequest(List(20) { item })
    }

    private val row = DatasetRow(
        id = "4f1c", app = "com.aliexpress.buyer", appLabel = "AliExpress", category = "promo", channel = "marketing",
        title = "AliExpress", text = "[ІМ'Я], знижки до [СУМА] тільки сьогодні", postedAt = 1765000000000,
        label = 0, labelSource = "manual", weight = 1.0, duplicates = 3, ruleDecision = "REMOVE",
    )

    @Test fun `labels request serializes rows exactly like the export`() = runTest {
        val t = Transport(body = """{"accepted":1,"duplicates":0}""")
        val r = api(t).uploadLabels(LabelsRequest(listOf(row)))
        assertEquals(LabelsResponse(1, 0), r)
        val sent = parse.parseToJsonElement(t.requestBody).jsonObject["items"]!!.jsonArray[0].jsonObject
        assertEquals(
            setOf(
                "id", "app", "app_label", "category", "channel", "title", "text", "posted_at", "label",
                "label_source", "weight", "duplicates", "rule_decision", "schema_version",
            ),
            sent.keys,
        )
        assertEquals("1", sent["schema_version"]!!.jsonPrimitive.content)
        assertEquals("1765000000000", sent["posted_at"]!!.jsonPrimitive.content)
        assertEquals(row, ServerJson.decodeFromString(DatasetRow.serializer(), sent.toString()))
    }

    @Test fun `labels request accepts 500 and refuses 501`() {
        LabelsRequest(List(500) { row })
        assertThrows(IllegalArgumentException::class.java) { LabelsRequest(List(501) { row }) }
    }

    @Test fun `train posts and parses the status`() = runTest {
        val t = Transport(body = """{"status":"already_running"}""")
        assertEquals(TrainResponse(TrainResponse.ALREADY_RUNNING), api(t).startTraining())
        assertEquals("POST", t.request!!.method)
        assertEquals("/v1/train", t.request!!.url.encodedPath)
    }

    @Test fun `error statuses become HttpException`() = runTest {
        for (code in listOf(401, 409, 422, 500)) {
            val e = assertThrows(HttpException::class.java) {
                kotlinx.coroutines.runBlocking {
                    api(Transport(code = code, body = """{"detail":"x"}""")).classify(
                        ClassifyRequest(listOf(ClassifyItem("a", "p", "P", null, null, "t", "x"))),
                    )
                }
            }
            assertEquals(code, e.code())
        }
    }

    @Test fun `base url normalization`() {
        fun base(s: String) = ServerClientFactory.baseUrl(s)?.toString()
        assertEquals("https://host:8000/v1/", base("https://host:8000"))
        assertEquals("https://host:8000/v1/", base(" https://host:8000/ "))
        assertEquals("https://host:8000/v1/", base("https://host:8000/v1"))
        assertEquals("http://192.168.0.5:8000/v1/", base("http://192.168.0.5:8000/"))
        assertEquals("https://host/api/v1/", base("host/api"))
        assertEquals("https://host/v1/", base("https://host/?a=b#c"))
        assertNull(base(""))
        assertNull(base("   "))
        assertNull(base("https://"))
        assertNull(base("ftp://host"))
    }
}
