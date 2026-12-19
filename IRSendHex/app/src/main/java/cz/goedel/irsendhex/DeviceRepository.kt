package cz.goedel.irsendhex

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import cz.goedel.irsendhex.db.Device as DeviceRow
import cz.goedel.irsendhex.db.ProgramDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** A programmable target device with its own photo, IR settings, and last uploaded program. */
data class Device(
    val id: Long,
    val name: String,
    val photoPath: String?,
    val carrierHz: Int,
    val rounds: Int,
    val gapMs: Int,
    val bitUs: Int,
    val startSymbol: String,
    val lastProgramId: Long?,
    val lastProgramName: String?,
    val lastProgramUploadedAt: Long?,
) {
    /** The IR configuration of the device on top of the current settings (transport, port, NRF24 ID stay). */
    fun toSettings(current: Settings): Settings = current.copy(
        carrierHz = carrierHz,
        rounds = rounds,
        gapMs = gapMs,
        bitUs = bitUs,
        startSymbol = startSymbol,
    )
}

class DeviceRepository(
    private val database: ProgramDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val queries get() = database.deviceQueries

    val devices: Flow<List<Device>> =
        queries.selectAll()
            .asFlow()
            .mapToList(ioDispatcher)
            .map { rows -> rows.map(DeviceRow::toModel) }

    suspend fun getById(id: Long): Device? = withContext(ioDispatcher) {
        queries.selectById(id).executeAsOneOrNull()?.toModel()
    }

    suspend fun create(
        name: String,
        photoPath: String?,
        config: Settings,
    ): Long = withContext(ioDispatcher) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Device name cannot be empty" }
        require(config.startSymbolValue != null) { "Invalid START symbol" }
        queries.transactionWithResult {
            queries.insert(
                name = trimmed,
                photoPath = photoPath,
                carrierHz = config.carrierHz.toLong(),
                rounds = config.rounds.toLong(),
                gapMs = config.gapMs.toLong(),
                bitUs = config.bitUs.toLong(),
                startSymbol = config.startSymbol,
                lastProgramId = null,
                lastProgramName = null,
                lastProgramUploadedAt = null,
            )
            queries.lastInsertRowId().executeAsOne()
        }
    }

    suspend fun update(
        id: Long,
        name: String,
        photoPath: String?,
        config: Settings,
    ) = withContext(ioDispatcher) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Device name cannot be empty" }
        require(config.startSymbolValue != null) { "Invalid START symbol" }
        queries.updateDetails(
            name = trimmed,
            photoPath = photoPath,
            carrierHz = config.carrierHz.toLong(),
            rounds = config.rounds.toLong(),
            gapMs = config.gapMs.toLong(),
            bitUs = config.bitUs.toLong(),
            startSymbol = config.startSymbol,
            id = id,
        )
    }

    suspend fun updateConfig(id: Long, config: Settings) = withContext(ioDispatcher) {
        require(config.startSymbolValue != null) { "Invalid START symbol" }
        queries.updateConfig(
            carrierHz = config.carrierHz.toLong(),
            rounds = config.rounds.toLong(),
            gapMs = config.gapMs.toLong(),
            bitUs = config.bitUs.toLong(),
            startSymbol = config.startSymbol,
            id = id,
        )
    }

    suspend fun recordLastProgram(
        id: Long,
        programId: Long?,
        programName: String,
        uploadedAt: Long,
    ) = withContext(ioDispatcher) {
        queries.updateLastProgram(
            lastProgramId = programId,
            lastProgramName = programName,
            lastProgramUploadedAt = uploadedAt,
            id = id,
        )
    }

    suspend fun delete(id: Long) = withContext(ioDispatcher) {
        queries.deleteById(id)
    }
}

private fun DeviceRow.toModel(): Device = Device(
    id = id,
    name = name,
    photoPath = photoPath,
    carrierHz = carrierHz.toInt(),
    rounds = rounds.toInt(),
    gapMs = gapMs.toInt(),
    bitUs = bitUs.toInt(),
    startSymbol = startSymbol,
    lastProgramId = lastProgramId,
    lastProgramName = lastProgramName,
    lastProgramUploadedAt = lastProgramUploadedAt,
)
