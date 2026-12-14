package com.notifilter.dataset.debug

import com.notifilter.classify.Action
import com.notifilter.data.DatasetDao
import com.notifilter.data.DatasetRecord
import com.notifilter.data.repo.AppSettingsRepository
import com.notifilter.data.repo.SettingsSource
import com.notifilter.dataset.DatasetRepository
import java.time.Clock
import javax.inject.Inject
import javax.inject.Qualifier

/** Marks the `Boolean` that says whether this is a debug build (`BuildConfig.DEBUG`); tests pass their own value. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DebugBuild

/** The ten kinds of test notification (spec 13). */
enum class DebugKind { PROMO, SMS_CODE, CHAT, DELIVERY, BANK_PAYMENT, CALL, REMINDER, RECOMMENDATION, SOCIAL, NEWS }

/**
 * One test notification. [packageName] and [appLabel] are a fake identity the listener substitutes (debug builds only,
 * see [DebugIdentity]); [expectedAction] and [expectedConfident] are what the rules should say, so the screen and the
 * tests can both check the filter.
 */
data class DebugNotificationSpec(
    val kind: DebugKind,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    /** A `Notification.CATEGORY_*` value (lowercase) or null. */
    val category: String?,
    val expectedAction: Action,
    val expectedConfident: Boolean,
)

object DebugCatalog {
    private fun spec(
        kind: DebugKind, pkg: String, label: String, title: String, text: String, category: String?,
        action: Action, confident: Boolean = true,
    ) = DebugNotificationSpec(kind, "debug.$pkg", label, title, text, category, action, confident)

    val all: List<DebugNotificationSpec> = listOf(
        spec(DebugKind.PROMO, "shop", "Тест: магазин", "Мега знижки", "Знижки до 50% тільки сьогодні", "promo", Action.REMOVE),
        spec(DebugKind.SMS_CODE, "sms", "Тест: SMS", "Банк", "Ваш код підтвердження: 482913", "msg", Action.KEEP),
        spec(DebugKind.CHAT, "chat", "Тест: месенджер", "Олена", "Привіт! Ти сьогодні в офісі?", "msg", Action.KEEP, false),
        spec(DebugKind.DELIVERY, "delivery", "Тест: доставка", "Нова пошта", "Посилка прибула у відділення", null, Action.KEEP),
        spec(DebugKind.BANK_PAYMENT, "bank", "Тест: банк", "Картка *1234", "Оплата карткою: 250 грн", "status", Action.KEEP),
        spec(DebugKind.CALL, "dialer", "Тест: дзвінки", "Пропущений дзвінок", "Мама", "call", Action.KEEP),
        spec(DebugKind.REMINDER, "calendar", "Тест: календар", "Нагадування", "Зустріч о 15:00", "reminder", Action.KEEP),
        spec(DebugKind.RECOMMENDATION, "video", "Тест: відео", "Для вас", "Вам може сподобатися новий серіал", "recommendation", Action.REMOVE),
        spec(DebugKind.SOCIAL, "social", "Тест: соцмережа", "Соцмережа", "Олена вподобала ваше фото", "social", Action.KEEP, false),
        spec(DebugKind.NEWS, "news", "Тест: новини", "Головне за день", "Підсумки дня: головні новини", null, Action.KEEP, false),
    )
}

/**
 * The fake identity of a test notification. Only a debug build, only our own package, only the `debug` channel and
 * only a package starting with `debug.` are accepted, so a release build and every other app are unaffected.
 * The pipeline itself still skips our own package; the listener swaps in this identity before calling it.
 */
object DebugIdentity {
    const val CHANNEL_ID = "debug"
    const val EXTRA_FAKE_PACKAGE = "com.notifilter.debug.FAKE_PACKAGE"
    const val EXTRA_FAKE_LABEL = "com.notifilter.debug.FAKE_LABEL"
    const val FAKE_PREFIX = "debug."
    const val SYNTHETIC_ID_PREFIX = "debug-"

    data class Identity(val packageName: String, val appLabel: String)

    fun resolve(
        ownPackage: String,
        sbnPackage: String,
        channelId: String?,
        fakePackage: String?,
        fakeLabel: String?,
        debugBuild: Boolean,
    ): Identity? {
        if (!debugBuild || sbnPackage != ownPackage || channelId != CHANNEL_ID) return null
        val pkg = fakePackage?.takeIf { it.startsWith(FAKE_PREFIX) && it.length > FAKE_PREFIX.length } ?: return null
        return Identity(pkg, fakeLabel?.takeIf { it.isNotBlank() } ?: pkg)
    }
}

/** Posts one test notification from the `debug` channel. The Android implementation is bound in Hilt. */
fun interface DebugNotificationPoster {
    /** Returns false when it could not be shown (for example, notifications are blocked). */
    fun post(spec: DebugNotificationSpec, notificationId: Int): Boolean
}

enum class CounterStatus { DONE, UNAVAILABLE, TOO_MANY_REAL_ROWS }

/** [realRows] counted before adding, [added] synthetic rows inserted, [total] unique rows afterwards. */
data class CounterResult(val status: CounterStatus, val realRows: Int = 0, val added: Int = 0, val total: Int = 0)

/** Debug-screen logic (spec 13). Every call does nothing in a release build. */
interface DebugTools {
    val available: Boolean

    /** Posts the ten test notifications; returns how many were shown. */
    suspend fun postTestNotifications(): Int

    /** Makes the unique dataset count one below the target (999) and re-arms the milestone notification. */
    suspend fun setCounterBelowTarget(): CounterResult

    /** Old name, still called by the debug screen. */
    suspend fun setCounterTo349(): CounterResult = setCounterBelowTarget()

    /** Removes every synthetic row; returns how many. */
    suspend fun removeSyntheticRows(): Int
}

class DebugToolsRepository @Inject constructor(
    private val dao: DatasetDao,
    private val settings: SettingsSource,
    private val poster: DebugNotificationPoster,
    private val clock: Clock,
    @param:DebugBuild private val debugBuild: Boolean,
) : DebugTools {

    override val available: Boolean get() = debugBuild

    override suspend fun postTestNotifications(): Int {
        if (!debugBuild) return 0
        return DebugCatalog.all.withIndex().count { (i, spec) -> poster.post(spec, ID_BASE + i) }
    }

    override suspend fun setCounterBelowTarget(): CounterResult {
        if (!debugBuild) return CounterResult(CounterStatus.UNAVAILABLE)
        dao.deleteSynthetic()
        val real = dao.count()
        if (real > TARGET - 1) return CounterResult(CounterStatus.TOO_MANY_REAL_ROWS, real, 0, real)
        val missing = TARGET - 1 - real
        val now = clock.millis()
        repeat(missing) { i ->
            val title = "Тест ${i + 1}"
            val text = "Синтетичний запис для перевірки лічильника ${i + 1}"
            dao.insertIgnore(
                DatasetRecord(
                    id = "${DebugIdentity.SYNTHETIC_ID_PREFIX}${i + 1}",
                    dedupHash = DatasetRepository.dedupHash(SYNTHETIC_PACKAGE, title, text),
                    packageName = SYNTHETIC_PACKAGE,
                    appLabel = "Тест",
                    category = null,
                    channelId = null,
                    anonTitle = title,
                    anonText = text,
                    postedAt = now - (missing - i) * 1_000L,
                    ruleDecision = Action.KEEP.name,
                    ruleReason = "debug",
                    sensitive = false,
                    unsafe = false,
                    synced = true,
                ),
            )
        }
        settings.setMilestoneNotified(false)
        return CounterResult(CounterStatus.DONE, real, missing, real + missing)
    }

    override suspend fun removeSyntheticRows(): Int = if (debugBuild) dao.deleteSynthetic() else 0

    private companion object {
        const val TARGET = AppSettingsRepository.DATASET_TARGET
        const val SYNTHETIC_PACKAGE = "debug.synthetic"
        const val ID_BASE = 9000
    }
}
