package com.notifilter.anonymize

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Display names of the user's contacts. Empty when READ_CONTACTS is not granted. */
interface ContactNameSource {
    fun names(): List<String>
}

/** Reads contact names through ContentResolver; result is cached for a few minutes. */
@Singleton
class AndroidContactNameSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : ContactNameSource {
    @Volatile private var cached: List<String> = emptyList()
    @Volatile private var loadedAt = 0L

    override fun names(): List<String> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        val now = System.currentTimeMillis()
        if (now - loadedAt < CACHE_MS) return cached
        val loaded = try {
            buildList {
                context.contentResolver.query(
                    ContactsContract.Contacts.CONTENT_URI,
                    arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                    null, null, null,
                )?.use { c -> while (c.moveToNext()) c.getString(0)?.let(::add) }
            }
        } catch (e: Exception) {
            emptyList()
        }
        cached = loaded
        loadedAt = now
        return loaded
    }

    private companion object {
        const val CACHE_MS = 5 * 60_000L
    }
}
