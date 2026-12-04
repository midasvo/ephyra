package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.models.toItemId
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CastQueueVisitTest {
    private val item = "item".toItemId()
    private val prior = "prior".toItemId()

    @Test
    fun `missing zero or prior status waits for first matching nonzero anchor`() = runTest {
        for (initial in listOf(null, ReceiverQueueItem(0, item), ReceiverQueueItem(7, prior))) {
            var current = initial
            val changes = MutableStateFlow(0)
            val visit = CastQueueVisit(item, initial, { current }, { true }, changes)
            assertTrue(visit.isCurrent()) // Local Next availability does not wait for status.
            assertFalse(visit.hasReceiverReplacement())
            val insertion = async { visit.awaitReceiver() }
            runCurrent()
            assertFalse(insertion.isCompleted)

            current = ReceiverQueueItem(0, item)
            changes.value++
            runCurrent()
            assertFalse(insertion.isCompleted)
            current = ReceiverQueueItem(9, prior)
            changes.value++
            runCurrent()
            assertFalse(insertion.isCompleted)

            current = ReceiverQueueItem(12, item)
            changes.value++
            assertTrue(insertion.await())
            current = ReceiverQueueItem(13, item)
            assertFalse(visit.isCurrent()) // A bound anchor never switches to a new same-item LOAD.
            assertTrue(visit.hasReceiverReplacement())
            assertFalse(visit.awaitReceiver())
        }
    }

    @Test
    fun `known matching anchor is held through status changes`() = runTest {
        var current: ReceiverQueueItem? = ReceiverQueueItem(7, item)
        var active = true
        val visit =
            CastQueueVisit(
                item,
                current,
                { current },
                { active },
                MutableStateFlow(0),
                bindingAllowed = { false },
            )
        assertTrue(visit.awaitReceiver())
        current = ReceiverQueueItem(8, item)
        assertFalse(visit.isCurrent())
        assertFalse(visit.awaitReceiver())
        current = ReceiverQueueItem(7, item)
        active = false
        assertFalse(visit.isCurrent())
    }

    @Test
    fun `an unbound visit waits for pending LOAD outcome before accepting status`() = runTest {
        var pending = true
        val changes = MutableStateFlow(0)
        val visit =
            CastQueueVisit(
                item,
                null,
                { ReceiverQueueItem(8, item) },
                { true },
                changes,
                bindingAllowed = { !pending },
            )
        val insertion = async { visit.awaitReceiver() }
        runCurrent()
        assertFalse(insertion.isCompleted)
        changes.value++
        runCurrent()
        assertFalse(insertion.isCompleted)
        // Rejection restores the same visit and signals the existing waiter, without restarting it.
        pending = false
        changes.value++
        assertTrue(insertion.await())
    }

    @Test
    fun `cancelling the visit job cancels a waiter with no receiver status`() = runTest {
        val visit = CastQueueVisit(item, null, { null }, { true }, MutableStateFlow(0))
        val insertion = async { visit.awaitReceiver() }
        runCurrent()
        insertion.cancel()
        insertion.join()
        assertTrue(insertion.isCancelled)
    }
}
