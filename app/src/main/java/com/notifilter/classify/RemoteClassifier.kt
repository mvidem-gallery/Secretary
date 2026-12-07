package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.anonymize.LayeredAnonymizer
import com.notifilter.anonymize.SensitiveApps
import com.notifilter.data.log.AppLog
import com.notifilter.data.remote.ClassifyItem
import com.notifilter.data.remote.ClassifyRequest
import com.notifilter.data.remote.ServerApiSource
import com.notifilter.data.remote.ServerSettingsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID
import javax.inject.Inject
import kotlin.math.roundToInt

/** Turns a model probability into a decision (spec 5.4): `p_important <= 1 - removeThreshold` removes. */
object ModelDecision {
    fun from(pImportant: Double, removeThreshold: Double): Decision {
        val remove = pImportant <= 1.0 - removeThreshold
        val percent = ((if (remove) 1.0 - pImportant else pImportant) * 100).roundToInt()
        return Decision(
            action = if (remove) Action.REMOVE else Action.KEEP,
            pImportant = pImportant.toFloat(),
            reason = if (remove) "Модель: $percent% шум" else "Модель: $percent% важливо",
            source = DecisionSource.MODEL,
            confident = true,
        )
    }

    fun fallback(reason: String = "Сервер недоступний, лишаємо") =
        Decision(Action.KEEP, null, reason, DecisionSource.FALLBACK, false)
}

/**
 * `POST /v1/classify` with an 800 ms limit (spec 5.4). Any error, timeout, missing network, odd answer, or an
 * unconfigured or switched-off server gives KEEP / FALLBACK. Notifications that are sensitive or failed the
 * anonymization check are never sent.
 */
class RemoteClassifier @Inject constructor(
    private val apiSource: ServerApiSource,
    private val settings: ServerSettingsSource,
    private val sensitiveApps: SensitiveApps,
) : Classifier {

    override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision {
        if (anon.unsafe || sensitiveApps.isSensitive(input.packageName)) {
            return ModelDecision.fallback("Чутливе сповіщення не надсилається на сервер")
        }
        return try {
            val api = apiSource.api(requireEnabled = true) ?: return ModelDecision.fallback()
            val threshold = settings.current().removeThreshold
            val id = UUID.randomUUID().toString()
            val item = ClassifyItem(
                id = id,
                app = input.packageName,
                appLabel = input.appLabel,
                category = input.category?.lowercase(),
                channel = LayeredAnonymizer.safeChannel(input.channelId),
                title = anon.title,
                text = anon.text,
            )
            val response = withTimeout(TIMEOUT_MS) { api.classify(ClassifyRequest(listOf(item))) }
            val p = response.results.firstOrNull { it.id == id }?.pImportant
            if (p == null || p.isNaN() || p < 0.0 || p > 1.0) {
                AppLog.w("Classify answer has no usable result for the item")
                ModelDecision.fallback()
            } else {
                ModelDecision.from(p, threshold)
            }
        } catch (e: CancellationException) {
            // A withTimeout expiry is a TimeoutCancellationException (a CancellationException): that is a
            // fallback, whereas a real cancellation of the caller must propagate.
            if (e is kotlinx.coroutines.TimeoutCancellationException) {
                AppLog.w("Classify timed out")
                ModelDecision.fallback()
            } else {
                throw e
            }
        } catch (e: Exception) {
            AppLog.w("Classify failed", e)
            ModelDecision.fallback()
        }
    }

    companion object {
        const val TIMEOUT_MS = 800L
    }
}

/**
 * Stand-in for the server in the debug "model active" mode (spec 5.4). Deterministic: the same text always gets
 * the same p(important), spread over 0..1 by a hash, so the UI can be checked without a server.
 * Lives in `main` behind the debug-only "use fake model" setting, because `app/src/debug` is Frontend's folder.
 */
class FakeRemoteClassifier @Inject constructor(
    private val settings: ServerSettingsSource,
) : Classifier {
    override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision {
        val threshold = settings.current().removeThreshold
        return ModelDecision.from(pFor(anon.title, anon.text), threshold)
    }

    companion object {
        fun pFor(title: String, text: String): Double {
            val h = (title + "\u0000" + text).hashCode().toLong() and 0x7fffffffL
            return (h % 1001) / 1000.0
        }
    }
}

/**
 * The "remote" classifier [CompositeClassifier] gets: the fake in a debug build when the debug setting is on,
 * the real [RemoteClassifier] otherwise.
 */
class ConfiguredRemoteClassifier(
    private val real: Classifier,
    private val fake: Classifier,
    private val settings: ServerSettingsSource,
) : Classifier {
    override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision =
        if (settings.current().useFakeModel) fake.classify(input, anon) else real.classify(input, anon)
}
