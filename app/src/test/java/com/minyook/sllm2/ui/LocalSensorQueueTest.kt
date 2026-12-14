package com.minyook.sllm2.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocalSensorQueueTest {
    private fun entry(order: String, event: String) = JSONObject().put("order", order).put("key", "$order/$event")
        .put("eventId", event).put("level", "DANGER").put("summary", "시연 센싱 기록")

    @Test fun obsoleteServerOrderCannotBlockANewLocalDangerEvent() {
        val obsolete = entry("previous-server-order", "old-danger")
        val local = entry("local-order", "new-danger")
        val (ready, archive) = partitionLocalSensorQueue(listOf(obsolete, local), setOf("local-order"))
        assertEquals(listOf(local), ready)
        assertEquals(listOf(obsolete), archive)
        assertEquals("old-danger", archive.single().getString("eventId"))
        assertEquals("시연 센싱 기록", archive.single().getString("summary"))
    }

    @Test fun existingLocalOrderEntriesKeepTheirOriginalOrderAndContents() {
        val entries = listOf(entry("local-a", "first"), entry("local-b", "second"))
        val (ready, archive) = partitionLocalSensorQueue(entries, setOf("local-a", "local-b"))
        assertEquals(entries, ready)
        assertTrue(archive.isEmpty())
    }

    @Test fun emptyLocalStoreArchivesPreviousEntriesWithoutTreatingThemAsNewRequests() {
        val previous = entry("old", "event")
        val (ready, archive) = partitionLocalSensorQueue(listOf(previous), emptySet())
        assertTrue(ready.isEmpty())
        assertSame(previous, archive.single())
    }
}
