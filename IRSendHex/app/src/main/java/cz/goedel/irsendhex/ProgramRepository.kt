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

/** Položka seznamu uložených programů. */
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
     * Uloží program pod jménem a verzí z jeho popisu. Program, který nezačíná
     * na adrese 0 nebo má mezi stránkami díru, se neukládá: ze souvislého
     * obrazu by se při dalším nahrání přepsaly i stránky, které neobsahuje.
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

    /** Uložený program připravený k odeslání, nebo null, pokud už neexistuje. */
    suspend fun load(id: Long): LoadedFile? = withContext(ioDispatcher) {
        queries.selectById(id).executeAsOneOrNull()?.let { row ->
            val pages = (row.image.indices step BootProtocol.PAGE_SIZE).map {
                Page(it, row.image.copyOfRange(it, it + BootProtocol.PAGE_SIZE))
            }
            LoadedFile("${row.name} ${row.version}", Firmware(pages, row.image.size))
        }
    }
}
