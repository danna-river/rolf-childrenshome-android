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
 * Consumes reserved ROLF IDs from device-owned blocks. The phone only ever
 * increments inside a block the server granted it during bootstrap, so two
 * offline devices can never mint the same ID.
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
     * Returns the next reserved ROLF ID for [isoCode] and advances the block,
     * or null when every reserved ID is spent — the caller must then save the
     * registration as a draft.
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
