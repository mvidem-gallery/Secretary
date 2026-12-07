package com.notifilter.data.remote

import com.notifilter.dataset.DatasetRow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

// DTOs of `.agents/contracts/openapi.yaml` (spec 10.3). Field names and nullability follow the contract exactly;
// the dataset row is [DatasetRow] (spec 10.2), shared with the JSONL export.

@Serializable
data class HealthResponse(val status: String, val version: String)

@Serializable
data class ModelMetrics(
    @SerialName("recall_important") val recallImportant: Double,
    @SerialName("precision_noise") val precisionNoise: Double,
)

@Serializable
data class ModelStatus(
    val trained: Boolean,
    @SerialName("model_version") val modelVersion: String?,
    val metrics: ModelMetrics?,
    val threshold: Double,
)

@Serializable
data class ClassifyItem(
    val id: String,
    val app: String,
    @SerialName("app_label") val appLabel: String,
    val category: String?,
    val channel: String?,
    val title: String,
    val text: String,
)

@Serializable
data class ClassifyRequest(val items: List<ClassifyItem>) {
    init {
        require(items.size in 1..MAX_ITEMS) { "classify takes 1..$MAX_ITEMS items" }
    }

    companion object {
        const val MAX_ITEMS = 20
    }
}

@Serializable
data class ClassifyResult(
    val id: String,
    @SerialName("p_important") val pImportant: Double,
)

@Serializable
data class ClassifyResponse(
    @SerialName("model_version") val modelVersion: String,
    val results: List<ClassifyResult>,
)

@Serializable
data class LabelsRequest(val items: List<DatasetRow>) {
    init {
        require(items.size <= MAX_ITEMS) { "labels takes at most $MAX_ITEMS items" }
    }

    companion object {
        const val MAX_ITEMS = 500
    }
}

@Serializable
data class LabelsResponse(val accepted: Int, val duplicates: Int)

@Serializable
data class TrainResponse(val status: String) {
    companion object {
        const val STARTED = "started"
        const val ALREADY_RUNNING = "already_running"
    }
}

/**
 * Retrofit interface for the server (base URL ends with `/v1/`, so the paths are relative). Every request carries
 * `Authorization: Bearer <token>`, added by [ServerClientFactory]. Any non-2xx answer throws `HttpException`
 * (401 wrong token, 409 on classify = model not trained, 422 invalid data); callers treat every failure as "no server".
 */
interface ServerApi {
    @GET("health")
    suspend fun getHealth(): HealthResponse

    @GET("model")
    suspend fun getModel(): ModelStatus

    @POST("classify")
    suspend fun classify(@Body request: ClassifyRequest): ClassifyResponse

    @POST("labels")
    suspend fun uploadLabels(@Body request: LabelsRequest): LabelsResponse

    @POST("train")
    suspend fun startTraining(): TrainResponse
}
