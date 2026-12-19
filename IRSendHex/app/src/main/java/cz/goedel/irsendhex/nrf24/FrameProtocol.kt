package cz.goedel.irsendhex.nrf24

import cz.goedel.irsendhex.ir.Firmware

/** Wire format shared with the NRF24 bootloader (nrf24/bootloader/ble.h). All fields little-endian. */
object FrameProtocol {
    /** Magic, sent as the company ID of the manufacturer specific data. */
    const val MAGIC = 0xFFFF
    const val INDEX_FINAL = 0xFFFF
    const val INDEX_ERROR = 0xFFFE
    /** "Switch to the bootloader", and the running application's answer to it. */
    const val INDEX_BOOT = 0xFFFD
    /** IDs below 256 are reserved for the 433 MHz sensors of the rfgwpico gateway. */
    const val MIN_DEVICE_ID = 0x0100
    const val BLOCK_SIZE = 16
    const val PAYLOAD_SIZE = 20
    private const val LOG_HEADER = 3

    /** Flash below the bootloader, minus the trampoline word. */
    const val MAX_IMAGE_SIZE = 0x1380 - 2
    const val DEVICE_ADDRESS = "C0:F2:4B:00:00:01"

    /** CRC-16/CCITT-FALSE */
    fun crc16(data: ByteArray, initial: Int = 0xFFFF): Int {
        var crc = initial
        for (byte in data) {
            crc = crc xor ((byte.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    private fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())

    /** [index:2][data:16][crc16:2]; the CRC also covers the magic in front of it. */
    fun payload(index: Int, data: ByteArray): ByteArray {
        require(data.size == BLOCK_SIZE)
        val body = le16(index) + data
        return body + le16(crc16(le16(MAGIC) + body))
    }

    /** All data frames followed by the final frame (length and CRC of the image). */
    fun frames(image: ByteArray): List<ByteArray> {
        val blocks = (image.size + BLOCK_SIZE - 1) / BLOCK_SIZE
        val data = List(blocks) { index -> payload(index, block(image, index * BLOCK_SIZE)) }
        val summary = le16(image.size) + le16(crc16(image))
        return data + payload(INDEX_FINAL, block(summary, 0))
    }

    /** Asks the application of the chip with this ID to switch to the bootloader. */
    fun bootCommand(deviceId: Int): ByteArray =
        payload(INDEX_BOOT, block(le16(deviceId) + "BOOT".toByteArray(), 0))

    /** A device ID written as decimal or 0x hex, 0x0100..0xFFFE (below are 433 MHz sensors); null if it is not one. */
    fun parseDeviceId(text: String): Int? {
        val trimmed = text.trim()
        val value =
            if (trimmed.startsWith("0x", ignoreCase = true)) trimmed.drop(2).toIntOrNull(16)
            else trimmed.toIntOrNull()
        return value?.takeIf { it in MIN_DEVICE_ID..0xFFFE }
    }

    /**
     * The flash image from address 0 up to the last byte that is not erased. The bootloader
     * has no use for the pages beyond it, and the chip only needs its length and CRC.
     */
    fun image(firmware: Firmware): ByteArray {
        val pages = firmware.pages
        require(pages.first().address == 0) { "The program does not contain address 0 (reset vector)." }
        val last = pages.last()
        val flash = ByteArray(last.address + last.data.size) { 0xFF.toByte() }
        for (page in pages) page.data.copyInto(flash, page.address)
        var end = flash.size
        while (end > 2 && flash[end - 1] == 0xFF.toByte()) end--
        return flash.copyOf((end + 1) and 1.inv())   // whole words
    }

    private fun block(source: ByteArray, offset: Int) = ByteArray(BLOCK_SIZE) { i ->
        if (offset + i < source.size) source[offset + i] else 0xFF.toByte()
    }

    /** Returns why the file cannot be flashed, or null when it can. */
    fun validate(image: ByteArray): String? = when {
        image.size < 2 -> "The program is empty."
        image.size > MAX_IMAGE_SIZE ->
            "The program has ${image.size} B; the NRF24 bootloader accepts at most $MAX_IMAGE_SIZE B."
        image[1].toInt() and 0xF0 != 0xC0 ->
            "The program does not start with an rjmp reset vector (not an ATtiny84 image)."
        else -> null
    }

    class LogMessage(val deviceId: Int, val text: String)

    /** A log message of a running application: ['L'][device ID:2][ASCII text]; else null. */
    fun parseLog(data: ByteArray?): LogMessage? {
        // two bytes are an ACK
        if (data == null || data.size <= LOG_HEADER || data[0] != 'L'.code.toByte()) return null
        val id = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
        val text = String(data, LOG_HEADER, data.size - LOG_HEADER, Charsets.US_ASCII)
        return LogMessage(id, text.map { if (it in ' '..'~') it else '?' }.joinToString(""))
    }

    /** Index carried by an ACK's manufacturer data, or null if it is not an ACK. */
    fun ackIndex(data: ByteArray?): Int? =
        if (data?.size == 2) (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
        else null
}
