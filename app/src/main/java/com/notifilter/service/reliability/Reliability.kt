package com.notifilter.service.reliability

import android.content.Context
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.notifilter.pipeline.OwnPackage
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Packages that currently have notification access. */
fun interface EnabledListenerPackages {
    fun get(): Set<String>
}

class AndroidEnabledListenerPackages @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : EnabledListenerPackages {
    override fun get(): Set<String> = NotificationManagerCompat.getEnabledListenerPackages(context)
}

/** Spec 12: is our notification listener switched on? The Home screen calls [isEnabled] on every start and shows the banner when false. */
class NotificationAccessChecker @Inject constructor(
    private val enabled: EnabledListenerPackages,
    @param:OwnPackage private val ownPackage: String,
) {
    fun isEnabled(): Boolean = try {
        ownPackage in enabled.get()
    } catch (e: Exception) {
        false
    }
}

/** Hint for one phone maker: where autostart and battery limits hide. Texts are Ukrainian (spec 12). */
data class DeviceHint(val maker: String, val title: String, val text: String)

object DeviceHints {
    private val XIAOMI = DeviceHint(
        "Xiaomi",
        "Xiaomi / Redmi / POCO: автозапуск і батарея",
        "Увімкніть «Автозапуск» для NotiFilter (Безпека → Дозволи → Автозапуск). У налаштуваннях батареї виберіть " +
            "«Без обмежень» і закріпіть застосунок у списку останніх, щоб система його не вимикала.",
    )
    private val SAMSUNG = DeviceHint(
        "Samsung",
        "Samsung: сон застосунків",
        "Вимкніть оптимізацію батареї для NotiFilter (Налаштування → Батарея → Обмеження у фоновому режимі) і " +
            "видаліть його зі списку «Застосунки в режимі сну».",
    )
    private val HUAWEI = DeviceHint(
        "Huawei",
        "Huawei / Honor: запуск застосунку",
        "Відкрийте «Запуск застосунків», вимкніть автоматичне керування для NotiFilter і дозвольте автозапуск, " +
            "роботу у фоновому режимі та запуск іншими застосунками.",
    )

    /** Case-insensitive; null for other makers. */
    fun forManufacturer(manufacturer: String?): DeviceHint? {
        val m = manufacturer?.trim()?.lowercase().orEmpty()
        return when {
            m.startsWith("xiaomi") || m == "redmi" || m == "poco" -> XIAOMI
            m.startsWith("samsung") -> SAMSUNG
            m.startsWith("huawei") || m == "honor" -> HUAWEI
            else -> null
        }
    }
}

/** The hint for this phone, or null when it needs none. */
fun interface DeviceHintSource {
    fun current(): DeviceHint?
}

class BuildDeviceHintSource @Inject constructor() : DeviceHintSource {
    override fun current(): DeviceHint? = DeviceHints.forManufacturer(Build.MANUFACTURER)
}
