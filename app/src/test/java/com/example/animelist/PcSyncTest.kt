package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PcSyncTest {
    @Test
    fun `parses the PC discovery reply`() {
        assertEquals(8766 to "DESKTOP-ABC", PcSync.parseReply("ANIMEAPP_PC 1 8766 DESKTOP-ABC"))
        assertEquals(8766 to "komputer", PcSync.parseReply("ANIMEAPP_PC 1 8766"))
    }

    @Test
    fun `ignores anything that is not a valid reply`() {
        assertNull(PcSync.parseReply("ANIMEAPP_DISCOVER 1"))
        assertNull(PcSync.parseReply("ANIMEAPP_PC 1 99999 x"))
        assertNull(PcSync.parseReply("ANIMEAPP_PC 2 8766 x"))
        assertNull(PcSync.parseReply("hello"))
    }
}
