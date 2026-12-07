package com.notifilter.anonymize

import com.notifilter.classify.NotificationInput
import javax.inject.Inject

/**
 * Spec section 6, layers in order: sender title, regexes, contact names, final isSafe() check.
 * A failing contact lookup just skips the names layer.
 */
class LayeredAnonymizer @Inject constructor(
    private val contacts: ContactNameSource,
) : Anonymizer {

    override fun anonymize(input: NotificationInput): AnonymizedText {
        val names = try {
            NameMatcher(contacts.names())
        } catch (e: Exception) {
            NameMatcher(emptyList())
        }
        val title = scrub(senderTitle(input, names), names)
        val text = scrub(input.text, names)
        return AnonymizedText(title, text, unsafe = !isSafe(title) || !isSafe(text))
    }

    private fun scrub(s: String, names: NameMatcher): String = names.replace(Patterns.apply(s))

    /** Layer 1. */
    private fun senderTitle(input: NotificationInput, names: NameMatcher): String {
        val title = input.title.trim()
        if (title.isEmpty()) return input.title
        if (input.isFromContact || names.matchesWholeName(title)) return CONTACT
        val label = input.appLabel.trim()
        if (label.isNotEmpty() && title.contains(label, ignoreCase = true)) return input.title
        val messageLike = input.category?.lowercase() in PERSON_CATEGORIES
        if (messageLike && PERSON_NAME.matches(title)) return SENDER
        return input.title
    }

    companion object {
        const val CONTACT = "[КОНТАКТ]"
        const val SENDER = "[ВІДПРАВНИК]"
        private val PERSON_CATEGORIES = setOf("msg", "email", "social")
        private val PERSON_NAME = Regex("""\p{Lu}\p{Ll}+(?:[ -]\p{Lu}\p{Ll}+){1,2}""")

        /** Layer 4: at most 3 digits left and no '@'. */
        fun isSafe(s: String): Boolean = s.count { it.isDigit() } <= 3 && '@' !in s

        /**
         * Channel ids are free text chosen by the app, and some carry a phone number, chat id or address.
         * Such an id is dropped; an ordinary one is returned lower-cased (contract 10.2).
         */
        fun safeChannel(id: String?): String? = id?.lowercase()?.takeIf(::isSafe)
    }
}

/** Layer 2 regexes, applied in spec order. */
internal object Patterns {
    private val OPTS = setOf(RegexOption.IGNORE_CASE)

    private val URL = Regex(
        """(?:https?://|www\.)[^\s<>"]*[^\s<>".,;:!?)]|(?<![\w@.-])[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|net|org|ua|io|me|ly|app|shop|biz|info|co)\b(?:/[^\s<>"]*[^\s<>".,;:!?)])?""",
        OPTS,
    )
    private val EMAIL = Regex("""[\p{L}\d._%+-]+@[\p{L}\d.-]+\.\p{L}{2,}""")
    private val IBAN = Regex("""\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){3,7}(?: ?[A-Z0-9]{1,3})?\b""")
    private val CARD = Regex(
        """(?<![\w*•])(?:[\d*•xX]{4}[ -]?){3}[\d*•xX]{4}(?![\w*•])|(?<!\d)[*•]{1,4}\s?\d{4}(?!\d)""",
    )
    private val PHONE = Regex(
        """(?<![\w+])(?:\+\s?\d{1,3}[\s.-]?\(?\d{2,3}\)?(?:[\s.-]?\d{2,4}){2,4}|(?:\+?38[\s-]?)?\(?0\d{2}\)?[\s.-]?\d{3}[\s.-]?\d{2}[\s.-]?\d{2})(?!\d)""",
    )
    private const val CURRENCY = """(?:грн|грив\p{L}*|₴|uah|usd|eur|дол(?:ар\p{L}*)?|євро|\$|€)"""
    private val AMOUNT = Regex(
        """(?<!\d)\d+(?:[  ]\d{3})*(?:[.,]\d{1,2})?\s?$CURRENCY(?!\p{L})|[$€₴]\s?\d+(?:[  ]\d{3})*(?:[.,]\d{1,2})?""",
        OPTS,
    )
    private val CODE = Regex("""(?<!\d)\d{4,8}(?!\d)""")
    private val NUMBER = Regex("""\d{9,}""")

    fun apply(s: String): String {
        var r = s
        r = URL.replace(r, "[ПОСИЛАННЯ]")
        r = EMAIL.replace(r, "[EMAIL]")
        r = IBAN.replace(r, "[IBAN]")
        r = CARD.replace(r, "[КАРТКА]")
        r = PHONE.replace(r, "[ТЕЛЕФОН]")
        r = AMOUNT.replace(r, "[СУМА]")
        r = CODE.replace(r, "[КОД]")
        r = NUMBER.replace(r, "[НОМЕР]")
        return r
    }
}

/** Layer 3: words whose first 4 letters equal the first 4 letters of a contact name part (covers cases). */
internal class NameMatcher(contactNames: List<String>) {
    private val parts: List<String> = contactNames
        .flatMap { it.split(Regex("""[\s,]+""")) }
        .map { it.trim().lowercase() }
        .filter { p -> p.length >= 3 && p.all { it.isLetter() || it == '\'' || it == '’' || it == '-' } }
        .distinct()

    private val full: Set<String> = contactNames.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    fun matchesWholeName(title: String) = title.trim().lowercase() in full

    fun replace(s: String): String {
        if (parts.isEmpty()) return s
        return WORD.replace(s) { m ->
            val w = m.value
            if (w.startsWith("[") || !matches(w.lowercase())) w else "[ІМ'Я]"
        }
    }

    private fun matches(word: String): Boolean = parts.any { p ->
        if (p.length >= 4) word.length >= 4 && word.startsWith(p.take(4))
        else word.startsWith(p) && word.length <= p.length + 3
    }

    private companion object {
        val WORD = Regex("""\[[^\]]*]|\p{L}[\p{L}'’ʼ-]*""")
    }
}
