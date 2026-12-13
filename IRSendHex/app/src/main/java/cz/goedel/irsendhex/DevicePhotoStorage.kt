package cz.goedel.irsendhex

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Manages local copies of device photos inside app-private storage so photos remain
 * accessible across app restarts without relying on temporary content URI permissions.
 */
class DevicePhotoStorage(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val photosDir: File
        get() = File(context.filesDir, PHOTOS_DIR_NAME).apply { mkdirs() }

    private val cameraCacheDir: File
        get() = File(context.cacheDir, CAMERA_CACHE_DIR_NAME).apply { mkdirs() }

    private val bitmapCache = LruCache<String, ImageBitmap>(MAX_CACHE_ENTRIES)

    /** Creates a temporary FileProvider URI for camera capture via ActivityResultContracts.TakePicture. */
    fun createCameraCaptureUri(): Uri {
        val tempFile = File(cameraCacheDir, "capture_${UUID.randomUUID()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile,
        )
    }

    /** Copies and downscales an image from a gallery or camera URI into app-private storage. */
    suspend fun importFromUri(uri: Uri): String = withContext(ioDispatcher) {
        val bitmap = decodeScaledBitmap(uri, MAX_STORED_DIMENSION_PX)
            ?: error("Unable to decode selected image")
        val targetFile = File(photosDir, "device_${UUID.randomUUID()}.jpg")
        try {
            FileOutputStream(targetFile).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    error("Unable to save device photo")
                }
            }
        } finally {
            bitmap.recycle()
        }
        targetFile.absolutePath
    }

    /** Loads a downscaled ImageBitmap for Compose display with in-memory caching. */
    suspend fun loadBitmap(path: String, maxSizePx: Int = 512): ImageBitmap? {
        val cacheKey = "$path@$maxSizePx"
        bitmapCache.get(cacheKey)?.let { return it }
        val loaded = withContext(ioDispatcher) {
            val file = File(path)
            if (!file.isFile) return@withContext null
            decodeScaledFile(file, maxSizePx)?.asImageBitmap()
        } ?: return null
        bitmapCache.put(cacheKey, loaded)
        return loaded
    }

    /** Deletes a stored photo file if it belongs to this storage directory. */
    fun deletePhoto(path: String?) {
        if (path.isNullOrBlank()) return
        val file = File(path)
        val managedDir = photosDir.canonicalFile
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return
        if (canonicalFile.parentFile == managedDir) {
            canonicalFile.delete()
        }
        evictFromCache(path)
    }

    private fun evictFromCache(path: String) {
        val snapshot = bitmapCache.snapshot()
        for (key in snapshot.keys) {
            if (key.startsWith("$path@")) {
                bitmapCache.remove(key)
            }
        }
    }

    private fun decodeScaledBitmap(uri: Uri, maxDimensionPx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                val largest = max(width, height)
                if (largest > maxDimensionPx) {
                    val scale = maxDimensionPx.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (width * scale).roundToInt().coerceAtLeast(1),
                        (height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        }
    }

    private fun decodeScaledFile(file: File, maxDimensionPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOptions)
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDimensionPx: Int): Int {
        var sample = 1
        var largest = max(width, height)
        while (largest / 2 >= maxDimensionPx) {
            largest /= 2
            sample *= 2
        }
        return sample
    }

    companion object {
        private const val PHOTOS_DIR_NAME = "device_photos"
        private const val CAMERA_CACHE_DIR_NAME = "camera_photos"
        private const val MAX_STORED_DIMENSION_PX = 1024
        private const val JPEG_QUALITY = 85
        private const val MAX_CACHE_ENTRIES = 24
    }
}
