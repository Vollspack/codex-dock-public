package org.example.codexdock

import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryMergeTest {
    private data class Row(val id: String, val text: String)
    @Test fun refreshUpdatesPartialReplyWithoutDuplicatingOrDroppingOlderHistory() {
        val old = listOf(Row("old", "older"), Row("reply", "partial"))
        val recent = listOf(Row("reply", "complete"), Row("new", "new message"))
        assertEquals(listOf(old[0], recent[0], recent[1]), mergeRefreshedHistory(old, recent, emptySet()) { it.id })
    }
    @Test fun liveStreamingTakesPrecedenceOverHistorySnapshot() {
        val live = listOf(Row("reply", "newer live text"))
        assertEquals(live, mergeRefreshedHistory(live, listOf(Row("reply", "stale")), setOf("reply")) { it.id })
    }
    @Test fun processRecreationLoadsHistoryInOrder() {
        val recent = listOf(Row("a", "first"), Row("b", "second"))
        assertEquals(recent, mergeRefreshedHistory(emptyList(), recent, emptySet()) { it.id })
    }
    @Test fun repeatedRefreshDoesNotDuplicateRows() {
        val recent = listOf(Row("a", "first"), Row("a", "first"))
        val merged = mergeRefreshedHistory(emptyList(), recent, emptySet()) { it.id }
        assertEquals(listOf(recent.first()), mergeRefreshedHistory(merged, recent, emptySet()) { it.id })
    }
    @Test fun missedHistoryPrecedesAlreadyReceivedLiveMessage() {
        val current = listOf(Row("old", "older"), Row("live", "streaming"))
        val recent = listOf(current[0], Row("missed", "background reply"), Row("live", "stale"))
        assertEquals(listOf(current[0], recent[1], current[1]), mergeRefreshedHistory(current, recent, setOf("live")) { it.id })
    }
}
