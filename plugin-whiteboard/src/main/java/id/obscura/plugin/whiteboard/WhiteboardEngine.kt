package id.obscura.plugin.whiteboard

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfDocument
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
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class WhiteboardPreset(val label: String) {
    WHITEBOARD_COLOR("Papan Tulis"),
    INK_NOTES("Catatan Tinta"),
    CLEAN_BW("Hitam-Putih"),
}

/**
 * Illumination normalization (shadow removal) + marker/ink contrast enhancement
 * for whiteboard photos and crumpled handwritten notes, 100% on-device with zero native libs.
 */
object WhiteboardEngine {

    suspend fun previewFirst(
        context: Context,
        uri: Uri,
        preset: WhiteboardPreset,
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val src = decodeSoftwareBitmap(context, uri, maxEdge = 900) ?: return@runCatching null
            try {
                enhanceBitmap(src, preset)
            } finally {
                src.recycle()
            }
        }.getOrNull()
    }

    suspend fun processToPdf(
        context: Context,
        uris: List<Uri>,
        preset: WhiteboardPreset,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(uris.isNotEmpty()) { "Pilih minimal 1 foto" }
            outputFile.parentFile?.mkdirs()
            val temp = File(outputFile.parentFile, "${outputFile.name}.tmp")
            val pdf = PdfDocument()
            try {
                var pageNum = 0
                uris.forEach { uri ->
                    val raw = decodeSoftwareBitmap(context, uri, maxEdge = 2000) ?: return@forEach
                    val clean = try {
                        enhanceBitmap(raw, preset)
                    } finally {
                        raw.recycle()
                    }
                    try {
                        val pageW = 595
                        val pageH = ((clean.height.toFloat() / max(1, clean.width)) * pageW)
                            .roundToInt()
                            .coerceIn(320, 1200)
                        val info = PdfDocument.PageInfo.Builder(pageW, pageH, ++pageNum).create()
                        val page = pdf.startPage(info)
                        val canvas = page.canvas
                        canvas.drawColor(Color.WHITE)
                        val dst = android.graphics.Rect(0, 0, pageW, pageH)
                        canvas.drawBitmap(clean, null, dst, null)
                        pdf.finishPage(page)
                    } finally {
                        clean.recycle()
                    }
                }
                if (pageNum == 0) error("Tidak ada foto yang dapat dibaca")
                FileOutputStream(temp).use { out ->
                    pdf.writeTo(out)
                    out.fd.sync()
                }
                if (outputFile.exists()) outputFile.delete()
                if (!temp.renameTo(outputFile)) {
                    temp.copyTo(outputFile, overwrite = true)
                    temp.delete()
                }
                outputFile
            } catch (t: Throwable) {
                temp.delete()
                throw t
            } finally {
                pdf.close()
            }
        }
    }

    suspend fun processToJpgs(
        context: Context,
        uris: List<Uri>,
        preset: WhiteboardPreset,
        outputDir: File,
    ): Result<List<File>> = withContext(Dispatchers.IO) {
        runCatching {
            require(uris.isNotEmpty()) { "Pilih minimal 1 foto" }
            outputDir.mkdirs()
            val outFiles = mutableListOf<File>()
            uris.forEachIndexed { idx, uri ->
                val raw = decodeSoftwareBitmap(context, uri, maxEdge = 2000) ?: return@forEachIndexed
                val clean = try {
                    enhanceBitmap(raw, preset)
                } finally {
                    raw.recycle()
                }
                try {
                    val f = File(
                        outputDir,
                        String.format(Locale.US, "Obscura_Board_%02d_%d.jpg", idx + 1, System.currentTimeMillis() % 10000),
                    )
                    FileOutputStream(f).use { out ->
                        clean.compress(Bitmap.CompressFormat.JPEG, 92, out)
                        out.flush()
                    }
                    outFiles.add(f)
                } finally {
                    clean.recycle()
                }
            }
            if (outFiles.isEmpty()) error("Tidak ada foto yang dapat dibaca")
            outFiles
        }
    }

    suspend fun saveJpgsToGallery(context: Context, files: List<File>): Int = withContext(Dispatchers.IO) {
        var saved = 0
        for (file in files) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Obscura")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@runCatching
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                saved++
            }
        }
        saved
    }

    /**
     * Estimates uneven illumination by downsampling & dilating bright regions,
     * then divides the original image by the smooth background map.
     */
    private fun enhanceBitmap(src: Bitmap, preset: WhiteboardPreset): Bitmap {
        val w = src.width
        val h = src.height
        val smallW = (w / 24).coerceIn(12, 64)
        val smallH = (h / 24).coerceIn(12, 64)

        val tiny = Bitmap.createScaledBitmap(src, smallW, smallH, true)
        val tinyPixels = IntArray(smallW * smallH)
        tiny.getPixels(tinyPixels, 0, smallW, 0, 0, smallW, smallH)

        // 3x3 morphological max filter on tiny map to ignore dark marker strokes when estimating board background
        val dilated = IntArray(smallW * smallH)
        for (y in 0 until smallH) {
            for (x in 0 until smallW) {
                var maxR = 40
                var maxG = 40
                var maxB = 40
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, smallH - 1)
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, smallW - 1)
                        val c = tinyPixels[ny * smallW + nx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        if (r > maxR) maxR = r
                        if (g > maxG) maxG = g
                        if (b > maxB) maxB = b
                    }
                }
                dilated[y * smallW + x] = Color.rgb(maxR, maxG, maxB)
            }
        }
        tiny.setPixels(dilated, 0, smallW, 0, 0, smallW, smallH)
        val bgMap = Bitmap.createScaledBitmap(tiny, w, h, true)
        tiny.recycle()

        val srcPixels = IntArray(w * h)
        val bgPixels = IntArray(w * h)
        src.getPixels(srcPixels, 0, w, 0, 0, w, h)
        bgMap.getPixels(bgPixels, 0, w, 0, 0, w, h)
        bgMap.recycle()

        val outPixels = IntArray(w * h)
        val gamma = when (preset) {
            WhiteboardPreset.WHITEBOARD_COLOR -> 1.65
            WhiteboardPreset.INK_NOTES -> 2.15
            WhiteboardPreset.CLEAN_BW -> 2.35
        }
        val whiteClip = when (preset) {
            WhiteboardPreset.WHITEBOARD_COLOR -> 0.90f
            WhiteboardPreset.INK_NOTES -> 0.87f
            WhiteboardPreset.CLEAN_BW -> 0.84f
        }

        for (i in srcPixels.indices) {
            val sp = srcPixels[i]
            val bp = bgPixels[i]
            val sr = (sp shr 16) and 0xFF
            val sg = (sp shr 8) and 0xFF
            val sb = sp and 0xFF
            val br = max(32, (bp shr 16) and 0xFF)
            val bg = max(32, (bp shr 8) and 0xFF)
            val bb = max(32, bp and 0xFF)

            var nr = min(1f, sr.toFloat() / br.toFloat())
            var ng = min(1f, sg.toFloat() / bg.toFloat())
            var nb = min(1f, sb.toFloat() / bb.toFloat())

            nr = if (nr >= whiteClip) 1f else (nr / whiteClip).toDouble().pow(gamma).toFloat()
            ng = if (ng >= whiteClip) 1f else (ng / whiteClip).toDouble().pow(gamma).toFloat()
            nb = if (nb >= whiteClip) 1f else (nb / whiteClip).toDouble().pow(gamma).toFloat()

            if (preset == WhiteboardPreset.CLEAN_BW) {
                val lum = 0.299f * nr + 0.587f * ng + 0.114f * nb
                val v = if (lum > 0.72f) 255 else (lum * 220f).roundToInt().coerceIn(0, 255)
                outPixels[i] = Color.rgb(v, v, v)
            } else {
                val rr = (nr * 255f).roundToInt().coerceIn(0, 255)
                val gg = (ng * 255f).roundToInt().coerceIn(0, 255)
                val bbOut = (nb * 255f).roundToInt().coerceIn(0, 255)
                outPixels[i] = Color.rgb(rr, gg, bbOut)
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    private fun decodeSoftwareBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxEdge) {
                        val scale = maxEdge.toFloat() / longest.toFloat()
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
        val longest = max(raw.width, raw.height)
        if (longest <= maxEdge) return raw
        val scale = maxEdge.toFloat() / longest.toFloat()
        val scaled = Bitmap.createScaledBitmap(raw, max(1, (raw.width * scale).roundToInt()), max(1, (raw.height * scale).roundToInt()), true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }
}
