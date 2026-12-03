package com.example.pockettrack.sync

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.coroutines.CoroutineContext

/** All account work is cancellable, and queued writes retain their original owner. */
internal class SyncSession(val userId: String, context: CoroutineContext = Dispatchers.IO) {
    val job = SupervisorJob()
    val scope = CoroutineScope(context + job)
    val ready = CompletableDeferred<Unit>(job)
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val writer = scope.launch { for (write in writes) write() }

    fun enqueue(write: suspend () -> Unit) {
        if (job.isActive) writes.trySend(write)
    }

    suspend fun drain() {
        job.ensureActive()
        val barrier = CompletableDeferred<Unit>(job)
        enqueue { barrier.complete(Unit) }
        barrier.await()
    }

    fun stop() {
        writes.close()
        job.cancel()
    }

    suspend fun join() = job.join()
}
