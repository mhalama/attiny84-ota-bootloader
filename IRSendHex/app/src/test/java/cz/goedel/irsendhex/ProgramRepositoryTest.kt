package cz.goedel.irsendhex

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import cz.goedel.irsendhex.db.ProgramDatabase
import cz.goedel.irsendhex.ir.AppInfo
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.IntelHex
import cz.goedel.irsendhex.ir.Page
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramRepositoryTest {
    /** Real compiler output of attiny/blink/blink.c. */
    private val blinkHex = listOf(
        ":1000000020C02FC02EC02DC02CC02BC02BC029C09B",
        ":1000100028C027C026C025C024C023C022C021C0BC",
        ":1000200020C0415050494E464F31626C696E6B00A2",
        ":1000300000000000000000000000312E3000000031",
        ":10004000000011241FBECFE5D2E0DEBFCDBF20E00F",
        ":10005000A0E6B0E001C01D92A736B207E1F72FD0AD",
        ":1000600043C0CECF1F920F920FB60F9211242F9341",
        ":100070003F934F935F936F937F938F939F93AF9330",
        ":10008000BF93EF93FF9380E690E0E2E8FEE00995EE",
        ":10009000882321F0F894E0E8FEE00995FF91EF91C4",
        ":1000A000BF91AF919F918F917F916F915F914F9190",
        ":1000B0003F912F910F900FBE0F901F901895B99AF6",
        ":1000C00080E690E0E1E8FEE00995789492E088B35C",
        ":1000D000892788BBFFEF20E732E0F1502040304015",
        ":0C00E000E1F700C00000F3CFF894FFCF60",
        ":00000001FF",
    ).joinToString("\n")

    private fun repository(): ProgramRepository {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ProgramDatabase.Schema.create(driver)
        return ProgramRepository(ProgramDatabase(driver))
    }

    /** A two-page program with a description starting at the given address. */
    private fun firmware(
        offset: Int,
        name: String = "test",
        version: String = "2",
        fill: Int = 0,
        addresses: List<Int> = listOf(0, 64),
    ): Firmware {
        val image = ByteArray(128) { fill.toByte() }
        ("APPINFO1" + name.padEnd(16, '\u0000') + version.padEnd(8, '\u0000'))
            .toByteArray().copyInto(image, offset)
        val pages = addresses.mapIndexed { i, a -> Page(a, image.copyOfRange(i * 64, i * 64 + 64)) }
        return Firmware(pages, image.size)
    }

    @Test
    fun appInfoIsFoundInCompiledBlink() {
        assertEquals(AppInfo("blink", "1.0"), AppInfo.find(IntelHex.parse(blinkHex)))
    }

    @Test
    fun appInfoMayCrossPageBoundaryButNotGap() {
        assertEquals(AppInfo("test", "2"), AppInfo.find(firmware(50)))
        assertNull(AppInfo.find(firmware(50, addresses = listOf(0, 128))))
    }

    @Test
    fun appInfoRejectsMissingOrBrokenDescription() {
        assertNull(AppInfo.find(Firmware(listOf(Page(0, ByteArray(64))), 64)))
        assertNull(AppInfo.find(firmware(0, name = "")))
        assertNull(AppInfo.find(firmware(0, name = "x".repeat(16))))
        assertNull(AppInfo.find(firmware(0, version = "12345678")))
    }

    @Test
    fun storedProgramLoadsWithSamePages() = runTest {
        val repository = repository()
        val original = IntelHex.parse(blinkHex)
        assertTrue(repository.save(LoadedFile("blink.hex", original)))

        val stored = repository.programs.first().single()
        assertEquals("blink", stored.name)
        assertEquals("1.0", stored.version)
        assertEquals(original.pages.size * 64L, stored.size)

        val loaded = repository.load(stored.id)!!
        assertEquals("blink 1.0", loaded.name)
        assertEquals(original.pages.map { it.address }, loaded.firmware.pages.map { it.address })
        original.pages.zip(loaded.firmware.pages).forEach { (a, b) -> assertArrayEquals(a.data, b.data) }
    }

    @Test
    fun sameNameAndVersionIsReplacedOtherVersionIsAdded() = runTest {
        val repository = repository()
        repository.save(LoadedFile("a", firmware(0, fill = 1)))
        repository.save(LoadedFile("b", firmware(0, fill = 2)))
        val only = repository.programs.first().single()
        assertEquals(2.toByte(), repository.load(only.id)!!.firmware.pages[1].data[0])

        repository.save(LoadedFile("c", firmware(0, version = "3")))
        assertEquals(listOf("2", "3"), repository.programs.first().map { it.version })
    }

    @Test
    fun programWithoutDescriptionOrWithGapIsNotStored() = runTest {
        val repository = repository()
        assertFalse(repository.save(LoadedFile("x", Firmware(listOf(Page(0, ByteArray(64))), 64))))
        assertFalse(repository.save(LoadedFile("y", firmware(0, addresses = listOf(0, 128)))))
        assertFalse(repository.save(LoadedFile("z", firmware(0, addresses = listOf(64, 128)))))
        assertTrue(repository.programs.first().isEmpty())
        assertNull(repository.load(1))
    }
}
