package com.notifilter.data.remote

import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `defaults are off with threshold 0_85`() = runTest {
        val s = testSettings(tmp.root).current()
        assertFalse(s.serverEnabled)
        assertFalse(s.sendLabels)
        assertEquals(0.85, s.removeThreshold, 0.0)
        assertFalse(s.configured)
        assertFalse(s.canEnable)
    }

    @Test fun `token is encrypted at rest and round-trips`() = runTest {
        val store = testStore(tmp.root)
        val repo = testSettings(tmp.root, store = store)
        repo.setToken("  super-secret-token  ")
        assertEquals("super-secret-token", repo.token())
        assertTrue(repo.current().hasToken)
        val raw: Preferences = store.data.first()
        val stored = raw.asMap().values.map { it.toString() }
        assertTrue(stored.none { "super-secret-token" in it })
        assertTrue(stored.any { it.length > 20 })
    }

    @Test fun `token that cannot be decrypted reads as none`() = runTest {
        val store = testStore(tmp.root)
        testSettings(tmp.root, store = store).setToken("abc")
        // Same store, different key: the old ciphertext is unreadable.
        val other = testSettings(tmp.root, store = store, cipher = testCipher())
        assertNull(other.token())
    }

    @Test fun `ciphertexts differ for the same token`() {
        val c = testCipher()
        assertNotEquals(c.encrypt("same"), c.encrypt("same"))
        assertEquals("same", c.decrypt(c.encrypt("same")))
        assertNull(c.decrypt("not base64 !!"))
        assertNull(c.decrypt(""))
    }

    @Test fun `blank token clears it`() = runTest {
        val repo = testSettings(tmp.root)
        repo.setToken("abc")
        repo.setToken("   ")
        assertNull(repo.token())
        assertFalse(repo.current().hasToken)
    }

    @Test fun `threshold is clamped into 0_70 to 0_95`() = runTest {
        val repo = testSettings(tmp.root)
        repo.setRemoveThreshold(0.2)
        assertEquals(0.70, repo.current().removeThreshold, 0.0)
        repo.setRemoveThreshold(0.99)
        assertEquals(0.95, repo.current().removeThreshold, 0.0)
        repo.setRemoveThreshold(0.9)
        assertEquals(0.9, repo.current().removeThreshold, 0.0)
    }

    @Test fun `cannot switch on before the connection is verified and the model trained`() = runTest {
        val repo = testSettings(tmp.root, fakeAllowed = false)
        repo.setServerUrl("https://h")
        repo.setToken("t")
        assertFalse(repo.setServerEnabled(true))
        repo.saveHealth(true, "1", 1L)
        assertFalse(repo.setServerEnabled(true))
        repo.saveModel(ModelStatus(false, null, null, 0.15), 2L)
        assertFalse(repo.setServerEnabled(true))
        assertFalse(repo.current().serverEnabled)
        repo.saveModel(FakeServerApi.trainedModel, 3L)
        assertTrue(repo.current().canEnable)
        assertTrue(repo.setServerEnabled(true))
        assertTrue(repo.current().serverEnabled)
        assertTrue(repo.setServerEnabled(false))
        assertFalse(repo.current().serverEnabled)
    }

    @Test fun `changing the url or token switches the server off and forgets the status`() = runTest {
        val repo = testSettings(tmp.root, fakeAllowed = false)
        repo.enableServer()
        repo.setServerUrl("https://example.test")
        assertTrue("same url changes nothing", repo.current().serverEnabled)
        repo.setServerUrl("https://other.test")
        var s = repo.current()
        assertFalse(s.serverEnabled)
        assertFalse(s.status.connectionVerified)
        assertNull(s.status.modelTrained)
        repo.enableServerAgain()
        repo.setToken("new-token")
        s = repo.current()
        assertFalse(s.serverEnabled)
        assertFalse(s.status.connectionVerified)
    }

    private suspend fun ServerSettingsSource.enableServerAgain() {
        saveHealth(true, "1.0.0", 1L)
        saveModel(FakeServerApi.trainedModel, 1L)
        check(setServerEnabled(true))
    }

    @Test fun `a failed health check switches the server off`() = runTest {
        val repo = testSettings(tmp.root, fakeAllowed = false)
        repo.enableServer()
        repo.saveHealth(false, null, 9L)
        val s = repo.current()
        assertFalse(s.serverEnabled)
        assertFalse(s.status.connectionVerified)
        assertEquals(9L, s.status.checkedAt)
    }

    @Test fun `model status is stored and read back`() = runTest {
        val repo = testSettings(tmp.root)
        repo.saveHealth(true, "1.2.3", 5L)
        repo.saveModel(FakeServerApi.trainedModel, 6L)
        val st = repo.current().status
        assertEquals("1.2.3", st.serverVersion)
        assertEquals(true, st.modelTrained)
        assertEquals("2026-12-06T03:00Z", st.modelVersion)
        assertEquals(0.98, st.recallImportant!!, 0.0)
        assertEquals(0.93, st.precisionNoise!!, 0.0)
        assertEquals(0.15, st.serverThreshold!!, 0.0)
        assertEquals(6L, st.modelCheckedAt)
        repo.saveModel(ModelStatus(false, null, null, 0.15), 7L)
        assertNull(repo.current().status.modelVersion)
        assertNull(repo.current().status.recallImportant)
    }

    @Test fun `fake model switches on without a server in a debug build only`() = runTest {
        val debug = testSettings(tmp.root, fakeAllowed = true)
        debug.setUseFakeModel(true)
        assertTrue(debug.current().canEnable)
        assertTrue(debug.setServerEnabled(true))
        assertTrue(debug.current().serverEnabled)

        val release = testSettings(tmp.root, fakeAllowed = false, store = testStore(tmp.root, "release"))
        release.setUseFakeModel(true)
        assertFalse(release.current().useFakeModel)
        assertFalse(release.setServerEnabled(true))
    }

    @Test fun `turning the fake off while unverified switches the server off`() = runTest {
        val repo = testSettings(tmp.root)
        repo.setUseFakeModel(true)
        repo.setServerEnabled(true)
        repo.setUseFakeModel(false)
        assertFalse(repo.current().serverEnabled)
    }
}
