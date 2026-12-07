package com.notifilter.anonymize

import com.notifilter.classify.NotificationInput

data class AnonymizedText(
    val title: String,
    val text: String,
    val unsafe: Boolean = false,
)

interface Anonymizer {
    fun anonymize(input: NotificationInput): AnonymizedText
}

/** Test helper / fallback that leaves text untouched. Never use for anything that is persisted. */
class PassThroughAnonymizer : Anonymizer {
    override fun anonymize(input: NotificationInput) = AnonymizedText(input.title, input.text)
}
