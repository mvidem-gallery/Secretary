package com.notifilter.data.log

import android.util.Log
import com.notifilter.BuildConfig

/** Where log lines go. Replaced in unit tests, where `android.util.Log` is not available. */
fun interface LogSink {
    fun log(priority: Int, tag: String, message: String)
}

private object AndroidLogSink : LogSink {
    override fun log(priority: Int, tag: String, message: String) {
        // Plain JVM tests have no android.util.Log; logging must never throw.
        try {
            Log.println(priority, tag, message)
        } catch (_: RuntimeException) {
        }
    }
}

/**
 * The only way the app logs (spec 11). Notification text must not reach Logcat in a release build:
 *  - [i], [w], [e] take messages written by the developer that never contain notification content; an attached
 *    throwable is reduced to its class name in release, because exception messages can quote a request or a row;
 *  - [content] is for text derived from a notification and is dropped completely unless [debug] is true.
 * Filter Logcat with `adb logcat -s NotiFilter`.
 */
object AppLog {
    const val TAG = "NotiFilter"

    @Volatile var debug: Boolean = BuildConfig.DEBUG
    @Volatile var sink: LogSink = AndroidLogSink

    fun i(message: String) = sink.log(Log.INFO, TAG, message)

    fun w(message: String, error: Throwable? = null) = sink.log(Log.WARN, TAG, withError(message, error))

    fun e(message: String, error: Throwable? = null) = sink.log(Log.ERROR, TAG, withError(message, error))

    /** Text that may carry notification content. The lambda is not even evaluated in release. */
    fun content(message: () -> String) {
        if (debug) sink.log(Log.DEBUG, TAG, message())
    }

    private fun withError(message: String, error: Throwable?): String = when {
        error == null -> message
        debug -> "$message: $error"
        else -> "$message: ${error.javaClass.simpleName}"
    }
}
