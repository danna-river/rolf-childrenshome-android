package org.rolf.field.core.data

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {

    @Test
    fun `offline lease is valid for ninety days and then expires`() {
        val now = 1_000L
        val leaseExpiresAt = now + TimeUnit.DAYS.toMillis(90)
        val session = Session(
            enrolled = true,
            deviceInstallationId = "device-1",
            staffEmail = "staff@rolf.example",
            staffCountries = listOf("Kenya"),
            lastOnlineVerification = now,
            leaseExpiresAt = leaseExpiresAt,
            lastSuccessfulSync = now,
        )

        assertEquals(90, session.leaseDaysLeft(now))
        assertTrue(session.leaseValid(leaseExpiresAt - 1))
        assertFalse(session.leaseValid(leaseExpiresAt))
    }
}
