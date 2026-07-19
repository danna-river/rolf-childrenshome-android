package org.rolf.field.core.model

import java.util.Calendar

/*
 * 18+ evaluation, ported verbatim from the web registry's evaluateIsAdult
 * (src/components/actions.ts). Partial birth dates degrade the same way:
 * with only a birth year the child counts as adult strictly after the
 * 18th-birthday year has passed.
 */
fun isAdult(
    birthYear: Int?,
    birthMonth: Int?,
    birthDay: Int?,
    nowEpochMillis: Long = System.currentTimeMillis(),
): Boolean {
    if (birthYear == null) return false

    val now = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
    val currentYear = now.get(Calendar.YEAR)
    val currentMonth = now.get(Calendar.MONTH) + 1
    val currentDay = now.get(Calendar.DAY_OF_MONTH)
    val targetYear = birthYear + 18

    if (birthMonth != null && birthDay != null) {
        if (currentYear > targetYear) return true
        if (currentYear == targetYear) {
            if (currentMonth > birthMonth) return true
            if (currentMonth == birthMonth) return currentDay >= birthDay
        }
        return false
    }

    if (birthMonth != null) {
        if (currentYear > targetYear) return true
        if (currentYear == targetYear) return currentMonth > birthMonth
        return false
    }

    return currentYear > targetYear
}

fun Child.isAdult(nowEpochMillis: Long = System.currentTimeMillis()): Boolean =
    isAdult(fields.birthYear, fields.birthMonth, fields.birthDay, nowEpochMillis)
