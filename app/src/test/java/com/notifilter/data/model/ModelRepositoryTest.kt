package com.notifilter.data.model

import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
class ModelRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val encoders = FakeEncoders()
    private lateinit var filesDir: File
    private lateinit var repository: LocalModelRepository

    @Before fun setUp() {
        filesDir = tmp.newFolder("files")
        val store = PreferenceDataStoreFactory.create(scope = scope) { File(filesDir, "s.preferences_pb") }
        repository = LocalModelRepository(filesDir, ::open, store, encoders)
    }

    @After fun tearDown() = scope.cancel()

    private fun open(uri: Uri): InputStream? = File(uri.path!!).takeIf { it.isFile }?.inputStream()

    private fun zip(name: String = "model.zip") = File(tmp.root, name)

    private fun import(file: File) = runBlocking { repository.importModel(Uri.fromFile(file)) }

    private fun status() = runBlocking { repository.status.first() }

    private fun installed() = status() as ModelStatus.Installed

    private fun assertRefused(error: ImportError, file: File) {
        assertEquals(ImportResult.Failed(error), import(file))
        assertFalse(File(filesDir, "model-staging").exists())
    }

    @Test fun `import installs the model and reports it`() {
        assertEquals(ModelStatus.None, status())
        val result = import(ModelZip.write(zip()))
        val info = ModelInfo("2026-12-14T10-00Z", "2026-12-14T10:00:00Z", 0.99, 0.9, 0.5, 0.15)
        assertEquals(ImportResult.Imported(info), result)
        assertEquals(ModelStatus.Installed(info, useModel = true, threshold = 0.15), status())
        assertEquals(1, encoders.created)
        assertEquals(1, encoders.closed)
        assertFalse(File(filesDir, "model-staging").exists())
    }

    @Test fun `use model and threshold are settings, the threshold is clamped and follows a new model`() = runBlocking {
        import(ModelZip.write(zip()))
        repository.setUseModel(false)
        repository.setThreshold(0.9)
        assertFalse(installed().useModel)
        assertEquals(0.30, installed().threshold, 0.0)
        repository.setThreshold(0.0)
        assertEquals(0.02, installed().threshold, 0.0)
        repository.setThreshold(null)
        assertEquals(0.15, installed().threshold, 0.0)

        repository.setThreshold(0.2)
        import(ModelZip.write(zip(), classifier = ModelZip.classifier(version = "v2", threshold = 0.05)))
        assertEquals("v2", installed().info.version)
        assertEquals(0.05, installed().threshold, 0.0)
        assertFalse(installed().useModel)
    }

    @Test fun `every import and delete is a new revision`() = runBlocking {
        val start = repository.state()
        assertNull(start.directory)
        import(ModelZip.write(zip()))
        val first = repository.state()
        assertEquals(File(filesDir, "model"), first.directory)
        assertTrue(first.revision > start.revision)
        assertTrue(repository.deleteModel())
        assertTrue(repository.state().revision > first.revision)
        assertNull(repository.state().directory)
        assertEquals(ModelStatus.None, status())
        assertFalse(File(filesDir, "model").exists())
    }

    @Test fun `a refused zip leaves the installed model alone`() {
        import(ModelZip.write(zip()))
        val bad = zip("bad.zip")
        assertRefused(ImportError.UNREADABLE, File(tmp.root, "missing.zip"))
        assertRefused(ImportError.UNREADABLE, bad.apply { writeText("this is not a zip") })
        assertRefused(ImportError.INCOMPLETE, ModelZip.write(bad, classifier = null))
        assertRefused(ImportError.INCOMPLETE, ModelZip.write(bad, encoder = null))
        assertRefused(ImportError.INCOMPLETE, ModelZip.write(bad, tokenizer = null))
        val otherIds = ModelZip.golden(-1f).replace("\"input_ids\":[0,", "\"input_ids\":[1,")
        assertRefused(ImportError.MISMATCH, ModelZip.write(bad, golden = otherIds))
        for (classifier in listOf(
            "{}",
            ModelZip.classifier(format = 2),
            ModelZip.classifier(dim = 64),
            ModelZip.classifier(textBuilder = "v2"),
            ModelZip.classifier(encoderInput = "text"),
        )) {
            assertRefused(ImportError.UNSUPPORTED, ModelZip.write(bad, classifier = classifier))
        }
        // Another text on the phone than on the laptop, and another embedding.
        assertRefused(ImportError.MISMATCH, ModelZip.write(bad, golden = ModelZip.golden(-1f, builtText = "other")))
        assertRefused(ImportError.MISMATCH, ModelZip.write(bad, golden = ModelZip.golden(1f)))
        encoders.failToCreate = UnsatisfiedLinkError("no onnxruntime")
        assertRefused(ImportError.ENCODER_FAILED, ModelZip.write(bad))

        assertEquals("2026-12-14T10-00Z", installed().info.version)
        assertTrue(File(filesDir, "model/encoder.onnx").isFile)
    }

    @Test fun `entries with other names are never written`() {
        val result = import(ModelZip.write(zip(), extra = mapOf("../escaped" to "x", "other.txt" to "y")))
        assertTrue(result is ImportResult.Imported)
        assertFalse(File(filesDir, "escaped").exists())
        assertEquals(
            setOf("classifier.json", "encoder.onnx", "golden.json", "tokenizer.json"),
            File(filesDir, "model").list()!!.toSet(),
        )
    }
}
