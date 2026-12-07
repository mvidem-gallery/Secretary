package com.notifilter.data.remote

import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** JSON settings shared by the client and the tests: unknown server fields are ignored, nulls are written out. */
val ServerJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = true
}

/** `Authorization: Bearer <token>` on every request (spec 10.3). */
class BearerInterceptor(private val token: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $token").build())
}

/** Where the rest of the app gets the API. Tests supply a fake; the real one is [ServerClientFactory]. */
interface ServerApiSource {
    /**
     * The API for the stored URL and token, or null when none is configured, or when [requireEnabled] and the
     * "Використовувати модель" switch is off. In the null case no client is built and nothing touches the network.
     * Only the user-started connection check passes `requireEnabled = false`.
     */
    suspend fun api(requireEnabled: Boolean = true): ServerApi?
}

/** Builds Retrofit and OkHttp lazily, and only when asked while allowed. The client is cached per URL and token. */
@Singleton
class ServerClientFactory @Inject constructor(
    private val settings: ServerSettingsSource,
) : ServerApiSource {
    private data class Key(val baseUrl: String, val token: String)

    private var cached: Pair<Key, ServerApi>? = null

    override suspend fun api(requireEnabled: Boolean): ServerApi? {
        val s = settings.current()
        if (requireEnabled && !s.serverEnabled) return null
        val base = baseUrl(s.serverUrl) ?: return null
        val token = settings.token() ?: return null
        val key = Key(base.toString(), token)
        return synchronized(this) {
            cached?.takeIf { it.first == key }?.second ?: build(base, token).also { cached = key to it }
        }
    }

    private fun build(base: HttpUrl, token: String): ServerApi {
        val client = OkHttpClient.Builder()
            .addInterceptor(BearerInterceptor(token))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
        return create(base, client)
    }

    companion object {
        /** Retrofit over any OkHttp client (a fake one in tests). */
        fun create(base: HttpUrl, client: OkHttpClient): ServerApi = Retrofit.Builder()
            .baseUrl(base)
            .client(client)
            .addConverterFactory(ServerJson.asConverterFactory("application/json; charset=UTF-8".toMediaType()))
            .build()
            .create(ServerApi::class.java)

        /**
         * What the user typed (`https://host:8000`, `host`, or one already ending in `/v1`) as the Retrofit base URL
         * ending in `/v1/`. Query and fragment are dropped. Null for blank or unparsable input.
         */
        fun baseUrl(raw: String): HttpUrl? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: return null
            val path = url.encodedPath.trimEnd('/')
            val full = if (path.endsWith("/v1")) "$path/" else "$path/v1/"
            return url.newBuilder().query(null).fragment(null).encodedPath(full).build()
        }
    }
}
