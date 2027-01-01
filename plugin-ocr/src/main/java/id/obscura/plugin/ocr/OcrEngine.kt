package id.obscura.plugin.ocr

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

enum class OcrInputKind {
    IMAGE,
    PDF,
}

object OcrEngine {
    @Volatile
    private var pdfBoxReady = false

    private fun ensurePdfBox(context: Context) {
        if (!pdfBoxReady) {
            synchronized(this) {
                if (!pdfBoxReady) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxReady = true
                }
            }
        }
    }

    fun readDisplayName(context: Context, uri: Uri): String {
        val fromCursor = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return fromCursor?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "dokumen"
    }

    suspend fun extractText(
        context: Context,
        uri: Uri,
        kind: OcrInputKind,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                when (kind) {
                    OcrInputKind.IMAGE -> {
                        val bmp = decodeScaledBitmap(context, uri, maxDim = 2048)
                            ?: error("Unable to decode image")
                        try {
                            recognizeBitmap(recognizer, bmp).text.trim()
                        } finally {
                            bmp.recycle()
                        }
                    }

                    OcrInputKind.PDF -> {
                        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                            ?: error("Unable to open PDF")
                        val builder = StringBuilder()
                        pfd.use { descriptor ->
                            PdfRenderer(descriptor).use { renderer ->
                                val total = renderer.pageCount
                                for (i in 0 until total) {
                                    renderer.openPage(i).use { page ->
                                        val bmp = renderPdfPageBitmap(page, targetWidth = 1440)
                                        val pageText = try {
                                            recognizeBitmap(recognizer, bmp).text.trim()
                                        } finally {
                                            bmp.recycle()
                                        }
                                        if (pageText.isNotEmpty()) {
                                            if (builder.isNotEmpty()) {
                                                builder.append("\n\n--- Halaman ${i + 1} ---\n\n")
                                            }
                                            builder.append(pageText)
                                        }
                                    }
                                }
                            }
                        }
                        builder.toString().trim()
                    }
                }
            } finally {
                recognizer.close()
            }
        }
    }

    /**
     * Creates a Searchable PDF by drawing each rasterized page and overlaying an
     * invisible selectable text layer ([RenderingMode.NEITHER]) at OCR bounding boxes.
     */
    suspend fun createSearchablePdf(
        context: Context,
        uri: Uri,
        kind: OcrInputKind,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensurePdfBox(context)
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

            try {
                PDDocument().use { outDoc ->
                    when (kind) {
                        OcrInputKind.IMAGE -> {
                            val bmp = decodeScaledBitmap(context, uri, maxDim = 2048)
                                ?: error("Unable to decode image")
                            try {
                                val recognized = recognizeBitmap(recognizer, bmp)
                                appendSearchablePage(outDoc, bmp, recognized)
                            } finally {
                                bmp.recycle()
                            }
                        }

                        OcrInputKind.PDF -> {
                            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                                ?: error("Unable to open PDF")
                            pfd.use { descriptor ->
                                PdfRenderer(descriptor).use { renderer ->
                                    for (i in 0 until renderer.pageCount) {
                                        renderer.openPage(i).use { page ->
                                            val bmp = renderPdfPageBitmap(page, targetWidth = 1440)
                                            try {
                                                val recognized = recognizeBitmap(recognizer, bmp)
                                                appendSearchablePage(outDoc, bmp, recognized)
                                            } finally {
                                                bmp.recycle()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    outDoc.save(tempFile)
                }
                if (outputFile.exists()) outputFile.delete()
                if (!tempFile.renameTo(outputFile)) {
                    tempFile.copyTo(outputFile, overwrite = true)
                    tempFile.delete()
                }
                outputFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            } finally {
                recognizer.close()
            }
        }
    }

    private fun appendSearchablePage(outDoc: PDDocument, bmp: Bitmap, recognized: Text) {
        val pageWidthPt = 595f
        val scale = pageWidthPt / max(1, bmp.width).toFloat()
        val pageHeightPt = max(72f, bmp.height * scale)

        val jpegBytes = ByteArrayOutputStream().use { baos ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 86, baos)
            baos.toByteArray()
        }

        val pdPage = PDPage(PDRectangle(pageWidthPt, pageHeightPt))
        outDoc.addPage(pdPage)
        val pdImage = JPEGFactory.createFromByteArray(outDoc, jpegBytes)
        val font = PDType1Font.HELVETICA

        PDPageContentStream(outDoc, pdPage).use { cs ->
            cs.drawImage(pdImage, 0f, 0f, pageWidthPt, pageHeightPt)

            // Invisible selectable text layer aligned with OCR line boxes
            cs.setRenderingMode(RenderingMode.NEITHER)
            for (block in recognized.textBlocks) {
                for (line in block.lines) {
                    val box = line.boundingBox ?: continue
                    val safeLine = sanitizeAsciiForPdfFont(line.text)
                    if (safeLine.isEmpty()) continue

                    val xPt = (box.left * scale).coerceIn(0f, pageWidthPt)
                    val yPt = (pageHeightPt - box.bottom * scale).coerceIn(0f, pageHeightPt)
                    val lineHeightPt = (box.height() * scale).coerceIn(6f, 48f)

                    cs.beginText()
                    cs.setFont(font, lineHeightPt * 0.85f)
                    cs.newLineAtOffset(xPt, yPt)
                    cs.showText(safeLine)
                    cs.endText()
                }
            }
        }
    }

    private suspend fun recognizeBitmap(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        bitmap: Bitmap,
    ): Text = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
    }

    private fun renderPdfPageBitmap(page: PdfRenderer.Page, targetWidth: Int): Bitmap {
        val ratio = page.height.toFloat() / max(1, page.width).toFloat()
        val height = max(1, (targetWidth * ratio).roundToInt()).coerceAtMost(2400)
        val bitmap = Bitmap.createBitmap(targetWidth, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        var longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / 2 >= maxDim) {
            sample *= 2
            longest /= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }

    suspend fun saveTextToPublicDocuments(
        context: Context,
        fileName: String,
        content: String,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                error("Direct Documents/Obscura export requires Android 10+")
            }
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, sanitizeFileName(fileName, "OCR", "txt"))
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/Obscura")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values) ?: error("Failed to create MediaStore entry")
            try {
                val out = resolver.openOutputStream(uri) ?: error("Unable to open output stream")
                out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        }
    }

    suspend fun savePdfToPublicDocuments(context: Context, source: File): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    error("Direct Documents/Obscura export requires Android 10+")
                }
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/Obscura")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values) ?: error("Failed to create MediaStore entry")
                try {
                    val out = resolver.openOutputStream(uri) ?: error("Unable to open output stream")
                    out.use { output ->
                        source.inputStream().use { input -> input.copyTo(output) }
                        output.flush()
                    }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    uri
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            }
        }

    fun sanitizeAsciiForPdfFont(raw: String): String =
        raw.map { ch -> if (ch.code in 32..126) ch else ' ' }.joinToString("").trim()

    fun sanitizeFileName(raw: String, fallbackPrefix: String, ext: String): String {
        val clean = raw
            .trim()
            .removeSuffix(".$ext")
            .removeSuffix(".${ext.uppercase(Locale.US)}")
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .trim()
        return if (clean.isNotBlank()) "$clean.$ext" else "${fallbackPrefix}_${System.currentTimeMillis()}.$ext"
    }
}
