package cz.goedel.irsendhex

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import cz.goedel.irsendhex.db.ProgramDatabase
import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.Page
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** An item in the list of stored programs. */
data class StoredProgram(val id: Long, val name: String, val version: String, val size: Long)

class ProgramRepository(
    private val database: ProgramDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val queries get() = database.programQueries

    val programs: Flow<List<StoredProgram>> =
        queries.selectAll { id, name, version, size -> StoredProgram(id, name, version, size) }
            .asFlow()
            .mapToList(ioDispatcher)

    /**
     * Stores a program under the name and version from its description. A program
     * that does not start at address 0 or has a gap between pages is not stored:
     * uploading it again from a contiguous image would also overwrite pages it
     * does not contain.
     */
    suspend fun save(file: LoadedFile): Boolean {
        val info = file.appInfo ?: return false
        val pages = file.firmware.pages
        val contiguous = pages.withIndex().all { (i, page) -> page.address == i * BootProtocol.PAGE_SIZE }
        if (!contiguous) return false
        val image = ByteArray(pages.size * BootProtocol.PAGE_SIZE)
        for (page in pages) page.data.copyInto(image, page.address)
        withContext(ioDispatcher) { queries.save(info.name, info.version, image) }
        return true
    }

    /** A stored program ready to send, or null if it no longer exists. */
    suspend fun load(id: Long): LoadedFile? = withContext(ioDispatcher) {
        queries.selectById(id).executeAsOneOrNull()?.let { row ->
            val pages = (row.image.indices step BootProtocol.PAGE_SIZE).map {
                Page(it, row.image.copyOfRange(it, it + BootProtocol.PAGE_SIZE))
            }
            LoadedFile("${row.name} ${row.version}", Firmware(pages, row.image.size))
        }
    }

    /** Returns the stored program ID for the given name and version, or null. */
    suspend fun findId(name: String, version: String): Long? = withContext(ioDispatcher) {
        queries.selectIdByNameVersion(name, version).executeAsOneOrNull()
    }
}
