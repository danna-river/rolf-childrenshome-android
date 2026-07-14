package org.rolf.field.core.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.rolf.field.core.db.RolfIdBlockEntity
import org.rolf.field.fakes.FakeRolfIdBlockDao

class RolfIdRepositoryTest {

    private fun block(iso: String, start: Int, end: Int) =
        RolfIdBlockEntity(isoCode = iso, blockStart = start, blockEnd = end, next = start, reservedAt = 0L)

    @Test
    fun `formats ids like the backend`() {
        assertEquals("KE-0001", formatRolfId("KE", 1))
        assertEquals("UG-0042", formatRolfId("ug", 42))
        assertEquals("KE-12345", formatRolfId("KE", 12345))
    }

    @Test
    fun `consumes sequentially inside the reserved block`() = runTest {
        val repo = RolfIdRepository(FakeRolfIdBlockDao().apply {
            upsertAll(listOf(block("KE", 19, 21)))
        })
        assertEquals("KE-0019", repo.consumeNext("KE"))
        assertEquals("KE-0020", repo.consumeNext("KE"))
        assertEquals("KE-0021", repo.consumeNext("KE"))
        assertNull(repo.consumeNext("KE"))
    }

    @Test
    fun `exhausted block returns null and remaining zero`() = runTest {
        val dao = FakeRolfIdBlockDao().apply { upsertAll(listOf(block("UG", 5, 5))) }
        val repo = RolfIdRepository(dao)
        assertEquals(1, repo.remaining("UG"))
        assertEquals("UG-0005", repo.consumeNext("UG"))
        assertEquals(0, repo.remaining("UG"))
        assertNull(repo.consumeNext("UG"))
    }

    @Test
    fun `rolls over to the next granted block`() = runTest {
        val dao = FakeRolfIdBlockDao().apply {
            upsertAll(listOf(block("KE", 10, 10), block("KE", 60, 109)))
        }
        val repo = RolfIdRepository(dao)
        assertEquals("KE-0010", repo.consumeNext("KE"))
        assertEquals("KE-0060", repo.consumeNext("KE"))
        assertEquals(49, repo.remaining("KE"))
    }

    @Test
    fun `countries do not share blocks`() = runTest {
        val repo = RolfIdRepository(FakeRolfIdBlockDao().apply {
            upsertAll(listOf(block("KE", 1, 50), block("UG", 1, 50)))
        })
        assertEquals("KE-0001", repo.consumeNext("KE"))
        assertEquals("UG-0001", repo.consumeNext("UG"))
        assertEquals("KE-0002", repo.consumeNext("KE"))
    }
}
