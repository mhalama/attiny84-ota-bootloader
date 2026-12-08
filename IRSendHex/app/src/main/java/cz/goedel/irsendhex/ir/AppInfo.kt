package cz.goedel.irsendhex.ir

/** Popis programu uložený v jeho flash obrazu (struct app_info v blink.c). */
data class AppInfo(val name: String, val version: String) {
    companion object {
        private val MAGIC = "APPINFO1".toByteArray(Charsets.US_ASCII)
        private const val NAME_SIZE = 16
        private const val VERSION_SIZE = 8

        /** První platný popis v programu, nebo null, pokud žádný nemá. */
        fun find(firmware: Firmware): AppInfo? {
            // popis může ležet přes hranici stránek, proto se spojí sousední stránky
            val runs = mutableListOf<MutableList<Page>>()
            for (page in firmware.pages) {
                val last = runs.lastOrNull()
                if (last != null && last.last().address + last.last().data.size == page.address) {
                    last.add(page)
                } else {
                    runs.add(mutableListOf(page))
                }
            }
            return runs.firstNotNullOfOrNull { run ->
                find(run.fold(ByteArray(0)) { bytes, page -> bytes + page.data })
            }
        }

        private fun find(image: ByteArray): AppInfo? {
            val size = MAGIC.size + NAME_SIZE + VERSION_SIZE
            for (start in 0..image.size - size) {
                if (!MAGIC.indices.all { image[start + it] == MAGIC[it] }) continue
                val name = text(image, start + MAGIC.size, NAME_SIZE)
                val version = text(image, start + MAGIC.size + NAME_SIZE, VERSION_SIZE)
                if (!name.isNullOrEmpty() && version != null) return AppInfo(name, version)
            }
            return null
        }

        /** Nulou ukončený tisknutelný ASCII text v poli dané délky. */
        private fun text(image: ByteArray, from: Int, size: Int): String? {
            val field = image.copyOfRange(from, from + size)
            val end = field.indexOf(0)
            if (end < 0 || (0 until end).any { field[it] !in 0x20..0x7E }) return null
            return String(field, 0, end, Charsets.US_ASCII)
        }
    }
}
