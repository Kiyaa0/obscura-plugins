package id.obscura.plugin.archive

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ExtractedEntry(val file: File, val name: String, val sizeBytes: Long)

object ArchiveEngine {

    fun readDisplayName(context: Context, uri: Uri, fallbackIndex: Int): String {
        val fromCursor = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return fromCursor?.takeIf { it.isNotBlank() } ?: "berkas_$fallbackIndex"
    }

    suspend fun createZip(
        context: Context,
        inputUris: List<Uri>,
        outputFile: File,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(inputUris.isNotEmpty()) { "No files selected" }
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            val usedNames = HashSet<String>()
            try {
                ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                    inputUris.forEachIndexed { idx, uri ->
                        val rawName = readDisplayName(context, uri, idx + 1)
                            .substringAfterLast('/')
                            .substringAfterLast('\\')
                        val uniqueName = makeUniqueEntryName(rawName, usedNames)
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("Unable to open file #$idx")
                        input.use { stream ->
                            zos.putNextEntry(ZipEntry(uniqueName))
                            stream.copyTo(zos)
                            zos.closeEntry()
                        }
                    }
                    zos.finish()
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

    /**
     * Extracts entries from a ZIP stream with strict canonical-path Zip Slip protection.
     */
    suspend fun extractZipSafely(
        context: Context,
        zipUri: Uri,
        destDir: File,
    ): Result<List<ExtractedEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            destDir.mkdirs()
            val canonicalRoot = destDir.canonicalFile
            val extracted = ArrayList<ExtractedEntry>()
            val input = context.contentResolver.openInputStream(zipUri)
                ?: error("Unable to open ZIP")
            input.use { stream ->
                ZipInputStream(stream).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        if (!entry.isDirectory) {
                            val safeName = entry.name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "item_${extracted.size + 1}" }
                            val target = File(canonicalRoot, safeName).canonicalFile
                            if (!target.path.startsWith(canonicalRoot.path + File.separator)) {
                                error("Blocked unsafe ZIP entry path: ${entry.name}")
                            }
                            FileOutputStream(target).use { out -> zis.copyTo(out) }
                            extracted.add(ExtractedEntry(target, safeName, target.length()))
                        }
                        zis.closeEntry()
                    }
                }
            }
            extracted
        }
    }

    suspend fun saveZipToPublicDocuments(context: Context, source: File): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("Requires Android 10+")
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/Obscura")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                    ?: error("MediaStore insert failed")
                try {
                    resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    uri
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            }
        }

    fun makeUniqueEntryName(rawName: String, used: MutableSet<String>): String {
        val safe = rawName.ifBlank { "file" }
        if (used.add(safe)) return safe
        val dot = safe.lastIndexOf('.')
        val base = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""
        var counter = 1
        while (true) {
            val candidate = "${base}_$counter$ext"
            if (used.add(candidate)) return candidate
            counter++
        }
    }

    fun sanitizeZipName(raw: String): String {
        val clean = raw.trim().removeSuffix(".zip").removeSuffix(".ZIP")
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim()
        return if (clean.isNotBlank()) "$clean.zip" else "Arsip_${System.currentTimeMillis()}.zip"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }
}
