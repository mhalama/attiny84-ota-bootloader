package cz.goedel.irsendhex

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import cz.goedel.irsendhex.db.ProgramDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceRepositoryTest {
    private fun createDatabase(): Pair<JdbcSqliteDriver, ProgramDatabase> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ProgramDatabase.Schema.create(driver)
        return driver to ProgramDatabase(driver)
    }

    @Test
    fun createUpdateRecordLastProgramAndDeleteDevice() = runTest {
        val (driver, db) = createDatabase()
        val repo = DeviceRepository(db)

        val initialConfig = Settings(
            carrierHz = 36_000,
            rounds = 4,
            gapMs = 30,
            bitUs = 480,
            startSymbol = "1177",
        )

        val id = repo.create(
            name = "  Kitchen Sensor  ",
            photoPath = "/data/device_1.jpg",
            config = initialConfig,
        )

        val created = repo.getById(id)!!
        assertEquals("Kitchen Sensor", created.name)
        assertEquals("/data/device_1.jpg", created.photoPath)
        assertEquals(36_000, created.carrierHz)
        assertEquals(4, created.rounds)
        assertEquals(30, created.gapMs)
        assertEquals(480, created.bitUs)
        assertEquals("1177", created.startSymbol)
        assertNull(created.lastProgramId)
        assertNull(created.lastProgramName)
        assertNull(created.lastProgramUploadedAt)

        // Update name, photo, and config
        val updatedConfig = Settings(
            carrierHz = 56_000,
            rounds = 2,
            gapMs = 45,
            bitUs = 520,
            startSymbol = "5CAC",
        )
        repo.update(
            id = id,
            name = "Hallway Blinker",
            photoPath = "/data/device_2.jpg",
            config = updatedConfig,
        )
        val updated = repo.getById(id)!!
        assertEquals("Hallway Blinker", updated.name)
        assertEquals("/data/device_2.jpg", updated.photoPath)
        assertEquals(56_000, updated.carrierHz)
        assertEquals(520, updated.bitUs)
        assertEquals("5CAC", updated.startSymbol)

        // Record last uploaded program
        repo.recordLastProgram(
            id = id,
            programId = 42L,
            programName = "blink 1.0",
            uploadedAt = 1_765_600_000_000L,
        )
        val withProgram = repo.getById(id)!!
        assertEquals(42L, withProgram.lastProgramId)
        assertEquals("blink 1.0", withProgram.lastProgramName)
        assertEquals(1_765_600_000_000L, withProgram.lastProgramUploadedAt)

        // Verify list flow and deletion
        assertEquals(listOf("Hallway Blinker"), repo.devices.first().map { it.name })
        repo.delete(id)
        assertNull(repo.getById(id))
        assertTrue(repo.devices.first().isEmpty())

        driver.close()
    }

    @Test
    fun migrationFromVersion1ToVersion2CreatesDeviceTableAndPreservesPrograms() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        // Simulate existing v1 database with only the program table.
        driver.execute(
            identifier = null,
            sql = """
                CREATE TABLE program (
                    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL,
                    version TEXT NOT NULL,
                    image BLOB NOT NULL,
                    UNIQUE (name, version)
                );
            """.trimIndent(),
            parameters = 0,
        )
        driver.execute(
            identifier = null,
            sql = "INSERT INTO program (name, version, image) VALUES ('blink', '1.0', X'00');",
            parameters = 0,
        )

        assertEquals(2L, ProgramDatabase.Schema.version)
        ProgramDatabase.Schema.migrate(driver, oldVersion = 1L, newVersion = 2L)

        val db = ProgramDatabase(driver)
        val programRepo = ProgramRepository(db)
        val deviceRepo = DeviceRepository(db)

        // Existing program survived migration.
        assertEquals(1, programRepo.programs.first().size)
        assertEquals("blink", programRepo.programs.first().single().name)

        // New device table works after migration.
        val id = deviceRepo.create("Migrated Device", null, Settings())
        assertEquals("Migrated Device", deviceRepo.getById(id)?.name)

        driver.close()
    }
}
