package com.notifilter.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** The four channels of spec 8.7. Names are literals because Backend owns no `res/values`. */
object NotificationChannels {
    const val DATASET = "dataset"
    const val RESTORED = "restored"
    const val SUMMARY = "summary"
    const val SERVICE = "service"

    /** Safe to call repeatedly: Android ignores a channel that already exists (the user's settings are kept). */
    fun createAll(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(DATASET, "Навчання фільтра", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Прогрес збору датасету і нагадування про розмітку"
                },
                NotificationChannel(RESTORED, "Повернуті сповіщення", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(SUMMARY, "Підсумок дня", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(SERVICE, "Стан фільтра", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Помилки, наприклад втрачений доступ до сповіщень"
                },
            ),
        )
    }
}
