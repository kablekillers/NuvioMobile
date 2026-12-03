package com.nuvio.app.features.streams

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

internal expect object AddonSpeedStorage {
    fun load(): String?
    fun save(payload: String)
}

/**
 * How quickly each add-on answers link requests on this device, keyed by its base URL:
 * a running average answer time and the failures in a row (errors and timeouts; an empty
 * answer is not a failure). Unreliable add-ons get a shorter wait and go after the rest.
 */
internal object AddonSpeedTracker {
    @Serializable
    data class Record(val avgMs: Long = 0, val samples: Int = 0, val failuresInRow: Int = 0)

    private const val UNRELIABLE_AVG_MS = 12_000L
    private const val UNRELIABLE_FAILURES = 3
    const val FAST_TIMEOUT_MS = 25_000L
    const val SLOW_TIMEOUT_MS = 9_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Record.serializer())
    private var records: MutableMap<String, Record>? = null

    private fun all(): MutableMap<String, Record> = records ?: (
        runCatching { AddonSpeedStorage.load()?.let { json.decodeFromString(serializer, it) } }.getOrNull()
            ?.toMutableMap() ?: mutableMapOf()
        ).also { records = it }

    /** The add-on's base URL (its manifest link without "manifest.json"). */
    fun keyOf(manifestUrl: String): String = manifestUrl.substringBefore("?").removeSuffix("/manifest.json").trimEnd('/')

    fun isUnreliable(manifestUrl: String): Boolean = synchronized(this) {
        val r = all()[keyOf(manifestUrl)] ?: return false
        r.failuresInRow >= UNRELIABLE_FAILURES || (r.samples > 0 && r.avgMs >= UNRELIABLE_AVG_MS)
    }

    fun timeoutFor(manifestUrl: String): Long = if (isUnreliable(manifestUrl)) SLOW_TIMEOUT_MS else FAST_TIMEOUT_MS

    fun record(manifestUrl: String, elapsedMs: Long, failed: Boolean) = synchronized(this) {
        val map = all()
        val key = keyOf(manifestUrl)
        val old = map[key] ?: Record()
        map[key] = if (failed) {
            old.copy(failuresInRow = old.failuresInRow + 1)
        } else {
            val n = (old.samples + 1).coerceAtMost(20)
            Record(avgMs = (old.avgMs * (n - 1) + elapsedMs) / n, samples = n, failuresInRow = 0)
        }
        runCatching { AddonSpeedStorage.save(json.encodeToString(serializer, map)) }
    }
}
