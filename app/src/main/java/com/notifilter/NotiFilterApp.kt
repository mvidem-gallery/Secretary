package com.notifilter

import android.app.Application
import com.notifilter.work.NotiFilterInitializer
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class NotiFilterApp : Application() {
    @Inject lateinit var initializer: NotiFilterInitializer

    override fun onCreate() {
        super.onCreate()
        // Channels, cleanup and summary workers, 350 milestone watcher. Idempotent.
        initializer.start()
    }
}
