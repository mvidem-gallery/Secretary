package com.notifilter.classify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TextBuilderTest {

    /** Unit tests run in `app/`; the fixture is shared with pytest. */
    private val fixture = File("../server/tests/fixtures/build_text_cases.json")

    private fun JsonObject.string(name: String) = this[name]?.jsonPrimitive?.contentOrNull

    @Test fun `build matches the Python build_text byte for byte`() {
        val cases = Json.parseToJsonElement(fixture.readText(Charsets.UTF_8)).jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 10)
        for (case in cases) {
            val item = case.getValue("item").jsonObject
            val built = TextBuilder.build(
                app = item.string("app")!!,
                appLabel = item.string("app_label"),
                category = item.string("category"),
                channel = item.string("channel"),
                title = item.string("title"),
                text = item.string("text"),
            )
            assertArrayEquals(
                case.string("name"),
                case.string("expected")!!.toByteArray(Charsets.UTF_8),
                built.toByteArray(Charsets.UTF_8),
            )
        }
    }
}
