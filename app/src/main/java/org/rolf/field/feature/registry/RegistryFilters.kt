package org.rolf.field.feature.registry

import java.util.concurrent.TimeUnit
import org.rolf.field.core.model.Child
import org.rolf.field.core.model.ChildStatus
import org.rolf.field.core.model.isAdult

/*
 * Registry filtering/sorting, mirroring the web registry's toolbar
 * (statusFilter, countryFilter, yearJoinedFilter, lastUpdatedFilter,
 * sortFilter). Everything runs over the offline Room cache, so the pills work
 * with no connection. Pure functions, unit-tested on the JVM.
 */

/**
 * Same options and order as the web's StatusFilter: INCOMPLETE is the
 * "Missing Fields" pill (active children whose profile_complete flag is
 * false); ADULTS is "Active 18+".
 */
enum class StatusFilterOption { ALL, ACTIVE, INACTIVE, INCOMPLETE, ADULTS }

/** Same windows as the web app's LastUpdatedFilter. */
enum class UpdatedFilterOption { ALL, LAST_7_DAYS, LAST_30_DAYS, LAST_6_MONTHS, OVER_1_YEAR }

/** Same options and default (Name A-Z) as the web app's SortFilter. */
enum class RegistrySortOption {
    NAME_ASC, NAME_DESC,
    YOUNGEST, OLDEST,
    ID_ASC, ID_DESC,
    UPDATED_DESC, UPDATED_ASC,
}

/** Year-joined selection: null = all, [unknown] = records with no joined date. */
data class YearJoinedSelection(val year: Int? = null, val unknown: Boolean = false) {
    val isAll: Boolean get() = year == null && !unknown

    companion object {
        val ALL = YearJoinedSelection()
        val UNKNOWN = YearJoinedSelection(unknown = true)
    }
}

data class RegistryFilterState(
    val query: String = "",
    val status: StatusFilterOption = StatusFilterOption.ALL,
    /** null = all assigned countries. */
    val country: String? = null,
    val yearJoined: YearJoinedSelection = YearJoinedSelection.ALL,
    val updated: UpdatedFilterOption = UpdatedFilterOption.ALL,
    val sort: RegistrySortOption = RegistrySortOption.NAME_ASC,
) {
    val hasFilters: Boolean
        get() = query.isNotBlank() ||
            status != StatusFilterOption.ALL ||
            country != null ||
            !yearJoined.isAll ||
            updated != UpdatedFilterOption.ALL
}

/** The year a child joined, read like the web registry (date first). */
fun joinedYear(child: Child): Int? =
    child.fields.dateJoined?.take(4)?.toIntOrNull()

/** Distinct joined years across the cached registry, newest first. */
fun joinedYears(children: List<Child>): List<Int> =
    children.mapNotNull(::joinedYear).distinct().sortedDescending()

fun applyRegistryFilters(
    children: List<Child>,
    filters: RegistryFilterState,
    nowEpochMillis: Long = System.currentTimeMillis(),
): List<Child> {
    val filtered = children.asSequence()
        .filter { matchesStatus(it, filters.status, nowEpochMillis) }
        .filter { filters.country == null || it.fields.country == filters.country }
        .filter { matchesYearJoined(it, filters.yearJoined) }
        .filter { matchesUpdatedWindow(it, filters.updated, nowEpochMillis) }
        .toList()
    return sortChildren(filtered, filters.sort)
}

private fun matchesStatus(child: Child, option: StatusFilterOption, now: Long): Boolean =
    when (option) {
        StatusFilterOption.ALL -> true
        StatusFilterOption.ACTIVE -> child.fields.status == ChildStatus.ACTIVE.wire
        StatusFilterOption.INACTIVE -> child.fields.status == ChildStatus.INACTIVE.wire
        StatusFilterOption.INCOMPLETE -> child.hasMissingFields
        StatusFilterOption.ADULTS ->
            child.fields.status == ChildStatus.ACTIVE.wire && child.isAdult(now)
    }

private fun matchesYearJoined(child: Child, selection: YearJoinedSelection): Boolean =
    when {
        selection.isAll -> true
        selection.unknown -> joinedYear(child) == null
        else -> joinedYear(child) == selection.year
    }

private fun matchesUpdatedWindow(
    child: Child,
    option: UpdatedFilterOption,
    now: Long,
): Boolean {
    fun withinDays(days: Long): Boolean =
        child.updatedAt >= now - TimeUnit.DAYS.toMillis(days)

    return when (option) {
        UpdatedFilterOption.ALL -> true
        UpdatedFilterOption.LAST_7_DAYS -> withinDays(7)
        UpdatedFilterOption.LAST_30_DAYS -> withinDays(30)
        UpdatedFilterOption.LAST_6_MONTHS -> withinDays(183)
        UpdatedFilterOption.OVER_1_YEAR -> !withinDays(365)
    }
}

private fun sortChildren(children: List<Child>, sort: RegistrySortOption): List<Child> {
    fun birthOrdinal(child: Child): Int? {
        val year = child.fields.birthYear ?: return null
        return year * 10_000 + (child.fields.birthMonth ?: 1) * 100 + (child.fields.birthDay ?: 1)
    }

    val name = compareBy<Child> { it.displayName.lowercase() }
    return when (sort) {
        RegistrySortOption.NAME_ASC -> children.sortedWith(name)
        RegistrySortOption.NAME_DESC -> children.sortedWith(name.reversed())
        // Youngest first = most recent birth date first; unknown birth dates last.
        RegistrySortOption.YOUNGEST ->
            children.sortedWith(compareByDescending<Child> { birthOrdinal(it) != null }.thenByDescending { birthOrdinal(it) ?: 0 })
        RegistrySortOption.OLDEST ->
            children.sortedWith(compareByDescending<Child> { birthOrdinal(it) != null }.thenBy { birthOrdinal(it) ?: Int.MAX_VALUE })
        RegistrySortOption.ID_ASC ->
            children.sortedWith(compareByDescending<Child> { it.rolfId != null }.thenBy { it.rolfId ?: "" })
        RegistrySortOption.ID_DESC ->
            children.sortedWith(compareByDescending<Child> { it.rolfId != null }.thenByDescending { it.rolfId ?: "" })
        RegistrySortOption.UPDATED_DESC -> children.sortedByDescending { it.updatedAt }
        RegistrySortOption.UPDATED_ASC -> children.sortedBy { it.updatedAt }
    }
}
