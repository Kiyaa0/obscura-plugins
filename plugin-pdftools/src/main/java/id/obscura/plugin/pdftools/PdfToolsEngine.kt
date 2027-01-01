package id.obscura.plugin.pdftools

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

enum class CompressPreset(val targetDpi: Float, val jpegQuality: Int) {
    LIGHT(150f, 82),
    BALANCED(115f, 68),
    STRONG(85f, 52),
}

object PdfToolsEngine {
    @Volatile
    private var initialized = false

    fun ensureInit(context: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    PDFBoxResourceLoader.init(context)
                    initialized = true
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
            ?: "dokumen.pdf"
    }

    suspend fun countPages(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            } ?: 0
        }.getOrDefault(0)
    }

    /**
     * Parses a 1-indexed page selection expression such as `"1-3, 5, 7-9"` into
     * an ordered list of 1-indexed page numbers within `[1, maxPages]`.
     */
    fun parsePageRange(expression: String, maxPages: Int): List<Int>? {
        if (maxPages <= 0) return null
        val trimmed = expression.trim()
        if (trimmed.isEmpty()) return null

        val result = ArrayList<Int>()
        val parts = trimmed.split(",")
        for (rawPart in parts) {
            val part = rawPart.trim()
            if (part.isEmpty()) return null
            if ('-' in part) {
                val bounds = part.split("-")
                if (bounds.size != 2) return null
                val start = bounds[0].trim().toIntOrNull() ?: return null
                val end = bounds[1].trim().toIntOrNull() ?: return null
                if (start < 1 || end < 1 || start > maxPages || end > maxPages || start > end) {
                    return null
                }
                for (p in start..end) {
                    result.add(p)
                }
            } else {
                val page = part.toIntOrNull() ?: return null
                if (page < 1 || page > maxPages) return null
                result.add(page)
            }
        }
        return result.ifEmpty { null }
    }

    suspend fun mergePdfs(
        context: Context,
        inputUris: List<Uri>,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            require(inputUris.size >= 2) { "At least two PDF files are required" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            val cachedInputs = ArrayList<File>(inputUris.size)
            try {
                val merger = PDFMergerUtility()
                inputUris.forEachIndexed { idx, uri ->
                    val copy = File(outputFile.parentFile, "merge_in_${idx}_${System.currentTimeMillis()}.pdf")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("Unable to open PDF #$idx")
                    input.use { stream ->
                        copy.outputStream().use { out -> stream.copyTo(out) }
                    }
                    cachedInputs.add(copy)
                    merger.addSource(copy)
                }
                merger.destinationFileName = tempFile.absolutePath
                merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
                moveAtomic(tempFile, outputFile)
                outputFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            } finally {
                cachedInputs.forEach { it.delete() }
            }
        }
    }

    suspend fun splitPdf(
        context: Context,
        inputUri: Uri,
        pagesOneIndexed: List<Int>,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            require(pagesOneIndexed.isNotEmpty()) { "Page list cannot be empty" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
                val input = context.contentResolver.openInputStream(inputUri)
                    ?: error("Unable to open source PDF")
                input.use { stream ->
                    PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { sourceDoc ->
                        val total = sourceDoc.numberOfPages
                        PDDocument().use { outDoc ->
                            for (pageNum in pagesOneIndexed) {
                                require(pageNum in 1..total) { "Page $pageNum out of range 1..$total" }
                                outDoc.importPage(sourceDoc.getPage(pageNum - 1))
                            }
                            outDoc.save(tempFile)
                        }
                    }
                }
                moveAtomic(tempFile, outputFile)
                outputFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    }

    suspend fun compressPdf(
        context: Context,
        inputUri: Uri,
        preset: CompressPreset,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
                val pfd = context.contentResolver.openFileDescriptor(inputUri, "r")
                    ?: error("Unable to open PDF descriptor")
                pfd.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        val total = renderer.pageCount
                        require(total > 0) { "PDF has no pages" }
                        PDDocument().use { outDoc ->
                            val dpiScale = preset.targetDpi / 72f
                            for (i in 0 until total) {
                                renderer.openPage(i).use { srcPage ->
                                    val ptW = max(72f, srcPage.width.toFloat())
                                    val ptH = max(72f, srcPage.height.toFloat())
                                    val pxW = (ptW * dpiScale).roundToInt().coerceIn(300, 1800)
                                    val pxH = (ptH * dpiScale).roundToInt().coerceIn(300, 2600)

                                    val bmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                                    val jpegBytes = try {
                                        Canvas(bmp).drawColor(Color.WHITE)
                                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        ByteArrayOutputStream().use { baos ->
                                            bmp.compress(Bitmap.CompressFormat.JPEG, preset.jpegQuality, baos)
                                            baos.toByteArray()
                                        }
                                    } finally {
                                        bmp.recycle()
                                    }

                                    val pdPage = PDPage(PDRectangle(ptW, ptH))
                                    outDoc.addPage(pdPage)
                                    val pdImage = JPEGFactory.createFromByteArray(outDoc, jpegBytes)
                                    PDPageContentStream(outDoc, pdPage).use { cs ->
                                        cs.drawImage(pdImage, 0f, 0f, ptW, ptH)
                                    }
                                }
                            }
                            outDoc.save(tempFile)
                        }
                    }
                }
                moveAtomic(tempFile, outputFile)
                outputFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    }

    suspend fun addPageNumbers(
        context: Context,
        inputUri: Uri,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
                val input = context.contentResolver.openInputStream(inputUri)
                    ?: error("Unable to open PDF")
                input.use { stream ->
                    com.tom_roush.pdfbox.pdmodel.PDDocument.load(
                        stream,
                        com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly(),
                    ).use { doc ->
                        val total = doc.numberOfPages
                        val font = com.tom_roush.pdfbox.pdmodel.font.PDType1Font.HELVETICA
                        val fontSize = 10f
                        for (i in 0 until total) {
                            val page = doc.getPage(i)
                            val box = page.mediaBox
                            val label = "${i + 1} / $total"
                            val textWidth = font.getStringWidth(label) / 1000f * fontSize
                            val x = (box.width - textWidth - 28f).coerceAtLeast(18f)
                            val y = 20f
                            com.tom_roush.pdfbox.pdmodel.PDPageContentStream(
                                doc,
                                page,
                                com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            ).use { cs ->
                                cs.beginText()
                                cs.setFont(font, fontSize)
                                cs.setNonStrokingColor(0.35f, 0.35f, 0.35f)
                                cs.newLineAtOffset(x, y)
                                cs.showText(label)
                                cs.endText()
                            }
                        }
                        doc.save(tempFile)
                    }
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
            }
        }
    }

    suspend fun saveToPublicDocuments(context: Context, source: File): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    error("Direct Documents/Obscura export requires Android 10+")
                }
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOCUMENTS}/Obscura",
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: error("Failed to create MediaStore entry")
                try {
                    val out = resolver.openOutputStream(uri) ?: error("Unable to open output stream")
                    out.use { output ->
                        source.inputStream().use { input -> input.copyTo(output) }
                        output.flush()
                    }
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                        null,
                        null,
                    )
                    uri
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            }
        }

    fun sanitizeFileName(raw: String, fallbackPrefix: String): String {
        val clean = raw
            .trim()
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .trim()
        return if (clean.isNotBlank()) "$clean.pdf" else "${fallbackPrefix}_${System.currentTimeMillis()}.pdf"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }

    private fun moveAtomic(tempFile: File, targetFile: File) {
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }
    }
}
