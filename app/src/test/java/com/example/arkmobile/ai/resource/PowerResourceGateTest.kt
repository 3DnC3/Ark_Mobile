package com.example.arkmobile.ai.resource

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PowerResourceGateTest {

    @Test
    fun limitTwoRunsTwoJobsConcurrently() = runBlocking {
        val gate = AdaptiveWorkGate()
        val entered = AtomicInteger(0)
        val pairActive = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val jobs = List(2) {
            launch(Dispatchers.Default) {
                gate.withLimit(2) {
                    if (entered.incrementAndGet() == 2) pairActive.complete(Unit)
                    release.await()
                }
            }
        }
        withTimeout(2_000) { pairActive.await() }
        assertEquals(2, entered.get())
        release.complete(Unit)
        jobs.joinAll()
    }

    @Test
    fun shrinkingToSingleSlotWaitsForActivePairAndThenRunsExclusive() = runBlocking {
        val gate = AdaptiveWorkGate()
        val entered = AtomicInteger(0)
        val pairActive = CompletableDeferred<Unit>()
        val releasePair = CompletableDeferred<Unit>()
        val pair = List(2) {
            launch(Dispatchers.Default) {
                gate.withLimit(2) {
                    if (entered.incrementAndGet() == 2) pairActive.complete(Unit)
                    releasePair.await()
                }
            }
        }
        withTimeout(2_000) { pairActive.await() }

        val exclusiveEntered = CompletableDeferred<Unit>()
        val releaseExclusive = CompletableDeferred<Unit>()
        val exclusive = launch(Dispatchers.Default) {
            gate.withLimit(1) {
                exclusiveEntered.complete(Unit)
                releaseExclusive.await()
            }
        }
        // The single-slot request must not overlap either active job.
        Thread.sleep(50)
        assertEquals(false, exclusiveEntered.isCompleted)

        releasePair.complete(Unit)
        pair.joinAll()
        withTimeout(2_000) { exclusiveEntered.await() }

        // While the exclusive job runs, a two-slot request must wait too.
        val afterEntered = CompletableDeferred<Unit>()
        val releaseAfter = CompletableDeferred<Unit>()
        val after = launch(Dispatchers.Default) {
            gate.withLimit(2) {
                afterEntered.complete(Unit)
                releaseAfter.await()
            }
        }
        Thread.sleep(50)
        assertEquals(false, afterEntered.isCompleted)

        releaseExclusive.complete(Unit)
        exclusive.join()
        withTimeout(2_000) { afterEntered.await() }
        releaseAfter.complete(Unit)
        after.join()
    }

    @Test
    fun cancelledWaiterDoesNotLeakOrHoldSlot() = runBlocking {
        val gate = AdaptiveWorkGate()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val first = launch(Dispatchers.Default) {
            gate.withLimit(1) {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        withTimeout(2_000) { firstEntered.await() }

        val waiting = launch(Dispatchers.Default) {
            gate.withLimit(1) { }
        }
        Thread.sleep(50)
        waiting.cancelAndJoin()
        releaseFirst.complete(Unit)
        first.join()

        val nextEntered = CompletableDeferred<Unit>()
        val next = launch(Dispatchers.Default) {
            gate.withLimit(1) { nextEntered.complete(Unit) }
        }
        withTimeout(2_000) { nextEntered.await() }
        next.join()
    }
}
