package id.obscura.plugin.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

enum class MediaFormat(val label: String, val ext: String, val mime: String) {
    JPG("JPG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png"),
    WEBP("WebP", "webp", "image/webp"),
}

enum class MediaQuality(val label: String, val value: Int) {
    HIGH("Tajam (92%)", 92),
    BALANCED("Seimbang (80%)", 80),
    COMPACT("Ringkas (65%)", 65),
}

enum class MediaMaxEdge(val label: String, val maxPx: Int) {
    ORIGINAL("Asli", 0),
    HD_1920("1920 px", 1920),
    MEDIUM_1280("1280 px", 1280),
}

object MediaEngine {

    /**
     * Re-encodes each selected image into fresh pixels (stripping 100% of EXIF/GPS metadata),
     * optionally resizing to [maxEdge] and converting to [format].
     */
    suspend fun processBatch(
        context: Context,
        uris: List<Uri>,
        format: MediaFormat,
        quality: MediaQuality,
        maxEdge: MediaMaxEdge,
        outputDir: File,
    ): Result<List<File>> = withContext(Dispatchers.IO) {
        runCatching {
            require(uris.isNotEmpty()) { "No images selected" }
            outputDir.mkdirs()
            val results = ArrayList<File>(uris.size)
            val compressFmt = resolveCompressFormat(format)

            uris.forEachIndexed { idx, uri ->
                val bmp = decodeCleanSoftwareBitmap(context, uri, maxEdge.maxPx)
                    ?: error("Unable to decode image #${idx + 1}")
                try {
                    val outFile = File(
                        outputDir,
                        String.format(Locale.US, "Obscura_Clean_%02d_%d.%s", idx + 1, System.currentTimeMillis() % 10000, format.ext),
                    )
                    FileOutputStream(outFile).use { out ->
                        if (!bmp.compress(compressFmt, quality.value, out)) {
                            error("Compression failed for image #${idx + 1}")
                        }
                        out.flush()
                    }
                    results.add(outFile)
                } finally {
                    bmp.recycle()
                }
            }
            results
        }
    }

    private fun resolveCompressFormat(format: MediaFormat): Bitmap.CompressFormat = when (format) {
        MediaFormat.JPG -> Bitmap.CompressFormat.JPEG
        MediaFormat.PNG -> Bitmap.CompressFormat.PNG
        MediaFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
    }

    private fun decodeCleanSoftwareBitmap(context: Context, uri: Uri, maxEdgePx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (maxEdgePx > 0 && longest > maxEdgePx) {
                        val scale = maxEdgePx.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            max(1, (info.size.width * scale).roundToInt()),
                            max(1, (info.size.height * scale).roundToInt()),
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        if (maxEdgePx <= 0 || max(raw.width, raw.height) <= maxEdgePx) return raw
        val scale = maxEdgePx.toFloat() / max(raw.width, raw.height).toFloat()
        val scaled = Bitmap.createScaledBitmap(raw, max(1, (raw.width * scale).roundToInt()), max(1, (raw.height * scale).roundToInt()), true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    suspend fun saveToPublicPictures(context: Context, files: List<File>, mime: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("Requires Android 10+")
                val resolver = context.contentResolver
                var saved = 0
                for (file in files) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Obscura")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                        ?: continue
                    try {
                        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                        saved++
                    } catch (t: Throwable) {
                        resolver.delete(uri, null, null)
                    }
                }
                saved
            }
        }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }
}
