package id.obscura.plugin.security

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class SignaturePlacement {
    BOTTOM_RIGHT,
    BOTTOM_CENTER,
    BOTTOM_LEFT,
}

data class StrokePoint(val x: Float, val y: Float)

data class RedactionBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun normalized(): RedactionBox = RedactionBox(
        left = min(left, right).coerceIn(0f, 1f),
        top = min(top, bottom).coerceIn(0f, 1f),
        right = max(left, right).coerceIn(0f, 1f),
        bottom = max(top, bottom).coerceIn(0f, 1f),
    )
}

object SecurityEngine {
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

    suspend fun protectPdf(
        context: Context,
        inputUri: Uri,
        password: String,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            require(password.isNotEmpty()) { "Password cannot be empty" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
                val input = context.contentResolver.openInputStream(inputUri)
                    ?: error("Unable to open PDF")
                input.use { stream ->
                    PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        val ap = AccessPermission()
                        val policy = StandardProtectionPolicy(password, password, ap).apply {
                            encryptionKeyLength = 256
                        }
                        doc.protect(policy)
                        doc.save(tempFile)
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

    suspend fun unlockPdf(
        context: Context,
        inputUri: Uri,
        password: String,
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
                    PDDocument.load(stream, password, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        doc.isAllSecurityToBeRemoved = true
                        doc.save(tempFile)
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

    /**
     * Renders normalized [0..1] signature strokes onto a crisp transparent ink bitmap.
     */
    fun renderSignatureBitmap(
        strokes: List<List<StrokePoint>>,
        widthPx: Int = 640,
        heightPx: Int = 260,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(18, 28, 52) // Deep ink blue-black
            style = Paint.Style.STROKE
            strokeWidth = 7.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (stroke in strokes) {
            if (stroke.isEmpty()) continue
            if (stroke.size == 1) {
                val p = stroke.first()
                canvas.drawCircle(p.x * widthPx, p.y * heightPx, 4f, paint)
            } else {
                val path = Path()
                path.moveTo(stroke[0].x * widthPx, stroke[0].y * heightPx)
                for (i in 1 until stroke.size) {
                    path.lineTo(stroke[i].x * widthPx, stroke[i].y * heightPx)
                }
                canvas.drawPath(path, paint)
            }
        }
        return bitmap
    }

    suspend fun signPdf(
        context: Context,
        inputUri: Uri,
        strokes: List<List<StrokePoint>>,
        placement: SignaturePlacement,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            require(strokes.any { it.isNotEmpty() }) { "Signature is empty" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            val sigBitmap = renderSignatureBitmap(strokes)
            try {
                val input = context.contentResolver.openInputStream(inputUri)
                    ?: error("Unable to open PDF")
                input.use { stream ->
                    PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        require(doc.numberOfPages > 0) { "PDF has no pages" }
                        val targetPage = doc.getPage(doc.numberOfPages - 1)
                        val box = targetPage.mediaBox
                        val sigW = (box.width * 0.28f).coerceIn(110f, 190f)
                        val sigH = sigW * (sigBitmap.height.toFloat() / sigBitmap.width.toFloat())
                        val margin = 40f
                        val x = when (placement) {
                            SignaturePlacement.BOTTOM_RIGHT -> box.width - sigW - margin
                            SignaturePlacement.BOTTOM_CENTER -> (box.width - sigW) / 2f
                            SignaturePlacement.BOTTOM_LEFT -> margin
                        }
                        val y = margin

                        val pdImg = LosslessFactory.createFromImage(doc, sigBitmap)
                        PDPageContentStream(
                            doc,
                            targetPage,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true,
                        ).use { cs ->
                            cs.drawImage(pdImg, x, y, sigW, sigH)
                        }
                        doc.save(tempFile)
                    }
                }
                moveAtomic(tempFile, outputFile)
                outputFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            } finally {
                sigBitmap.recycle()
            }
        }
    }

    suspend fun watermarkPdf(
        context: Context,
        inputUri: Uri,
        watermarkText: String,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            val safeText = sanitizeAsciiWatermark(watermarkText)
            require(safeText.isNotEmpty()) { "Watermark text cannot be empty" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
                val input = context.contentResolver.openInputStream(inputUri)
                    ?: error("Unable to open PDF")
                input.use { stream ->
                    PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        val font = PDType1Font.HELVETICA_BOLD
                        val gs = PDExtendedGraphicsState().apply {
                            nonStrokingAlphaConstant = 0.22f
                        }
                        for (i in 0 until doc.numberOfPages) {
                            val page = doc.getPage(i)
                            val box = page.mediaBox
                            val fontSize = (box.width * 0.072f).coerceIn(24f, 54f)
                            val textWidth = font.getStringWidth(safeText) / 1000f * fontSize

                            PDPageContentStream(
                                doc,
                                page,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            ).use { cs ->
                                cs.saveGraphicsState()
                                cs.setGraphicsStateParameters(gs)
                                cs.setNonStrokingColor(0.35f, 0.35f, 0.35f)
                                cs.beginText()
                                cs.setFont(font, fontSize)
                                val centerMatrix = Matrix.getRotateInstance(
                                    Math.toRadians(38.0),
                                    box.width / 2f,
                                    box.height / 2f,
                                )
                                centerMatrix.concatenate(
                                    Matrix.getTranslateInstance(-textWidth / 2f, -fontSize / 3f),
                                )
                                cs.setTextMatrix(centerMatrix)
                                cs.showText(safeText)
                                cs.endText()
                                cs.restoreGraphicsState()
                            }
                        }
                        doc.save(tempFile)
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

    suspend fun renderPreviewPage(
        context: Context,
        inputUri: Uri,
        pageIndex: Int,
        targetWidthPx: Int = 720,
    ): Pair<Bitmap, Int>? = withContext(Dispatchers.IO) {
        runCatching {
            val pfd = context.contentResolver.openFileDescriptor(inputUri, "r") ?: return@runCatching null
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val total = renderer.pageCount
                    if (total <= 0) return@runCatching null
                    val safeIdx = pageIndex.coerceIn(0, total - 1)
                    renderer.openPage(safeIdx).use { page ->
                        val ratio = page.height.toFloat() / max(1, page.width).toFloat()
                        val h = max(1, (targetWidthPx * ratio).roundToInt()).coerceAtMost(1400)
                        val bmp = Bitmap.createBitmap(targetWidthPx, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp to total
                    }
                }
            }
        }.getOrNull()
    }

    /**
     * True Raster-Burn Redaction: renders every page to pixels, burns solid black #000000
     * redaction rectangles directly onto the bitmap so underlying PDF text objects are
     * permanently destroyed, and strips all document & XMP metadata.
     */
    suspend fun redactPdf(
        context: Context,
        inputUri: Uri,
        redactionsByPage: Map<Int, List<RedactionBox>>,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            ensureInit(context)
            require(redactionsByPage.values.any { it.isNotEmpty() }) { "No redaction areas selected" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            try {
                val pfd = context.contentResolver.openFileDescriptor(inputUri, "r")
                    ?: error("Unable to open PDF")
                pfd.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        val total = renderer.pageCount
                        require(total > 0) { "PDF has no pages" }
                        val burnPaint = Paint().apply {
                            color = Color.BLACK
                            style = Paint.Style.FILL
                        }
                        PDDocument().use { outDoc ->
                            for (i in 0 until total) {
                                renderer.openPage(i).use { page ->
                                    val ptW = max(72f, page.width.toFloat())
                                    val ptH = max(72f, page.height.toFloat())
                                    val pxW = 1480
                                    val pxH = max(1, (pxW * (ptH / ptW)).roundToInt()).coerceAtMost(2400)
                                    val bmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                                    val jpegBytes = try {
                                        val canvas = Canvas(bmp)
                                        canvas.drawColor(Color.WHITE)
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                        redactionsByPage[i].orEmpty().forEach { box ->
                                            val n = box.normalized()
                                            canvas.drawRect(
                                                n.left * pxW,
                                                n.top * pxH,
                                                n.right * pxW,
                                                n.bottom * pxH,
                                                burnPaint,
                                            )
                                        }

                                        ByteArrayOutputStream().use { baos ->
                                            bmp.compress(Bitmap.CompressFormat.JPEG, 90, baos)
                                            baos.toByteArray()
                                        }
                                    } finally {
                                        bmp.recycle()
                                    }

                                    val pdPage = PDPage(PDRectangle(ptW, ptH))
                                    outDoc.addPage(pdPage)
                                    val pdImg = JPEGFactory.createFromByteArray(outDoc, jpegBytes)
                                    PDPageContentStream(outDoc, pdPage).use { cs ->
                                        cs.drawImage(pdImg, 0f, 0f, ptW, ptH)
                                    }
                                }
                            }
                            outDoc.documentInformation = PDDocumentInformation()
                            outDoc.documentCatalog.metadata = null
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

    suspend fun stripMetadata(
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
                    PDDocument.load(stream, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                        doc.documentInformation = PDDocumentInformation()
                        doc.documentCatalog.metadata = null
                        doc.save(tempFile)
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

    fun sanitizeAsciiWatermark(raw: String): String =
        raw.trim().map { ch -> if (ch.code in 32..126) ch else ' ' }.joinToString("").trim()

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
