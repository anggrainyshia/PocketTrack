package com.example.pockettrack.sync

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncSessionTest {
    @Test fun `sign-out cancels a running write and discards queued account work`() = runTest {
        val old = SyncSession("alice", StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val writes = mutableListOf<String>()
        old.enqueue { started.complete(Unit); delay(10_000); writes += old.userId }
        old.enqueue { writes += "queued-alice" }
        runCurrent()
        assertTrue(started.isCompleted)
        old.stop()
        old.join()
        val next = SyncSession("bob", StandardTestDispatcher(testScheduler))
        next.enqueue { writes += next.userId }
        next.drain()
        assertEquals(listOf("bob"), writes)
        next.stop()
        next.join()
    }

    @Test fun `shutdown cancels a drain waiting behind a blocked write`() = runTest {
        val session = SyncSession("alice", StandardTestDispatcher(testScheduler))
        session.enqueue { awaitCancellation() }
        val draining = async { session.drain() }
        runCurrent()
        assertFalse(draining.isCompleted)
        session.stop()
        session.join()
        runCurrent()
        assertTrue(draining.isCancelled)
    }

    @Test fun `drain waits for queued writes in submission order`() = runTest {
        val session = SyncSession("alice", StandardTestDispatcher(testScheduler))
        val writes = mutableListOf<Int>()
        session.enqueue { delay(10); writes += 1 }
        session.enqueue { writes += 2 }
        session.drain()
        assertEquals(listOf(1, 2), writes)
        session.stop()
        session.join()
    }
}
