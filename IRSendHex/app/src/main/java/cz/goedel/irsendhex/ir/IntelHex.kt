package cz.goedel.irsendhex.ir

/** Jedna flash stránka: bajtová adresa a 64 bajtů dat. */
class Page(val address: Int, val data: ByteArray)

/** Program rozdělený na stránky, seřazené podle adresy. */
class Firmware(val pages: List<Page>, val byteCount: Int)

class HexFormatException(message: String) : Exception(message)

/**
 * Načtení Intel HEX do stránek pro bootloader (viz attiny/README.md).
 * Stránky bez jediného bajtu se neposílají, mezery uvnitř stránky se doplní 0xFF.
 */
object IntelHex {
    const val MAX_FILE_CHARS = 256 * 1024

    /** Zda řádek představuje platný koncový záznam (typ 0x01) Intel HEX. */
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
            fun fail(what: String): Nothing = throw HexFormatException("Řádek ${i + 1}: $what")

            if (eof) fail("data za koncovým záznamem")
            if (line[0] != ':') fail("není Intel HEX")
            val digits = line.substring(1)
            if (digits.length < 10 || digits.length % 2 != 0) fail("špatná délka záznamu")
            if (!digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) fail("neplatný znak")
            val b = IntArray(digits.length / 2) { digits.substring(2 * it, 2 * it + 2).toInt(16) }
            val count = b[0]
            if (b.size != count + 5) fail("délka nesouhlasí")
            if (b.sum() and 0xFF != 0) fail("špatný kontrolní součet")
            val offset = (b[1] shl 8) or b[2]

            when (val type = b[3]) {
                0x00 -> for (k in 0 until count) {
                    val address = base + offset + k
                    if (address >= BootProtocol.BOOTLOADER_START) {
                        fail(
                            "adresa 0x%X zasahuje za aplikační oblast (max. 0x%X)"
                                .format(address, BootProtocol.BOOTLOADER_START - 1)
                        )
                    }
                    val a = address.toInt()
                    val value = b[4 + k].toByte()
                    if (used.put(a, value) != null) fail("adresa 0x%X je zadaná dvakrát".format(a))
                    val start = a - a % BootProtocol.PAGE_SIZE
                    val page = pages.getOrPut(start) {
                        ByteArray(BootProtocol.PAGE_SIZE) { 0xFF.toByte() }
                    }
                    page[a - start] = value
                }

                0x01 -> eof = true

                0x02, 0x04 -> {
                    if (count != 2) fail("špatná délka rozšířené adresy")
                    val v = ((b[4] shl 8) or b[5]).toLong()
                    base = if (type == 0x02) v shl 4 else v shl 16
                }

                0x03, 0x05 -> Unit // startovací adresa se do flash nezapisuje

                else -> fail("neznámý typ záznamu $type")
            }
        }

        if (!eof) throw HexFormatException("Chybí koncový záznam, soubor je asi neúplný")
        if (pages.isEmpty()) throw HexFormatException("Soubor neobsahuje žádná data")
        return Firmware(pages.map { Page(it.key, it.value) }, used.size)
    }
}
