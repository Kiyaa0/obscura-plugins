package id.obscura.plugin.barcode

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
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class DecodedBarcode(val format: String, val text: String)

object BarcodeEngine {

    fun generateQrBitmap(content: String, sizePx: Int = 720): Bitmap? {
        if (content.isBlank()) return null
        return runCatching {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 2,
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx) { idx ->
                val x = idx % sizePx
                val y = idx / sizePx
                if (matrix.get(x, y)) Color.rgb(20, 22, 26) else Color.rgb(245, 241, 232)
            }
            Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    suspend fun decodeFromImage(context: Context, uri: Uri): DecodedBarcode? = withContext(Dispatchers.IO) {
        val bmp = decodeScaledBitmap(context, uri, 1600) ?: return@withContext null
        try {
            decodeBitmap(bmp)
        } finally {
            bmp.recycle()
        }
    }

    suspend fun decodeFromPdf(context: Context, uri: Uri): List<DecodedBarcode> = withContext(Dispatchers.IO) {
        val found = ArrayList<DecodedBarcode>()
        runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val maxPages = renderer.pageCount.coerceAtMost(10)
                    for (i in 0 until maxPages) {
                        renderer.openPage(i).use { page ->
                            val targetW = 1400
                            val h = max(1, (targetW * (page.height.toFloat() / max(1, page.width))).roundToInt()).coerceAtMost(2200)
                            val bmp = Bitmap.createBitmap(targetW, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                decodeBitmap(bmp)?.let { found.add(it) }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
        }
        found.distinctBy { it.text }
    }

    private fun decodeBitmap(bitmap: Bitmap): DecodedBarcode? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        return runCatching {
            val result = MultiFormatReader().decode(binary, hints)
            DecodedBarcode(result.barcodeFormat.name, result.text)
        }.getOrNull()
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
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
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    suspend fun saveBitmapToPngFile(bitmap: Bitmap, outFile: File): File = withContext(Dispatchers.IO) {
        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.flush()
        }
        outFile
    }

    suspend fun savePngToPublicPictures(context: Context, file: File): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("Requires Android 10+")
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Obscura")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        }
    }
}
