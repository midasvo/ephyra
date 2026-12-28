package dev.jdtech.jellyfin.domain.common.model

import kotlin.test.Test
import kotlin.test.assertEquals

class InterfaceSizeTest {

    @Test
    fun `each step has the factor of TV ADR 0009`() {
        assertEquals(
            mapOf(
                InterfaceSize.LARGE to 1f,
                InterfaceSize.NORMAL to 0.85f,
                InterfaceSize.COMPACT to 0.75f,
            ),
            InterfaceSize.entries.associateWith { it.factor },
        )
    }

    @Test
    fun `every size reads back from its stored value`() {
        for (size in InterfaceSize.entries) {
            assertEquals(size, InterfaceSize.fromStored(size.storedValue))
        }
    }

    @Test
    fun `an unset value is Normal`() {
        assertEquals(InterfaceSize.NORMAL, InterfaceSize.fromStored(null))
    }

    @Test
    fun `an unknown value is Normal`() {
        for (value in listOf("small", "LARGE", "")) {
            assertEquals(InterfaceSize.NORMAL, InterfaceSize.fromStored(value))
        }
    }
}
