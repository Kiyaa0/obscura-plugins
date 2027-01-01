package id.obscura.plugin.annotate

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
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class HighlightRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun normalized(): HighlightRect = HighlightRect(
        left = min(left, right).coerceIn(0f, 1f),
        top = min(top, bottom).coerceIn(0f, 1f),
        right = max(left, right).coerceIn(0f, 1f),
        bottom = max(top, bottom).coerceIn(0f, 1f),
    )
}

data class TextAnnotation(
    val x: Float,
    val y: Float,
    val text: String,
    val fontSizePt: Float = 12f,
)

object AnnotateEngine {
    @Volatile
    private var ready = false

    fun ensureInit(context: Context) {
        if (!ready) {
            synchronized(this) {
                if (!ready) {
                    PDFBoxResourceLoader.init(context)
                    ready = true
                }
            }
        }
    }

    suspend fun renderPreviewPage(
        context: Context,
        uri: Uri,
        pageIndex: Int,
        targetWidthPx: Int = 720,
    ): Pair<Bitmap, Int>? = withContext(Dispatchers.IO) {
        runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching null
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

    suspend fun applyAnnotations(
        context: Context,
        inputUri: Uri,
        highlightsByPage: Map<Int, List<HighlightRect>>,
        textsByPage: Map<Int, List<TextAnnotation>>,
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
                        val gs = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.38f }
                        val opaque = PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 1.0f }
                        val font = PDType1Font.HELVETICA_BOLD

                        for (i in 0 until doc.numberOfPages) {
                            val pageHighlights = highlightsByPage[i].orEmpty()
                            val pageTexts = textsByPage[i].orEmpty()
                            if (pageHighlights.isEmpty() && pageTexts.isEmpty()) continue

                            val page = doc.getPage(i)
                            val box = page.mediaBox
                            PDPageContentStream(
                                doc,
                                page,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            ).use { cs ->
                                if (pageHighlights.isNotEmpty()) {
                                    cs.saveGraphicsState()
                                    cs.setGraphicsStateParameters(gs)
                                    cs.setNonStrokingColor(1.0f, 0.85f, 0.28f)
                                    for (hl in pageHighlights) {
                                        val n = hl.normalized()
                                        val x = n.left * box.width
                                        val w = (n.right - n.left) * box.width
                                        val h = (n.bottom - n.top) * box.height
                                        val y = box.height - (n.bottom * box.height)
                                        cs.addRect(x, y, w, h)
                                        cs.fill()
                                    }
                                    cs.restoreGraphicsState()
                                }

                                if (pageTexts.isNotEmpty()) {
                                    cs.saveGraphicsState()
                                    cs.setGraphicsStateParameters(opaque)
                                    cs.setNonStrokingColor(0.08f, 0.12f, 0.24f)
                                    for (stamp in pageTexts) {
                                        val safe = sanitizeAscii(stamp.text)
                                        if (safe.isEmpty()) continue
                                        val x = (stamp.x * box.width).coerceIn(8f, box.width - 24f)
                                        val y = (box.height - stamp.y * box.height).coerceIn(12f, box.height - 12f)
                                        cs.beginText()
                                        cs.setFont(font, stamp.fontSizePt)
                                        cs.newLineAtOffset(x, y)
                                        cs.showText(safe)
                                        cs.endText()
                                    }
                                    cs.restoreGraphicsState()
                                }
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
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("Requires Android 10+")
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/Obscura")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                    ?: error("MediaStore insert failed")
                try {
                    val out = resolver.openOutputStream(uri) ?: error("Output stream failed")
                    out.use { output -> source.inputStream().use { it.copyTo(output) } }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    uri
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            }
        }

    fun sanitizeAscii(raw: String): String =
        raw.trim().map { if (it.code in 32..126) it else ' ' }.joinToString("").trim()

    fun sanitizeFileName(raw: String): String {
        val clean = raw.trim().removeSuffix(".pdf").removeSuffix(".PDF")
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim()
        return if (clean.isNotBlank()) "$clean.pdf" else "Anotasi_${System.currentTimeMillis()}.pdf"
    }
}
