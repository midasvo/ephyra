package dev.jdtech.jellyfin.domain.userdata.model

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** CE (#1355): the parts of a play state the sync may have to send. */
class UnsentPartTest {
    @Test
    fun `the stored values are fixed`() {
        // They are in users' databases. Add one; never change one.
        assertEquals(
            mapOf(
                UnsentPart.EVERYTHING to 0,
                UnsentPart.FAVORITE to 1,
                UnsentPart.PROGRESS to 2,
            ),
            UnsentPart.entries.associateWith { it.stored },
        )
        for (part in UnsentPart.entries) assertEquals(part, UnsentPart.of(part.stored))
    }

    @Test
    fun `a value this build does not know is everything`() {
        assertEquals(UnsentPart.EVERYTHING, UnsentPart.of(99))
    }

    @Test
    fun `two different parts are everything`() {
        for (one in UnsentPart.entries) {
            for (other in UnsentPart.entries) {
                assertEquals(if (one == other) one else UnsentPart.EVERYTHING, one + other)
            }
        }
    }
}
