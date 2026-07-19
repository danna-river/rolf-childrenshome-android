package org.rolf.field.core.model

import java.util.Calendar
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultStatusTest {

    // Fixed clock: 2026-07-18, matching the web evaluateIsAdult semantics.
    private val now: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JULY, 18, 12, 0, 0)
    }.timeInMillis

    @Test
    fun `unknown birth year is never adult`() {
        assertFalse(isAdult(null, 7, 18, now))
    }

    @Test
    fun `full birth date counts adult on the 18th birthday itself`() {
        assertTrue(isAdult(2008, 7, 18, now))
    }

    @Test
    fun `full birth date one day before the 18th birthday is not adult`() {
        assertFalse(isAdult(2008, 7, 19, now))
    }

    @Test
    fun `full birth date well past 18 is adult`() {
        assertTrue(isAdult(2007, 1, 1, now))
        assertTrue(isAdult(2000, 12, 31, now))
    }

    @Test
    fun `month-only birth date needs the month to have passed`() {
        assertFalse(isAdult(2008, 7, null, now)) // birthday month, day unknown
        assertTrue(isAdult(2008, 6, null, now)) // month already passed
        assertTrue(isAdult(2007, 12, null, now)) // target year already passed
    }

    @Test
    fun `year-only birth date is adult strictly after the 18th year`() {
        assertFalse(isAdult(2008, null, null, now)) // turns 18 sometime this year
        assertTrue(isAdult(2007, null, null, now))
    }

    @Test
    fun `child extension reads the birth fields`() {
        val child = Child(
            localId = "c1",
            serverId = "c1",
            rolfId = "KE-0001",
            fields = ChildFields(firstName = "A", lastName = "B", birthYear = 2000, country = "Kenya"),
            photoThumbPath = null,
            syncVersion = 1,
            syncState = ChildSyncState.SYNCED,
            updatedAt = 0,
        )
        assertTrue(child.isAdult(now))
    }
}
