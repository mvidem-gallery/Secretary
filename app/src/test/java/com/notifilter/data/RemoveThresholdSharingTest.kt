package com.notifilter.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import com.notifilter.classify.KeywordLists
import com.notifilter.data.remote.testSettings
import com.notifilter.data.remote.testStore
import com.notifilter.data.repo.RulesRepository
import com.notifilter.dataset.inMemoryDb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `RulesRepository` (onboarding profiles) and `ServerSettingsRepository` (settings screen, model) share the removal
 * threshold in one DataStore. A value written by either, or left by an older build as Float or Double, must be readable
 * by both.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoveThresholdSharingTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db = inMemoryDb()

    @After fun tearDown() = db.close()

    private fun rules(store: DataStore<Preferences>) =
        RulesRepository(store, db.appRuleDao(), db.appStatsDao()) { KeywordLists(emptyList(), emptyList()) }

    @Test fun `a threshold written by the rules repository is read by the server settings`() = runTest {
        val store = testStore(tmp.root)
        val server = testSettings(tmp.root, store = store)

        rules(store).setRemoveThreshold(0.75f)

        assertEquals(0.75, server.current().removeThreshold, 0.0)
    }

    @Test fun `a threshold written by the server settings is read by the rules repository`() = runTest {
        val store = testStore(tmp.root)

        testSettings(tmp.root, store = store).setRemoveThreshold(0.9)

        assertEquals(0.9f, rules(store).observeRemoveThreshold().first(), 0.0f)
    }

    @Test fun `a float left by an older build is read by both`() = runTest {
        val store = testStore(tmp.root)
        store.edit { it[floatPreferencesKey("remove_threshold")] = 0.75f }

        assertEquals(0.75, testSettings(tmp.root, store = store).current().removeThreshold, 0.0)
        assertEquals(0.75f, rules(store).observeRemoveThreshold().first(), 0.0f)
    }

    @Test fun `a double left by an older build is read by both`() = runTest {
        val store = testStore(tmp.root)
        store.edit { it[doublePreferencesKey("remove_threshold")] = 0.9 }

        assertEquals(0.9, testSettings(tmp.root, store = store).current().removeThreshold, 0.0)
        assertEquals(0.9f, rules(store).observeRemoveThreshold().first(), 0.0f)
    }
}
