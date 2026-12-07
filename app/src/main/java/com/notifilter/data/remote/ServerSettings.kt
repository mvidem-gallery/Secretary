package com.notifilter.data.remote

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.notifilter.data.repo.RemoveThresholdPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Result of the last "Перевірити з'єднання" / model status refresh (spec 8.6). Null fields mean "not known yet". */
data class ServerStatus(
    /** `GET /health` answered `ok` for the current URL and token. */
    val connectionVerified: Boolean = false,
    val serverVersion: String? = null,
    val checkedAt: Long? = null,
    /** From `GET /model`; null until it was read once. */
    val modelTrained: Boolean? = null,
    val modelVersion: String? = null,
    val recallImportant: Double? = null,
    val precisionNoise: Double? = null,
    val serverThreshold: Double? = null,
    val modelCheckedAt: Long? = null,
)

/** The "Сервер (ШІ)" settings block (spec 8.6). The token itself is never exposed here, only [hasToken]. */
data class ServerSettings(
    val serverUrl: String = "",
    val hasToken: Boolean = false,
    /** "Використовувати модель". Default false: no network client exists while it is off. */
    val serverEnabled: Boolean = false,
    /** 0.70..0.95; the model result removes a notification when `p_important <= 1 - removeThreshold`. */
    val removeThreshold: Double = ServerSettingsRepository.DEFAULT_THRESHOLD,
    /** "Відправляти розмітку на сервер". */
    val sendLabels: Boolean = false,
    /** Debug builds only: use [FakeRemoteClassifier] instead of the server. Ignored (false) in release builds. */
    val useFakeModel: Boolean = false,
    val status: ServerStatus = ServerStatus(),
) {
    /** Spec 8.6: the switch is inactive until the connection is verified and `/model` says `trained: true`. */
    val canEnable: Boolean
        get() = useFakeModel || (status.connectionVerified && status.modelTrained == true)

    /** URL and token are filled in. */
    val configured: Boolean get() = serverUrl.isNotBlank() && hasToken
}

interface ServerSettingsSource {
    fun observe(): Flow<ServerSettings>
    suspend fun current(): ServerSettings

    /** The decrypted token, for the HTTP client only. Null when none is stored or it cannot be decrypted. */
    suspend fun token(): String?

    /** Changing the URL turns the server off and forgets the verified status. Blank clears it. */
    suspend fun setServerUrl(url: String)

    /** Changing the token turns the server off and forgets the verified status. Blank clears it. */
    suspend fun setToken(token: String)

    /** Returns false (and stays off) when [ServerSettings.canEnable] is false. Turning off always works. */
    suspend fun setServerEnabled(enabled: Boolean): Boolean

    /** Coerced into 0.70..0.95. */
    suspend fun setRemoveThreshold(value: Double)
    suspend fun setSendLabels(value: Boolean)

    /** Ignored in release builds. */
    suspend fun setUseFakeModel(value: Boolean)

    suspend fun saveHealth(ok: Boolean, version: String?, now: Long)
    suspend fun saveModel(status: ModelStatus, now: Long)
}

@Singleton
class ServerSettingsRepository(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
    /** False in release builds, which never use the fake model. */
    private val fakeAllowed: Boolean,
) : ServerSettingsSource {

    @Inject constructor(
        store: DataStore<Preferences>,
        cipher: SecretCipher,
    ) : this(store, cipher, com.notifilter.BuildConfig.DEBUG)

    override fun observe(): Flow<ServerSettings> = store.data.map { p ->
        ServerSettings(
            serverUrl = p[URL] ?: "",
            hasToken = p[TOKEN] != null,
            serverEnabled = p[ENABLED] ?: false,
            removeThreshold = RemoveThresholdPreference.read(p),
            sendLabels = p[SEND_LABELS] ?: false,
            useFakeModel = fakeAllowed && (p[FAKE] ?: false),
            status = ServerStatus(
                connectionVerified = p[VERIFIED] ?: false,
                serverVersion = p[SERVER_VERSION],
                checkedAt = p[CHECKED_AT],
                modelTrained = p[MODEL_TRAINED],
                modelVersion = p[MODEL_VERSION],
                recallImportant = p[RECALL],
                precisionNoise = p[PRECISION],
                serverThreshold = p[SERVER_THRESHOLD],
                modelCheckedAt = p[MODEL_CHECKED_AT],
            ),
        )
    }

    override suspend fun current(): ServerSettings = observe().first()

    override suspend fun token(): String? = store.data.first()[TOKEN]?.let { cipher.decrypt(it) }?.takeIf { it.isNotEmpty() }

    override suspend fun setServerUrl(url: String) {
        val clean = url.trim()
        store.edit {
            if (clean == (it[URL] ?: "")) return@edit
            if (clean.isEmpty()) it.remove(URL) else it[URL] = clean
            forgetConnection(it)
        }
    }

    override suspend fun setToken(token: String) {
        val clean = token.trim()
        store.edit {
            if (clean.isEmpty()) it.remove(TOKEN) else it[TOKEN] = cipher.encrypt(clean)
            forgetConnection(it)
        }
    }

    override suspend fun setServerEnabled(enabled: Boolean): Boolean {
        var result = !enabled
        store.edit {
            val allowed = (fakeAllowed && it[FAKE] == true) || (it[VERIFIED] == true && it[MODEL_TRAINED] == true)
            result = if (enabled) allowed else true
            it[ENABLED] = enabled && allowed
        }
        return result
    }

    override suspend fun setRemoveThreshold(value: Double) {
        store.edit { RemoveThresholdPreference.write(it, value) }
    }

    override suspend fun setSendLabels(value: Boolean) {
        store.edit { it[SEND_LABELS] = value }
    }

    override suspend fun setUseFakeModel(value: Boolean) {
        if (!fakeAllowed) return
        store.edit {
            it[FAKE] = value
            // Without the fake the switch is only valid for a verified, trained server.
            if (!value && !(it[VERIFIED] == true && it[MODEL_TRAINED] == true)) it[ENABLED] = false
        }
    }

    override suspend fun saveHealth(ok: Boolean, version: String?, now: Long) {
        store.edit {
            it[VERIFIED] = ok
            it[CHECKED_AT] = now
            if (version != null) it[SERVER_VERSION] = version else it.remove(SERVER_VERSION)
            if (!ok && it[FAKE] != true) it[ENABLED] = false
        }
    }

    override suspend fun saveModel(status: ModelStatus, now: Long) {
        store.edit {
            it[MODEL_TRAINED] = status.trained
            setOrRemove(it, MODEL_VERSION, status.modelVersion)
            setOrRemove(it, RECALL, status.metrics?.recallImportant)
            setOrRemove(it, PRECISION, status.metrics?.precisionNoise)
            it[SERVER_THRESHOLD] = status.threshold
            it[MODEL_CHECKED_AT] = now
        }
    }

    private fun forgetConnection(p: androidx.datastore.preferences.core.MutablePreferences) {
        // A different server or token: switched off (default false) and nothing verified yet.
        p.remove(ENABLED)
        p.remove(VERIFIED)
        listOf(SERVER_VERSION, MODEL_VERSION).forEach { p.remove(it) }
        listOf(CHECKED_AT, MODEL_CHECKED_AT).forEach { p.remove(it) }
        listOf(RECALL, PRECISION, SERVER_THRESHOLD).forEach { p.remove(it) }
        p.remove(MODEL_TRAINED)
    }

    private fun <T> setOrRemove(
        p: androidx.datastore.preferences.core.MutablePreferences,
        key: Preferences.Key<T>,
        value: T?,
    ) {
        if (value != null) p[key] = value else p.remove(key)
    }

    companion object {
        const val MIN_THRESHOLD = RemoveThresholdPreference.MIN
        const val MAX_THRESHOLD = RemoveThresholdPreference.MAX
        const val DEFAULT_THRESHOLD = RemoveThresholdPreference.DEFAULT

        private val URL = stringPreferencesKey("server_url")
        private val TOKEN = stringPreferencesKey("server_token_enc")
        private val ENABLED = booleanPreferencesKey("server_enabled")
        private val SEND_LABELS = booleanPreferencesKey("send_labels")
        private val FAKE = booleanPreferencesKey("debug_fake_model")
        private val VERIFIED = booleanPreferencesKey("server_verified")
        private val SERVER_VERSION = stringPreferencesKey("server_version")
        private val CHECKED_AT = longPreferencesKey("server_checked_at")
        private val MODEL_TRAINED = booleanPreferencesKey("model_trained")
        private val MODEL_VERSION = stringPreferencesKey("model_version")
        private val RECALL = doublePreferencesKey("model_recall_important")
        private val PRECISION = doublePreferencesKey("model_precision_noise")
        private val SERVER_THRESHOLD = doublePreferencesKey("model_server_threshold")
        private val MODEL_CHECKED_AT = longPreferencesKey("model_checked_at")
    }
}
