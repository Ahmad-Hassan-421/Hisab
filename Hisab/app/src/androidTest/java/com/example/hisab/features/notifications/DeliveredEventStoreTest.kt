package com.example.hisab.features.notifications

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DeliveredEventStoreTest {
    @Test fun burstsRetainValidIdsAcrossRestartAndRespectExpiryAndAccountDeletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val owner = UUID.randomUUID().toString(); val other = UUID.randomUUID().toString()
        val first = UUID.randomUUID().toString(); val now = System.currentTimeMillis()
        var store = DeliveredEventStore(context)
        try {
            store.remember(owner, first, now + 120_000, now)
            repeat(2500) { store.remember(owner, UUID.randomUUID().toString(), now + 120_000, now) }
            store.remember(other, first, now + 120_000, now)
            store.close(); store = DeliveredEventStore(context)
            assertTrue(store.contains(owner, first, now + 1))
            assertFalse(store.contains(UUID.randomUUID().toString(), first, now + 1))
            assertFalse(store.contains(owner, first, now + 120_000))
            store.erase(owner)
            assertFalse(store.contains(owner, first, now + 1))
            assertTrue(store.contains(other, first, now + 1))
        } finally { store.erase(owner); store.erase(other); store.close() }
    }
}
