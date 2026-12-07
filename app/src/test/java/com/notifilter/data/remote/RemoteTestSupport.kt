package com.notifilter.data.remote

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.notifilter.data.log.LogSink
import kotlinx.coroutines.test.TestScope
import java.io.File
import javax.crypto.KeyGenerator

/** A fake server API: each call runs a replaceable lambda and is recorded. */
class FakeServerApi : ServerApi {
    var health: suspend () -> HealthResponse = { HealthResponse("ok", "1.0.0") }
    var model: suspend () -> ModelStatus = { trainedModel }
    var classify: suspend (ClassifyRequest) -> ClassifyResponse =
        { r -> ClassifyResponse("v1", r.items.map { ClassifyResult(it.id, 0.5) }) }
    var upload: suspend (LabelsRequest) -> LabelsResponse = { LabelsResponse(it.items.size, 0) }

    val classifyCalls = mutableListOf<ClassifyRequest>()
    val uploadCalls = mutableListOf<LabelsRequest>()
    var healthCalls = 0
    var modelCalls = 0

    override suspend fun getHealth(): HealthResponse { healthCalls++; return health() }
    override suspend fun getModel(): ModelStatus { modelCalls++; return model() }
    override suspend fun classify(request: ClassifyRequest): ClassifyResponse {
        classifyCalls += request
        return classify.invoke(request)
    }
    override suspend fun uploadLabels(request: LabelsRequest): LabelsResponse {
        uploadCalls += request
        return upload(request)
    }
    override suspend fun startTraining(): TrainResponse = TrainResponse(TrainResponse.STARTED)

    companion object {
        val trainedModel = ModelStatus(true, "2026-12-06T03:00Z", ModelMetrics(0.98, 0.93), 0.15)
    }
}

/** Hands out [api] and counts how many times a client was requested. */
class FakeApiSource(var api: ServerApi?) : ServerApiSource {
    var requests = 0
    override suspend fun api(requireEnabled: Boolean): ServerApi? {
        requests++
        return api
    }
}

fun testCipher(): SecretCipher {
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    return AesGcmCipher { key }
}

fun TestScope.testStore(folder: File, name: String = "settings"): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder, "$name.preferences_pb") }

fun TestScope.testSettings(
    folder: File,
    fakeAllowed: Boolean = true,
    cipher: SecretCipher = testCipher(),
    store: DataStore<Preferences> = testStore(folder),
) = ServerSettingsRepository(store, cipher, fakeAllowed)

/** Makes the server usable: URL, token, a verified connection and a trained model, then switches it on. */
suspend fun ServerSettingsSource.enableServer() {
    setServerUrl("https://example.test")
    setToken("secret-token")
    saveHealth(true, "1.0.0", 1L)
    saveModel(FakeServerApi.trainedModel, 1L)
    check(setServerEnabled(true))
}

class ListLogSink : LogSink {
    val lines = mutableListOf<Pair<Int, String>>()
    override fun log(priority: Int, tag: String, message: String) {
        lines += priority to message
    }
}
