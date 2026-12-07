package com.notifilter.data.remote

import com.notifilter.data.DatasetDao
import com.notifilter.data.log.AppLog
import com.notifilter.dataset.DatasetRow
import com.notifilter.dataset.LabelResolver
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.time.Clock
import javax.inject.Inject

/** Answer of the "Перевірити з'єднання" button. */
sealed interface ConnectionResult {
    /** `GET /health` said `ok`, and `GET /model` answered. */
    data class Ok(val serverVersion: String, val model: ModelStatus) : ConnectionResult

    /** URL or token is missing, or the URL cannot be parsed. Nothing was sent. */
    data object NotConfigured : ConnectionResult

    /** HTTP 401: wrong token. */
    data object Unauthorized : ConnectionResult

    /** Network error, timeout, other HTTP status or an answer that does not match the contract. */
    data object Failed : ConnectionResult
}

enum class WorkOutcome {
    /** Server off, or nothing to do for the current settings; no client was built. */
    SKIPPED,
    DONE,
    FAILED,
}

/**
 * The calls the UI and the workers make to the server: the connection check and the model status refresh
 * (spec 8.6, 9). The classifier has its own path ([com.notifilter.classify.RemoteClassifier]).
 */
class ServerRepository @Inject constructor(
    private val apiSource: ServerApiSource,
    private val settings: ServerSettingsSource,
    private val clock: Clock,
) {
    /**
     * `GET /health`, then `GET /model`, and stores the result in the settings status. Works while the server switch
     * is off (it is how the user verifies the server before switching on), but only when the user presses the button.
     */
    suspend fun checkConnection(): ConnectionResult {
        val api = apiSource.api(requireEnabled = false) ?: return ConnectionResult.NotConfigured
        val health = try {
            api.getHealth()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            settings.saveHealth(ok = false, version = null, now = clock.millis())
            return failure("Health check failed", e)
        }
        if (health.status != "ok") {
            settings.saveHealth(ok = false, version = null, now = clock.millis())
            return ConnectionResult.Failed
        }
        settings.saveHealth(ok = true, version = health.version, now = clock.millis())
        return try {
            val model = api.getModel()
            settings.saveModel(model, clock.millis())
            ConnectionResult.Ok(health.version, model)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure("Model status failed", e)
        }
    }

    /** `ModelStatusWorker` (spec 9): `GET /model` and store it. Only while the server is switched on. */
    suspend fun refreshModelStatus(): WorkOutcome {
        val api = apiSource.api(requireEnabled = true) ?: return WorkOutcome.SKIPPED
        return try {
            settings.saveModel(api.getModel(), clock.millis())
            WorkOutcome.DONE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("Model status refresh failed", e)
            WorkOutcome.FAILED
        }
    }

    private fun failure(what: String, e: Exception): ConnectionResult {
        AppLog.w(what, e)
        return if (e is HttpException && e.code() == 401) ConnectionResult.Unauthorized else ConnectionResult.Failed
    }
}

/**
 * `LabelSyncWorker` (spec 9): sends up to [BATCH] labeled rows to `POST /v1/labels` and marks them `synced`.
 * Only when the server is on and "Відправляти розмітку" is on. Sensitive and unsafe rows are never sent: the query
 * leaves them out, and they are filtered again here as a second guard.
 */
class LabelSync @Inject constructor(
    private val dao: DatasetDao,
    private val apiSource: ServerApiSource,
    private val settings: ServerSettingsSource,
) {
    /** Number of rows sent in the last successful call is in [sent]. */
    data class Result(val outcome: WorkOutcome, val sent: Int = 0)

    suspend fun run(): Result {
        val s = settings.current()
        if (!s.serverEnabled || !s.sendLabels) return Result(WorkOutcome.SKIPPED)
        val records = dao.getUnsynced(BATCH).filter { !it.sensitive && !it.unsafe }
        val pairs = records.mapNotNull { r -> LabelResolver.resolve(r)?.let { r to DatasetRow.from(r, it) } }
        if (pairs.isEmpty()) return Result(WorkOutcome.DONE)
        val api = apiSource.api(requireEnabled = true) ?: return Result(WorkOutcome.SKIPPED)
        return try {
            api.uploadLabels(LabelsRequest(pairs.map { it.second }))
            dao.markSynced(pairs.map { it.first.id })
            Result(WorkOutcome.DONE, pairs.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("Label upload failed", e)
            Result(WorkOutcome.FAILED)
        }
    }

    companion object {
        const val BATCH = LabelsRequest.MAX_ITEMS
    }
}
