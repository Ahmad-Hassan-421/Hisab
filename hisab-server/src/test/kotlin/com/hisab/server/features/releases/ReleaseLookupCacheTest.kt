package com.hisab.server.features.releases

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseLookupCacheTest {
    @Test fun concurrentChecksShareOneLookupAndFailuresHaveAShortRetryWindow() = runTest {
        var time = 0L
        var calls = 0
        val cache = ReleaseLookupCache { time }
        suspend fun lookup(): Pair<HttpStatusCode, AppUpdateResponse?> { calls++; delay(20); return HttpStatusCode.BadGateway to null }
        List(30) { async { cache.read { lookup() } } }.awaitAll()
        assertEquals(1, calls)
        time = 14_999; cache.read { lookup() }; assertEquals(1, calls)
        time = 15_000; cache.read { lookup() }; assertEquals(2, calls)
    }
    @Test fun stableMetadataExpiresAndIsNotReportedAsCurrentWhenRefreshFails() = runTest {
        var time = 0L
        val cache = ReleaseLookupCache { time }
        val release = AppUpdateResponse(4, "1.2.1", "Notes", "https://example.invalid/test.apk", 1000, "a".repeat(64), false)
        assertEquals(release, cache.read { HttpStatusCode.OK to release }.second)
        time = 299_999
        assertEquals(release, cache.read { error("Unexpected duplicate lookup") }.second)
        time = 300_000
        assertEquals(HttpStatusCode.BadGateway, cache.read { HttpStatusCode.BadGateway to null }.first)
    }
}
