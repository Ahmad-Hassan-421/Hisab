package com.hisab.server.features.releases

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Share one bounded provider lookup across requests; failures retry sooner than stable metadata. */
internal class ReleaseLookupCache(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val lock = Mutex()
    private var cached: Pair<HttpStatusCode, AppUpdateResponse?>? = null
    private var expiresAt = 0L
    suspend fun read(fetch: suspend () -> Pair<HttpStatusCode, AppUpdateResponse?>): Pair<HttpStatusCode, AppUpdateResponse?> = lock.withLock {
        cached?.takeIf { now() < expiresAt }?.let { return@withLock it }
        val result = fetch()
        cached = result
        val duration = when (result.first) {
            HttpStatusCode.OK -> 5 * 60_000L
            HttpStatusCode.NoContent -> 60_000L
            else -> 15_000L
        }
        expiresAt = now() + duration
        result
    }
}
