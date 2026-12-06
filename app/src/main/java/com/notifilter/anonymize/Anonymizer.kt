package com.notifilter.anonymize

import com.notifilter.classify.NotificationInput
import javax.inject.Inject

data class AnonymizedText(
    val title: String,
    val text: String,
    val unsafe: Boolean = false,
)

interface Anonymizer {
    fun anonymize(input: NotificationInput): AnonymizedText
}

/** Placeholder until step 3 lands the real layered anonymizer. Never persisted anywhere yet. */
class PassThroughAnonymizer @Inject constructor() : Anonymizer {
    override fun anonymize(input: NotificationInput) = AnonymizedText(input.title, input.text)
}
