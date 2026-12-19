package cz.goedel.irsendhex.nrf24

import cz.goedel.irsendhex.ir.Firmware
import cz.goedel.irsendhex.ir.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProtocolTest {
    /** The same golden bytes that tests/test_bootloader.py feeds to the C decoder. */
    private val vectors = File("../../nrf24/tests/vectors.txt").readLines()
        .associate { it.substringBefore(' ') to it.substringAfter(' ') }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private val image = vectors.getValue("image").chunked(2)
        .map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun framesMatchTheBootloaderVectors() {
        val frames = FrameProtocol.frames(image)
        assertEquals(vectors.keys.count { it.startsWith("frame") }, frames.size)
        frames.forEachIndexed { i, frame ->
            assertEquals(FrameProtocol.PAYLOAD_SIZE, frame.size)
            assertEquals(vectors.getValue("frame$i"), hex(frame))
        }
        assertEquals(
            vectors.getValue("crc16check"),
            "%04x".format(FrameProtocol.crc16("123456789".toByteArray())),
        )
    }

    @Test
    fun bootCommandMatchesTheVector() {
        assertEquals(vectors.getValue("boot1234"), hex(FrameProtocol.bootCommand(0x1234)))
    }

    @Test
    fun deviceId() {
        assertEquals(300, FrameProtocol.parseDeviceId(" 300 "))
        assertEquals(0x012A, FrameProtocol.parseDeviceId("0x012A"))
        for (bad in listOf("", "0", "1", "255", "0x00FF", "0xFFFF", "65535", "-1", "abc")) {
            assertNull(bad, FrameProtocol.parseDeviceId(bad))
        }
    }

    @Test
    fun imageComesFromTheHexPagesWithoutTheErasedTail() {
        val page = ByteArray(64) { 0xFF.toByte() }
        byteArrayOf(0x00, 0xC0.toByte(), 1, 2, 3).copyInto(page)
        val second = ByteArray(64) { 0xFF.toByte() }
        second[0] = 7
        val firmware = Firmware(listOf(Page(0, page), Page(128, second)), byteCount = 6)
        val flash = FrameProtocol.image(firmware)
        assertEquals(128 + 2, flash.size) // up to the last used byte, rounded up to a word
        assertEquals(7, flash[128].toInt())
        assertEquals(1, flash[2].toInt())
        assertEquals(0xFF, flash[100].toInt() and 0xFF)
        assertNull(FrameProtocol.validate(flash))

        val odd = Firmware(listOf(Page(0, page.copyOf().also { it[5] = 9 })), byteCount = 6)
        assertEquals(6, FrameProtocol.image(odd).size)

        try {
            FrameProtocol.image(Firmware(listOf(Page(64, page)), byteCount = 5))
            throw AssertionError("a program without address 0 must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!, "address 0" in e.message!!)
        }
    }

    @Test
    fun validation() {
        assertNull(FrameProtocol.validate(image))
        assertNotNull(FrameProtocol.validate(ByteArray(0)))
        assertNotNull(FrameProtocol.validate(ByteArray(32)))
        val big = ByteArray(FrameProtocol.MAX_IMAGE_SIZE + 1).also { it[1] = 0xC0.toByte() }
        assertNotNull(FrameProtocol.validate(big))
    }

    @Test
    fun transferAdvancesOnlyOnTheMatchingAck() {
        val transfer = Transfer(image, 0)
        assertEquals(Transfer.Event.IGNORED, transfer.onAck(1, 10))
        for (i in 0 until transfer.blockCount) {
            assertEquals(Transfer.Event.NEXT, transfer.onAck(i, 100L * i))
            assertEquals(Transfer.Event.IGNORED, transfer.onAck(i, 100L * i + 1))
        }
        assertEquals(Transfer.Event.DONE, transfer.onAck(FrameProtocol.INDEX_FINAL, 1000))
    }

    @Test
    fun transferRetriesAndGivesUp() {
        val transfer = Transfer(image, 0)
        transfer.onAck(0, 0)
        assertEquals(Transfer.Tick.WAIT, transfer.onTick(500))
        assertEquals(Transfer.Tick.RETRY, transfer.onTick(Transfer.RETRY_MS))
        assertEquals(1, transfer.retries)
        assertEquals(Transfer.Tick.GIVE_UP, transfer.onTick(Transfer.STALL_MS))
    }
}
