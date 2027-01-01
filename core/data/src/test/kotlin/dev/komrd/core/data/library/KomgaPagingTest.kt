package dev.komrd.core.data.library

import org.junit.Assert.assertEquals
import org.junit.Test

class KomgaPagingTest {
    @Test
    fun initialLoad_usesSamePageWidthAsAppend_soPageNumbersDoNotOverlap() {
        val config = komgaPagingConfig()

        assertEquals(config.pageSize, config.initialLoadSize)
    }
}
