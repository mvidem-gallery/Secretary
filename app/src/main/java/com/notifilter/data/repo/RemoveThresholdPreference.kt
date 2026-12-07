package com.notifilter.data.repo

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey

/**
 * The only owner of the `remove_threshold` preference (spec 5.4). Onboarding profiles and the settings screen share it,
 * so nothing else may declare a key with this name: DataStore matches keys by name only, and a second type throws
 * ClassCastException on read. Stored as Double; older installs may still hold a Float.
 */
object RemoveThresholdPreference {
    const val MIN = 0.70
    const val MAX = 0.95
    const val DEFAULT = 0.85

    private val KEY = doublePreferencesKey("remove_threshold")

    fun read(preferences: Preferences): Double {
        // asMap() hands the value out untyped; preferences[KEY] would cast it to Double and throw on a Float.
        val stored = preferences.asMap()[KEY] as? Number ?: return DEFAULT
        return decimal(stored).coerceIn(MIN, MAX)
    }

    fun write(preferences: MutablePreferences, value: Number) {
        preferences[KEY] = decimal(value).coerceIn(MIN, MAX)
    }

    /** Through the printed form, so that 0.75f becomes 0.75 and not the nearest binary neighbour of the Float. */
    private fun decimal(value: Number): Double = value.toString().toDouble()
}
