package cz.goedel.irsendhex.ir

/** Jedna zpráva k odvysílání. */
class Message(
    /** Střídavě doba s nosnou a bez ní v µs, začíná i končí nosnou. */
    val pattern: IntArray,
    /** Délka celé zprávy v µs včetně klidu na začátku a na konci. */
    val durationUs: Int,
)

/** Kódování zpráv pro bootloader v attiny/bootloader/bootloader.S. */
object BootProtocol {
    /** Nominální délka bitu (2000 b/s). */
    const val BIT_US = 500
    /** Preambule, START symbol a 68 bajtů po 12 bitech. */
    const val MESSAGE_BITS = 36 + 16 + 68 * 12
    const val PAGE_SIZE = 64
    const val BOOTLOADER_START = 0x1D00
    const val DEFAULT_START_SYMBOL = 0x4655
    val PREDEFINED_START_SYMBOLS = listOf(
        "4655", "1177", "1C97", "28BB", "345B", "44EB", "519B", "5CAC", "68C7",
    )

    /** Kolikrát se před programem pošle zavaděč. */
    const val LAUNCH_REPEATS = 3
    /** Čekání po zavaděči: bootloader po startu asi 3,75 s bliká a teprve pak přijímá. */
    const val LAUNCH_WAIT_MS = 2200
    /** Preambule, START symbol a 4 bajty zavaděče. */
    const val LAUNCH_BITS = 36 + 16 + 4 * 12

    /** Bajty zavaděče, poslední je CRC. Musí odpovídat launch_words v bootloader.S. */
    private val LAUNCH_BODY = byteArrayOf(0xFF.toByte(), 0xB0.toByte(), 0x07, 0x53)

    private const val FIRST_MESSAGE_FLAG = 0x80
    private const val PREAMBLE_PAIRS = 18

    /** Kódování 4b -> 6b z RadioHead. */
    private val SYMBOLS = intArrayOf(
        0x0D, 0x0E, 0x13, 0x15, 0x16, 0x19, 0x1A, 0x1C,
        0x23, 0x25, 0x26, 0x29, 0x2A, 0x2C, 0x32, 0x34,
    )

    /** CRC-8/Maxim, reflektovaný polynom 0x8C, počáteční hodnota 0. */
    fun crc8(data: ByteArray): Int {
        var crc = 0
        for (byte in data) {
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) (crc ushr 1) xor 0x8C else crc ushr 1
            }
        }
        return crc
    }

    /** Tělo zprávy: ZH, ZL, index, 64 bajtů dat, CRC. */
    fun body(page: Page, index: Int, first: Boolean): ByteArray {
        require(page.data.size == PAGE_SIZE)
        require(page.address % PAGE_SIZE == 0 && page.address in 0 until BOOTLOADER_START)
        require(index in 1..255)
        val zh = (page.address shr 8) or (if (first) FIRST_MESSAGE_FLAG else 0)
        val head = byteArrayOf(zh.toByte(), page.address.toByte(), index.toByte()) + page.data
        return head + crc8(head).toByte()
    }

    /** Bity v pořadí vysílání; true = úroveň H na pinu přijímače. */
    fun bits(body: ByteArray, startSymbol: Int): BooleanArray {
        val out = ArrayList<Boolean>(PREAMBLE_PAIRS * 2 + 16 + body.size * 12)
        fun put(value: Int, width: Int) {
            for (i in width - 1 downTo 0) out.add((value shr i) and 1 != 0)
        }
        repeat(PREAMBLE_PAIRS) { put(0b10, 2) }
        put(startSymbol, 16)
        for (byte in body) {
            val v = byte.toInt() and 0xFF
            put(SYMBOLS[v shr 4], 6)   // nejdřív horní nibble (opačně než RH_ASK)
            put(SYMBOLS[v and 0x0F], 6)
        }
        return out.toBooleanArray()
    }

    /**
     * Převod bitů na vzor pro ConsumerIrManager. Přijímač typu TSOP má výstup
     * invertovaný: nosná = L = bit 0, klid = H = bit 1. Klid před první a za
     * poslední nosnou se do vzoru nedává, linka je v něm i tak.
     */
    fun pattern(bits: BooleanArray, bitUs: Int = BIT_US): IntArray {
        val out = ArrayList<Int>()
        var i = bits.indexOfFirst { !it }
        if (i < 0) return IntArray(0)
        while (i < bits.size) {
            var j = i + 1
            while (j < bits.size && bits[j] == bits[i]) j++
            out.add((j - i) * bitUs)
            i = j
        }
        if (out.size % 2 == 0) out.removeAt(out.lastIndex)
        return out.toIntArray()
    }

    /**
     * Zavaděč: zpráva, po které běžící aplikace spustí bootloader. Už běžící
     * bootloader ji zahodí, takže ji lze poslat vždy.
     */
    fun launch(startSymbol: Int, bitUs: Int = BIT_US): Message =
        message(bits(LAUNCH_BODY, startSymbol), bitUs)

    private fun message(bits: BooleanArray, bitUs: Int) =
        Message(pattern(bits, bitUs), bits.size * bitUs)

    /**
     * Zprávy jednoho kola v pořadí vysílání. Stránka na adrese 0 jde poslední:
     * dokud není zapsaná, vede na čipu bez aplikace reset zpět do bootloaderu.
     */
    fun round(firmware: Firmware, startSymbol: Int, bitUs: Int = BIT_US): List<Message> {
        val ordered = firmware.pages.sortedBy { if (it.address == 0) Int.MAX_VALUE else it.address }
        return ordered.mapIndexed { i, page ->
            message(bits(body(page, ordered.size - i, i == 0), startSymbol), bitUs)
        }
    }
}
