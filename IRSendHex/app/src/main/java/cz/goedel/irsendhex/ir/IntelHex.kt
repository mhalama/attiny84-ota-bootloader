package cz.goedel.irsendhex.ir

/** One flash page: byte address and 64 bytes of data. */
class Page(val address: Int, val data: ByteArray)

/** A program split into pages, sorted by address. */
class Firmware(val pages: List<Page>, val byteCount: Int)

class HexFormatException(message: String) : Exception(message)

/**
 * Loads Intel HEX into pages for the bootloader (see attiny/README.md).
 * Pages without a single byte are not sent, gaps inside a page are filled with 0xFF.
 */
object IntelHex {
    const val MAX_FILE_CHARS = 256 * 1024

    /** Whether the line is a valid Intel HEX end-of-file record (type 0x01). */
    fun isEofRecord(rawLine: String): Boolean {
        val line = rawLine.trim()
        if (line.length < 11 || line[0] != ':') return false
        val digits = line.substring(1)
        if (digits.length % 2 != 0) return false
        if (!digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return false
        val b = IntArray(digits.length / 2) { digits.substring(2 * it, 2 * it + 2).toInt(16) }
        val count = b[0]
        return b.size == count + 5 && (b.sum() and 0xFF) == 0 && b[3] == 0x01
    }

    fun parse(text: String): Firmware {
        val pages = sortedMapOf<Int, ByteArray>()
        val used = HashMap<Int, Byte>()
        var base = 0L
        var eof = false

        for ((i, raw) in text.lineSequence().withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            fun fail(what: String): Nothing = throw HexFormatException("Line ${i + 1}: $what")

            if (eof) fail("data after the end-of-file record")
            if (line[0] != ':') fail("not Intel HEX")
            val digits = line.substring(1)
            if (digits.length < 10 || digits.length % 2 != 0) fail("wrong record length")
            if (!digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) fail("invalid character")
            val b = IntArray(digits.length / 2) { digits.substring(2 * it, 2 * it + 2).toInt(16) }
            val count = b[0]
            if (b.size != count + 5) fail("length mismatch")
            if (b.sum() and 0xFF != 0) fail("wrong checksum")
            val offset = (b[1] shl 8) or b[2]

            when (val type = b[3]) {
                0x00 -> for (k in 0 until count) {
                    val address = base + offset + k
                    if (address >= BootProtocol.BOOTLOADER_START) {
                        fail(
                            "address 0x%X is beyond the application area (max. 0x%X)"
                                .format(address, BootProtocol.BOOTLOADER_START - 1)
                        )
                    }
                    val a = address.toInt()
                    val value = b[4 + k].toByte()
                    if (used.put(a, value) != null) fail("address 0x%X is specified twice".format(a))
                    val start = a - a % BootProtocol.PAGE_SIZE
                    val page = pages.getOrPut(start) {
                        ByteArray(BootProtocol.PAGE_SIZE) { 0xFF.toByte() }
                    }
                    page[a - start] = value
                }

                0x01 -> eof = true

                0x02, 0x04 -> {
                    if (count != 2) fail("wrong extended address length")
                    val v = ((b[4] shl 8) or b[5]).toLong()
                    base = if (type == 0x02) v shl 4 else v shl 16
                }

                0x03, 0x05 -> Unit // the start address is not written to flash

                else -> fail("unknown record type $type")
            }
        }

        if (!eof) throw HexFormatException("Missing end-of-file record, the file is probably incomplete")
        if (pages.isEmpty()) throw HexFormatException("The file contains no data")
        return Firmware(pages.map { Page(it.key, it.value) }, used.size)
    }
}
