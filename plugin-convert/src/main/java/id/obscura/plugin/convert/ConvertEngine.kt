package id.obscura.plugin.convert

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Html
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

enum class ConvertPaper(val widthPt: Int, val heightPt: Int) {
    A4(595, 842),
    F4(609, 935),
    LETTER(612, 792),
}

sealed interface DocBlock {
    data class Heading(val level: Int, val text: String) : DocBlock
    data class Paragraph(val text: String) : DocBlock
    data class Bullet(val text: String) : DocBlock
    data object Divider : DocBlock
}

/**
 * Lightweight, zero-dependency offline document-to-PDF converter supporting
 * TXT, Markdown, HTML, and DOCX (via native ZIP + XML streaming).
 */
object ConvertEngine {

    fun readDisplayName(context: Context, uri: Uri): String {
        val fromCursor = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return fromCursor?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "dokumen.txt"
    }

    suspend fun convertUriToPdf(
        context: Context,
        uri: Uri,
        paper: ConvertPaper,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = readDisplayName(context, uri).lowercase(Locale.US)
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Unable to open selected document")

            val blocks = input.use { stream ->
                when {
                    displayName.endsWith(".docx") || mime.contains("wordprocessingml") -> {
                        parseDocxStream(stream)
                    }

                    displayName.endsWith(".html") || displayName.endsWith(".htm") || mime.contains("html") -> {
                        val rawHtml = stream.bufferedReader(Charsets.UTF_8).readText()
                        val plain = Html.fromHtml(rawHtml, Html.FROM_HTML_MODE_LEGACY).toString()
                        parseMarkdownOrPlain(plain)
                    }

                    else -> {
                        val raw = stream.bufferedReader(Charsets.UTF_8).readText()
                        parseMarkdownOrPlain(raw)
                    }
                }
            }

            renderBlocksToPdf(blocks, paper, outputFile)
        }
    }

    suspend fun convertMarkdownTextToPdf(
        markdown: String,
        paper: ConvertPaper,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val blocks = parseMarkdownOrPlain(markdown)
            require(blocks.isNotEmpty()) { "Document content is empty" }
            renderBlocksToPdf(blocks, paper, outputFile)
        }
    }

    /**
     * Parses Markdown / plain text into structured document blocks for clean PDF pagination.
     */
    fun parseMarkdownOrPlain(raw: String): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val paragraphBuf = StringBuilder()

        fun flushParagraph() {
            val text = paragraphBuf.toString().trim()
            if (text.isNotEmpty()) {
                blocks.add(DocBlock.Paragraph(stripInlineMarkdown(text)))
            }
            paragraphBuf.clear()
        }

        for (rawLine in raw.replace("\r\n", "\n").split("\n")) {
            val line = rawLine.trim()
            when {
                line.isEmpty() -> flushParagraph()
                line == "---" || line == "***" -> {
                    flushParagraph()
                    blocks.add(DocBlock.Divider)
                }

                line.startsWith("### ") -> {
                    flushParagraph()
                    blocks.add(DocBlock.Heading(3, stripInlineMarkdown(line.removePrefix("### ").trim())))
                }

                line.startsWith("## ") -> {
                    flushParagraph()
                    blocks.add(DocBlock.Heading(2, stripInlineMarkdown(line.removePrefix("## ").trim())))
                }

                line.startsWith("# ") -> {
                    flushParagraph()
                    blocks.add(DocBlock.Heading(1, stripInlineMarkdown(line.removePrefix("# ").trim())))
                }

                line.startsWith("- ") || line.startsWith("* ") -> {
                    flushParagraph()
                    blocks.add(DocBlock.Bullet(stripInlineMarkdown(line.drop(2).trim())))
                }

                else -> {
                    if (paragraphBuf.isNotEmpty()) paragraphBuf.append(' ')
                    paragraphBuf.append(line)
                }
            }
        }
        flushParagraph()
        return blocks
    }

    private fun stripInlineMarkdown(text: String): String = text
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        .replace(Regex("__(.+?)__"), "$1")
        .replace(Regex("`(.+?)`"), "$1")

    /**
     * Extracts paragraphs from a `.docx` archive's `word/document.xml` without external libraries.
     */
    private fun parseDocxStream(input: InputStream): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "word/document.xml") {
                    val parser = Xml.newPullParser()
                    parser.setInput(zip, "UTF-8")
                    val currentParagraph = StringBuilder()
                    var inParagraph = false
                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        when (event) {
                            XmlPullParser.START_TAG -> {
                                when (parser.name) {
                                    "p" -> {
                                        inParagraph = true
                                        currentParagraph.clear()
                                    }

                                    "t" -> if (inParagraph) {
                                        currentParagraph.append(parser.nextText())
                                    }

                                    "tab" -> if (inParagraph) currentParagraph.append("    ")
                                    "br" -> if (inParagraph) currentParagraph.append("\n")
                                }
                            }

                            XmlPullParser.END_TAG -> {
                                if (parser.name == "p" && inParagraph) {
                                    val text = currentParagraph.toString().trim()
                                    if (text.isNotEmpty()) {
                                        blocks.add(DocBlock.Paragraph(text))
                                    }
                                    inParagraph = false
                                }
                            }
                        }
                        event = parser.next()
                    }
                    break
                }
            }
        }
        require(blocks.isNotEmpty()) { "No readable text found in DOCX" }
        return blocks
    }

    private fun renderBlocksToPdf(
        blocks: List<DocBlock>,
        paper: ConvertPaper,
        outputFile: File,
    ): File {
        require(blocks.isNotEmpty()) { "Document is empty" }
        outputFile.parentFile?.mkdirs()
        val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        val pdfDocument = PdfDocument()

        val marginX = 48f
        val marginTop = 52f
        val marginBottom = 52f
        val contentWidth = (paper.widthPt - marginX * 2f).toInt().coerceAtLeast(100)
        val maxY = paper.heightPt - marginBottom

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(24, 26, 30)
            textSize = 11f
            typeface = Typeface.SANS_SERIF
        }
        val heading1Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(16, 18, 22)
            textSize = 18f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val heading2Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(20, 22, 26)
            textSize = 14.5f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        val heading3Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(28, 30, 36)
            textSize = 12.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(210, 210, 210)
            strokeWidth = 0.8f
        }

        try {
            var pageNumber = 1
            var page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(paper.widthPt, paper.heightPt, pageNumber).create())
            var canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            var cursorY = marginTop

            fun startNextPage() {
                pdfDocument.finishPage(page)
                pageNumber++
                page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(paper.widthPt, paper.heightPt, pageNumber).create())
                canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                cursorY = marginTop
            }

            for (block in blocks) {
                when (block) {
                    DocBlock.Divider -> {
                        if (cursorY + 18f > maxY) startNextPage()
                        cursorY += 6f
                        canvas.drawLine(marginX, cursorY, paper.widthPt - marginX, cursorY, dividerPaint)
                        cursorY += 12f
                    }

                    is DocBlock.Heading -> {
                        val paint = when (block.level) {
                            1 -> heading1Paint
                            2 -> heading2Paint
                            else -> heading3Paint
                        }
                        val layout = StaticLayout.Builder
                            .obtain(block.text, 0, block.text.length, paint, contentWidth)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setLineSpacing(2f, 1.15f)
                            .build()
                        if (cursorY + layout.height > maxY && cursorY > marginTop) {
                            startNextPage()
                        }
                        canvas.save()
                        canvas.translate(marginX, cursorY)
                        layout.draw(canvas)
                        canvas.restore()
                        cursorY += layout.height + if (block.level == 1) 12f else 8f
                    }

                    is DocBlock.Bullet -> {
                        val bulletText = "•  ${block.text}"
                        val layout = StaticLayout.Builder
                            .obtain(bulletText, 0, bulletText.length, bodyPaint, contentWidth - 12)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setLineSpacing(2f, 1.25f)
                            .build()
                        if (cursorY + layout.height > maxY && cursorY > marginTop) {
                            startNextPage()
                        }
                        canvas.save()
                        canvas.translate(marginX + 12f, cursorY)
                        layout.draw(canvas)
                        canvas.restore()
                        cursorY += layout.height + 5f
                    }

                    is DocBlock.Paragraph -> {
                        val layout = StaticLayout.Builder
                            .obtain(block.text, 0, block.text.length, bodyPaint, contentWidth)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setLineSpacing(2.5f, 1.3f)
                            .build()
                        if (cursorY + layout.height > maxY && cursorY > marginTop) {
                            startNextPage()
                        }
                        canvas.save()
                        canvas.translate(marginX, cursorY)
                        layout.draw(canvas)
                        canvas.restore()
                        cursorY += layout.height + 9f
                    }
                }
            }

            pdfDocument.finishPage(page)

            FileOutputStream(tempFile).use { out ->
                pdfDocument.writeTo(out)
                out.fd.sync()
            }
            if (outputFile.exists()) outputFile.delete()
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }
            return outputFile
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        } finally {
            pdfDocument.close()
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
}
