package com.notifilter.classify

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Robolectric for `android.util.JsonReader`. The ids come from the Python `tokenizers` library
 * (`server/scripts/tokenizer_cases.py`).
 */
@RunWith(RobolectricTestRunner::class)
class XlmRobertaTokenizerTest {

    @Serializable
    private data class Case(val text: String, val ids: List<Long>)

    @Test fun `gives the ids of the tokenizers library`() {
        val fixtures = File("../server/tests/fixtures/tokenizer")
        check(File(fixtures, "tokenizer.json"), File(fixtures, "cases.json"))
    }

    /** The tokenizer of e5-small is too big for git, so this runs only on a PC that has downloaded it. */
    @Test fun `gives the ids of the e5-small tokenizer`() {
        val assets = File("../server/assets/e5-small")
        val tokenizer = File(assets, "tokenizer.json")
        val cases = File(assets, "tokenizer_cases.json")
        assumeTrue(tokenizer.isFile && cases.isFile)
        check(tokenizer, cases)
    }

    private fun check(tokenizerFile: File, casesFile: File) {
        val tokenizer = XlmRobertaTokenizer.load(tokenizerFile)
        for (case in Json.decodeFromString<List<Case>>(casesFile.readText())) {
            assertArrayEquals(case.text, case.ids.toLongArray(), tokenizer.encode(case.text))
        }
    }
}
