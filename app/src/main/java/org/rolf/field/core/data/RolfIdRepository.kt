package org.rolf.field.core.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.rolf.field.core.db.RolfIdBlockDao
import org.rolf.field.core.db.RolfIdBlockEntity

/** Formats a ROLF ID the way the backend does: `KE-0001`. */
fun formatRolfId(isoCode: String, number: Int): String =
    "${isoCode.uppercase()}-${number.toString().padStart(4, '0')}"

/**
 * Legacy helper for old device-owned ID blocks. New registrations keep a local
 * UUID until the server assigns the official ROLF ID during sync.
 */
class RolfIdRepository(private val dao: RolfIdBlockDao) {

    private val mutex = Mutex()

    fun observeBlocks(): Flow<List<RolfIdBlockEntity>> = dao.observeAll()

    /** Remaining unconsumed IDs for one country across its blocks. */
    suspend fun remaining(isoCode: String): Int {
        val block = dao.currentBlock(isoCode) ?: return 0
        return block.blockEnd - block.next + 1
    }

    /**
     * Returns the next ID from a legacy reserved block and advances that block.
     * Runtime registration no longer calls this path.
     */
    suspend fun consumeNext(isoCode: String): String? = mutex.withLock {
        val block = dao.currentBlock(isoCode) ?: return null
        val number = block.next
        dao.advance(block.isoCode, block.blockStart, number + 1)
        formatRolfId(block.isoCode, number)
    }

    /** Replaces this device's blocks with what the latest bootstrap granted. */
    suspend fun applyGrantedBlocks(blocks: List<RolfIdBlockEntity>) {
        dao.upsertAll(blocks)
        dao.pruneExhausted()
    }
}
