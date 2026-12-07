package com.notifilter.classify

import com.notifilter.anonymize.AnonymizedText
import com.notifilter.data.log.AppLog
import kotlinx.coroutines.CancellationException

/**
 * Rules always run. [remote] runs only when it is enabled and the rules were not confident (spec 4.4 / 5.5).
 * Any exception in any classifier yields KEEP: a notification must never vanish because of a failure.
 */
class CompositeClassifier(
    private val rules: Classifier,
    private val remote: Classifier? = null,
    private val remoteEnabled: suspend () -> Boolean = { false },
) : Classifier {

    override suspend fun classify(input: NotificationInput, anon: AnonymizedText): Decision {
        val ruleDecision = try {
            rules.classify(input, anon)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("Rule classifier failed", e)
            return fallback()
        }
        if (ruleDecision.confident || remote == null) return ruleDecision
        return try {
            if (remoteEnabled()) {
                remote.classify(input, anon).withRule(ruleDecision)
            } else {
                ruleDecision
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w("Remote classifier failed", e)
            fallback().withRule(ruleDecision)
        }
    }

    /** Keeps what the rules said next to a model or fallback answer (see [Decision.ruleAction]). */
    private fun Decision.withRule(rule: Decision) = copy(ruleAction = rule.action, ruleReason = rule.reason)

    private fun fallback() =
        Decision(Action.KEEP, null, "Помилка класифікації, лишаємо", DecisionSource.FALLBACK, false)
}
