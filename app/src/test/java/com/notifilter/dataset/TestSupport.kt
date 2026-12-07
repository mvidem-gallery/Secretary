package com.notifilter.dataset

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.notifilter.anonymize.AnonymizedText
import com.notifilter.classify.Action
import com.notifilter.classify.Decision
import com.notifilter.classify.DecisionSource
import com.notifilter.classify.NotificationInput
import com.notifilter.data.NotiFilterDatabase
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** A clock the test can move. */
class MutableClock(var now: Long) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = Instant.ofEpochMilli(now)
}

fun inMemoryDb(): NotiFilterDatabase = Room.inMemoryDatabaseBuilder(
    ApplicationProvider.getApplicationContext<Context>(),
    NotiFilterDatabase::class.java,
).allowMainThreadQueries().build()

fun notification(
    key: String = "k1",
    pkg: String = "com.shop",
    title: String = "Shop",
    text: String = "Sale",
    postedAt: Long = 1_000L,
    category: String? = null,
    channel: String? = null,
) = NotificationInput(key, pkg, "Shop", title, text, category, channel, postedAt, false)

fun anon(input: NotificationInput, unsafe: Boolean = false) = AnonymizedText(input.title, input.text, unsafe)

fun decision(action: Action, confident: Boolean = true) =
    Decision(action, null, "reason", DecisionSource.RULE, confident)
