package com.notifilter.anonymize

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Packages whose records are stored with sensitive = true and never synced (spec section 6).
 * Apps in "Always" mode are passed by the caller through [isSensitive]'s `extra` argument.
 */
class SensitiveApps(private val packages: Set<String>) {
    fun isSensitive(packageName: String, extra: Set<String> = emptySet()): Boolean =
        packageName in packages || packageName in extra

    fun all(): Set<String> = packages

    @Serializable
    private data class Dto(val packages: List<String> = emptyList())

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): SensitiveApps =
            SensitiveApps(json.decodeFromString<Dto>(text).packages.toSet())
    }
}
