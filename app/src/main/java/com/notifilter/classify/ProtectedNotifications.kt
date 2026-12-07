package com.notifilter.classify

/**
 * Spec section 15: codes, calls and messengers are never removed. The pipeline applies this to every decision, so no
 * app mode, keyword list, statistic or model answer can override it.
 *
 * Calls and codes are not touched at all. Messengers may still be snoozed by quiet hours (spec 5.2 rule 8), which
 * brings them back, unless the "remove" itself is configured as a snooze: that is still a removal and is blocked.
 */
object ProtectedNotifications {

    private val CALL_CATEGORIES = setOf("call", "missed_call")

    private val DIALERS = setOf(
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.dialer",
        "com.android.incallui",
        "com.android.server.telecom",
    )

    /** Includes every messenger of `res/raw/profile_apps.json`; kept in code so it cannot fail to load. */
    private val MESSENGERS = setOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thoughtcrime.securesms",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.viber.voip",
        "com.facebook.orca",
        "com.discord",
        "com.skype.raider",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.android.messaging",
    )

    /**
     * [decision] unchanged, or KEEP when it would remove a protected notification. The KEEP is not confident, so it
     * gives no weak label and the record is asked about first during labeling.
     */
    fun guard(input: NotificationInput, decision: Decision): Decision {
        if (decision.action == Action.KEEP) return decision
        val category = input.category?.lowercase()
        val what = when {
            category in CALL_CATEGORIES || input.packageName in DIALERS -> "дзвінок"
            KeywordMatcher.looksLikeConfirmationCode("${input.title}\n${input.text}") -> "код підтвердження"
            decision.action == Action.REMOVE && isMessenger(input, category) -> "месенджер"
            else -> return decision
        }
        return Decision(Action.KEEP, null, "Захищене сповіщення: $what", DecisionSource.RULE, false)
    }

    /** A known messenger, or a message that Android marks as coming from a person. */
    private fun isMessenger(input: NotificationInput, category: String?): Boolean =
        input.packageName in MESSENGERS || (category == "msg" && input.isFromContact)
}
