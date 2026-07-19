package org.rolf.field.feature.registry

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildFields
import org.rolf.field.core.model.ChildSyncState

class RegistryFiltersTest {

    private val now = 1_800_000_000_000L // fixed clock for updated-window checks

    private fun child(
        localId: String,
        firstName: String,
        lastName: String = "Test",
        rolfId: String? = null,
        country: String = "Kenya",
        status: String = "active",
        birthYear: Int? = null,
        dateJoined: String? = null,
        updatedDaysAgo: Long = 0,
        profileComplete: Boolean = true,
    ): Child = Child(
        localId = localId,
        serverId = localId,
        rolfId = rolfId,
        fields = ChildFields(
            firstName = firstName,
            lastName = lastName,
            birthYear = birthYear,
            country = country,
            dateJoined = dateJoined,
            status = status,
        ),
        profileComplete = profileComplete,
        photoThumbPath = null,
        syncVersion = 1,
        syncState = ChildSyncState.SYNCED,
        updatedAt = now - TimeUnit.DAYS.toMillis(updatedDaysAgo),
    )

    private val amani = child("1", "Amani", rolfId = "KE-0001", birthYear = 2015, dateJoined = "2021-06-01", updatedDaysAgo = 2)
    private val zawadi = child("2", "Zawadi", rolfId = "KE-0002", birthYear = 2013, dateJoined = "2020-02-17", status = "inactive", updatedDaysAgo = 40)
    private val kato = child("3", "Kato", rolfId = "UG-0001", country = "Uganda", birthYear = 2012, dateJoined = null, updatedDaysAgo = 400)
    private val all = listOf(amani, zawadi, kato)

    @Test
    fun `default sorts by name and keeps everyone`() {
        val result = applyRegistryFilters(all, RegistryFilterState(), now)
        assertEquals(listOf("Amani", "Kato", "Zawadi"), result.map { it.fields.firstName })
    }

    @Test
    fun `status filter narrows to inactive records`() {
        val result = applyRegistryFilters(
            all,
            RegistryFilterState(status = StatusFilterOption.INACTIVE),
            now,
        )
        assertEquals(listOf(zawadi.localId), result.map { it.localId })
    }

    @Test
    fun `country filter keeps only the selected country`() {
        val result = applyRegistryFilters(
            all,
            RegistryFilterState(country = "Uganda"),
            now,
        )
        assertEquals(listOf(kato.localId), result.map { it.localId })
    }

    @Test
    fun `year joined filter supports specific years and unknown`() {
        assertEquals(
            listOf(amani.localId),
            applyRegistryFilters(all, RegistryFilterState(yearJoined = YearJoinedSelection(year = 2021)), now)
                .map { it.localId },
        )
        assertEquals(
            listOf(kato.localId),
            applyRegistryFilters(all, RegistryFilterState(yearJoined = YearJoinedSelection.UNKNOWN), now)
                .map { it.localId },
        )
        assertEquals(listOf(2021, 2020), joinedYears(all))
    }

    @Test
    fun `updated windows match the web ranges`() {
        assertEquals(
            listOf(amani.localId),
            applyRegistryFilters(all, RegistryFilterState(updated = UpdatedFilterOption.LAST_7_DAYS), now)
                .map { it.localId },
        )
        assertEquals(
            listOf(kato.localId),
            applyRegistryFilters(all, RegistryFilterState(updated = UpdatedFilterOption.OVER_1_YEAR), now)
                .map { it.localId },
        )
    }

    @Test
    fun `missing fields filter keeps only active incomplete profiles`() {
        val incomplete = child("8", "Chidi", profileComplete = false)
        val inactiveIncomplete = child("9", "Nia", status = "inactive", profileComplete = false)
        val result = applyRegistryFilters(
            all + incomplete + inactiveIncomplete,
            RegistryFilterState(status = StatusFilterOption.INCOMPLETE),
            now,
        )
        assertEquals(listOf(incomplete.localId), result.map { it.localId })
        // Inactive records never flag missing fields, like the web card logic.
        assertEquals(false, inactiveIncomplete.hasMissingFields)
    }

    @Test
    fun `adults filter keeps only active children 18 or older`() {
        val adult = child("6", "Asha", birthYear = 2005)
        val inactiveAdult = child("7", "Idi", birthYear = 2004, status = "inactive")
        val result = applyRegistryFilters(
            all + adult + inactiveAdult,
            RegistryFilterState(status = StatusFilterOption.ADULTS),
            now,
        )
        assertEquals(listOf(adult.localId), result.map { it.localId })
    }

    @Test
    fun `age sorts put youngest first and unknown birth dates last`() {
        val noBirth = child("4", "Mystery")
        val result = applyRegistryFilters(
            all + noBirth,
            RegistryFilterState(sort = RegistrySortOption.YOUNGEST),
            now,
        )
        assertEquals(listOf("1", "2", "3", "4"), result.map { it.localId })
    }

    @Test
    fun `id sort orders by rolf id with unassigned last`() {
        val pending = child("5", "Pending", rolfId = null)
        val result = applyRegistryFilters(
            all + pending,
            RegistryFilterState(sort = RegistrySortOption.ID_DESC),
            now,
        )
        assertEquals(listOf("UG-0001", "KE-0002", "KE-0001", null), result.map { it.rolfId })
    }

    @Test
    fun `recently updated sort is newest first`() {
        val result = applyRegistryFilters(
            all,
            RegistryFilterState(sort = RegistrySortOption.UPDATED_DESC),
            now,
        )
        assertEquals(listOf("1", "2", "3"), result.map { it.localId })
    }
}
