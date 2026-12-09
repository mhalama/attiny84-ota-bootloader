package cz.goedel.irsendhex

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import cz.goedel.irsendhex.ir.IntelHex

fun interface HexFileLoader {
    fun read(uri: Uri): LoadedFile
}

class HexFileReader(
    private val contentResolver: ContentResolver,
) : HexFileLoader {
    override fun read(uri: Uri): LoadedFile {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty()
        val input = contentResolver.openInputStream(uri) ?: error("Soubor nelze otevřít")
        val text = input.bufferedReader(Charsets.US_ASCII).use { reader ->
            val buffer = CharArray(IntelHex.MAX_FILE_CHARS + 1)
            var length = 0
            while (length < buffer.size) {
                val n = reader.read(buffer, length, buffer.size - length)
                if (n < 0) break
                length += n
            }
            require(length <= IntelHex.MAX_FILE_CHARS) { "Soubor je příliš velký" }
            String(buffer, 0, length)
        }
        return LoadedFile(name, IntelHex.parse(text))
    }
}
