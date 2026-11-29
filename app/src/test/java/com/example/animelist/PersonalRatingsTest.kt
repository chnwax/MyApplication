package com.example.animelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalRatingsTest {

    @Test
    fun `all supplied ratings are parsed and scoped to their tier list`() {
        assertEquals(104, PersonalRatings.ENTRIES.size)
        assertEquals(55, PersonalRatings.ENTRIES.count { it.listType == ListType.GENERAL })
        assertEquals(40, PersonalRatings.ENTRIES.count { it.listType == ListType.ROMANCE })
        assertEquals(9, PersonalRatings.ENTRIES.count { it.listType == ListType.MANGA })
        assertEquals(10, PersonalRatings.find(ListType.GENERAL, " attack on TITAN "))
        assertEquals(5, PersonalRatings.find(ListType.ROMANCE, "5 centimeter per second"))
        assertEquals(8, PersonalRatings.find(ListType.MANGA, "Homunculus"))
        assertNull(PersonalRatings.find(ListType.ROMANCE, "The fragrant flower Blooms"))
        assertNull(PersonalRatings.find(ListType.WATCHLIST, "Attack on titan"))
    }
}
