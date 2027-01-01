package id.obscura.plugin.inspector

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

data class InspectionReport(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val sha1: String,
    val md5: String,
    val hasGpsWarning: Boolean,
    val details: List<Pair<String, String>>,
) {
    fun toReadableText(): String = buildString {
        appendLine("Nama     : $displayName")
        appendLine("Tipe     : $mimeType")
        appendLine("Ukuran   : ${formatSize(sizeBytes)} ($sizeBytes B)")
        appendLine("SHA-256  : $sha256")
        appendLine("SHA-1    : $sha1")
        appendLine("MD5      : $md5")
        if (details.isNotEmpty()) {
            appendLine()
            details.forEach { (k, v) ->
                appendLine("$k : $v")
            }
        }
    }.trim()

    companion object {
        fun formatSize(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            return String.format(Locale.US, "%.2f MB", kb / 1024.0)
        }
    }
}

/**
 * Zero-dependency file inspector: computes SHA-256 / SHA-1 / MD5, inspects
 * image EXIF & GPS tags, and reads PDF structure & metadata offline.
 */
object InspectorEngine {

    suspend fun inspect(context: Context, uri: Uri): Result<InspectionReport> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "berkas"
            var queriedSize = -1L

            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                        if (!c.isNull(1)) queriedSize = c.getLong(1)
                    }
                }

            val sha256 = MessageDigest.getInstance("SHA-256")
            val sha1 = MessageDigest.getInstance("SHA-1")
            val md5 = MessageDigest.getInstance("MD5")

            var totalBytes = 0L
            val headBytes = ByteArray(16 * 1024)
            var headLen = 0
            val tailRing = ByteArray(16 * 1024)
            var tailLen = 0

            val input = resolver.openInputStream(uri) ?: error("Tidak dapat membuka berkas")
            input.use { stream ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    sha256.update(buf, 0, read)
                    sha1.update(buf, 0, read)
                    md5.update(buf, 0, read)
                    if (headLen < headBytes.size) {
                        val copy = minOf(read, headBytes.size - headLen)
                        System.arraycopy(buf, 0, headBytes, headLen, copy)
                        headLen += copy
                    }
                    if (read >= tailRing.size) {
                        System.arraycopy(buf, read - tailRing.size, tailRing, 0, tailRing.size)
                        tailLen = tailRing.size
                    } else {
                        val keep = minOf(tailLen, tailRing.size - read)
                        if (keep > 0) {
                            System.arraycopy(tailRing, tailLen - keep, tailRing, 0, keep)
                        }
                        System.arraycopy(buf, 0, tailRing, keep, read)
                        tailLen = keep + read
                    }
                    totalBytes += read
                }
            }

            val details = mutableListOf<Pair<String, String>>()
            var hasGps = false

            if (mime.startsWith("image/") || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) || name.endsWith(".png", true)) {
                inspectImage(context, uri, details)?.let { gpsFound -> hasGps = gpsFound }
            }
            if (mime == "application/pdf" || name.endsWith(".pdf", true)) {
                inspectPdf(context, uri, headBytes, headLen, tailRing, tailLen, details)
            }

            InspectionReport(
                displayName = name,
                mimeType = mime,
                sizeBytes = if (totalBytes > 0L) totalBytes else queriedSize.coerceAtLeast(0L),
                sha256 = sha256.digest().toHex(),
                sha1 = sha1.digest().toHex(),
                md5 = md5.digest().toHex(),
                hasGpsWarning = hasGps,
                details = details,
            )
        }
    }

    private fun inspectImage(
        context: Context,
        uri: Uri,
        details: MutableList<Pair<String, String>>,
    ): Boolean? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            details.add("Resolusi" to "${bounds.outWidth} × ${bounds.outHeight} px")
        }

        var hasGps = false
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val make = exif.getAttribute(ExifInterface.TAG_MAKE).orEmpty().trim()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL).orEmpty().trim()
            val camera = listOf(make, model).filter { it.isNotEmpty() }.joinToString(" ")
            if (camera.isNotEmpty()) details.add("Kamera" to camera)

            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?.takeIf { it.isNotBlank() }
                ?.let { details.add("Waktu Foto" to it) }

            exif.getAttribute(ExifInterface.TAG_SOFTWARE)
                ?.takeIf { it.isNotBlank() }
                ?.let { details.add("Perangkat Lunak" to it) }

            val latLong = FloatArray(2)
            @Suppress("DEPRECATION")
            val gotGps = exif.getLatLong(latLong)
            if (gotGps) {
                hasGps = true
                details.add(
                    "Lokasi GPS" to String.format(Locale.US, "ADA! %.5f, %.5f", latLong[0], latLong[1]),
                )
            } else {
                details.add("Lokasi GPS" to "Bersih (tidak ada koordinat GPS)")
            }
        }
        hasGps
    }.getOrNull()

    private fun inspectPdf(
        context: Context,
        uri: Uri,
        head: ByteArray,
        headLen: Int,
        tail: ByteArray,
        tailLen: Int,
        details: MutableList<Pair<String, String>>,
    ) {
        val headerStr = String(head, 0, headLen.coerceAtMost(32), Charsets.ISO_8859_1)
        Regex("%PDF-([0-9.]+)").find(headerStr)?.groupValues?.getOrNull(1)?.let {
            details.add("Versi PDF" to "PDF $it")
        }

        // Open via PdfRenderer for exact page count & page 1 dimensions
        runCatching {
            val tmp = File(context.cacheDir, "inspect_tmp.pdf")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                android.os.ParcelFileDescriptor.open(tmp, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        details.add("Jumlah Halaman" to "${renderer.pageCount} halaman")
                        if (renderer.pageCount > 0) {
                            renderer.openPage(0).use { p ->
                                val wMm = (p.width * 25.4f / 72f).toInt()
                                val hMm = (p.height * 25.4f / 72f).toInt()
                                details.add("Ukuran Hal. 1" to "${p.width}×${p.height} pt (~${wMm}×${hMm} mm)")
                            }
                        }
                    }
                }
            } finally {
                tmp.delete()
            }
        }

        // Lightweight Info dictionary scan across head & tail bytes
        val sample = String(head, 0, headLen, Charsets.ISO_8859_1) + "\n" +
            String(tail, 0, tailLen, Charsets.ISO_8859_1)
        listOf(
            "Title" to "Judul PDF",
            "Author" to "Penulis",
            "Creator" to "Pembuat",
            "Producer" to "Producer",
            "CreationDate" to "Tanggal Buat",
        ).forEach { (key, label) ->
            Regex("/$key\\s*\\(([^)\\r\\n]{1,120})\\)").find(sample)?.groupValues?.getOrNull(1)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { details.add(label to it) }
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { "%02x".format(it.toInt() and 0xFF) }
}
