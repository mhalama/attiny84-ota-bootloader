package cz.goedel.irsendhex

import cz.goedel.irsendhex.ir.BootProtocol
import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.HexFormatException
import cz.goedel.irsendhex.ir.IntelHex
import cz.goedel.irsendhex.ir.Page
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BootProtocolTest {
    private fun record(address: Int, type: Int, vararg data: Int): String {
        val b = listOf(data.size, address shr 8, address and 0xFF, type) + data.toList()
        return ":" + (b + (-b.sum() and 0xFF)).joinToString("") { "%02X".format(it) }
    }

    private val eof = record(0, 1)

    private fun firmware(vararg addresses: Int) =
        Firmware(addresses.map { Page(it, ByteArray(64) { i -> (i + it).toByte() }) }, 0)

    @Test
    fun crcMatchesMaximCheckValue() {
        assertEquals(0xA1, BootProtocol.crc8("123456789".toByteArray()))
    }

    @Test
    fun bodyHasHeaderDataAndZeroResidue() {
        val body = BootProtocol.body(Page(0x1CC0, ByteArray(64) { it.toByte() }), 5, true)
        assertEquals(68, body.size)
        assertArrayEquals(byteArrayOf(0x9C.toByte(), 0xC0.toByte(), 5), body.copyOf(3))
        assertEquals(0, BootProtocol.crc8(body))
    }

    @Test
    fun bitsSendHighNibbleFirstMsbFirst() {
        val bits = BootProtocol.bits(byteArrayOf(0x1F), 0x4655)
        val text = bits.joinToString("") { if (it) "1" else "0" }
        assertEquals("10".repeat(18) + "0100011001010101" + "001110" + "110100", text)
    }

    @Test
    fun patternStartsAndEndsWithCarrierForZeroBits() {
        val bits = booleanArrayOf(true, false, true, true, false, false, true)
        assertArrayEquals(intArrayOf(500, 1000, 1000), BootProtocol.pattern(bits))
    }

    @Test
    fun roundSendsPageZeroLastAndFitsAndroidLimit() {
        val messages = BootProtocol.round(firmware(0, 64, 128), 0x4655)
        assertEquals(3, messages.size)
        // Android odmítá vzory delší než 2 s
        assertTrue(messages.all { it.pattern.sum() <= it.durationUs && it.durationUs < 2_000_000 })
        assertEquals(BootProtocol.MESSAGE_BITS * 500, messages[0].durationUs)
        val slower = BootProtocol.round(firmware(0), 0x4655, 520)[0]
        assertEquals(BootProtocol.MESSAGE_BITS * 520, slower.durationUs)
        assertTrue(slower.pattern.all { it % 520 == 0 })
    }

    @Test
    fun launcherMatchesBootloader() {
        val launcher = BootProtocol.launch(0x4655)
        assertEquals(BootProtocol.LAUNCH_BITS * 500, launcher.durationUs)
        // stejné dvojice symbolů jako launch_words v bootloader.S
        val body = byteArrayOf(0xFF.toByte(), 0xB0.toByte(), 0x07, 0x53)
        val bits = BootProtocol.bits(body, 0x4655)
        val words = bits.drop(36 + 16).chunked(12) { word ->
            word.fold(0) { acc, bit -> acc * 2 + if (bit) 1 else 0 }
        }
        assertEquals(listOf(0x0D34, 0x0A4D, 0x035C, 0x0655), words)
        assertEquals(0, BootProtocol.crc8(body))
        assertArrayEquals(BootProtocol.pattern(bits), launcher.pattern)
    }

    @Test
    fun hexIsSplitIntoPaddedPages() {
        val text = listOf(record(0x003F, 0, 1, 2), record(0x0100, 0, 3), eof).joinToString("\r\n")
        val firmware = IntelHex.parse(text)
        assertEquals(listOf(0, 64, 256), firmware.pages.map { it.address })
        assertEquals(3, firmware.byteCount)
        assertEquals(1.toByte(), firmware.pages[0].data[63])
        assertEquals(2.toByte(), firmware.pages[1].data[0])
        assertEquals(0xFF.toByte(), firmware.pages[1].data[1])
    }

    @Test
    fun hexErrorsAreRejected() {
        val bad = listOf(
            record(0x1D00, 0, 1) + "\n" + eof,            // bootloader
            record(0, 4, 0, 0x81) + "\n" + record(0, 0, 1) + "\n" + eof, // EEPROM
            ":0100000001FF\n$eof",                        // kontrolní součet
            record(0, 0, 1),                              // bez konce
            record(0, 0, 1) + "\n" + record(0, 0, 2) + "\n" + eof, // překryv
            eof,                                          // prázdný
            "hello",
        )
        for (text in bad) {
            assertThrows(text, HexFormatException::class.java) { IntelHex.parse(text) }
        }
    }
}
