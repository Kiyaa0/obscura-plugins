package id.obscura.plugin.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin GIF89a animated encoder + Video-to-GIF extractor built on
 * Android's native [MediaMetadataRetriever]. Zero native/FFmpeg bloat.
 */
object VideoToGifEngine {

    suspend fun convertVideoToGif(
        context: Context,
        videoUri: Uri,
        outputFile: File,
        fps: Int = 10,
        maxWidthPx: Int = 420,
        maxDurationSec: Int = 8,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            outputFile.parentFile?.mkdirs()
            val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, videoUri)
                val durationMs = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(500L)
                    ?: 3000L

                val targetDurationMs = min(durationMs, maxDurationSec * 1000L)
                val safeFps = fps.coerceIn(4, 15)
                val frameStepUs = (1_000_000L / safeFps)
                val totalFrames = max(2, (targetDurationMs * safeFps / 1000L).toInt().coerceAtMost(180))
                val delayCs = max(4, (100f / safeFps).roundToInt())

                BufferedOutputStream(FileOutputStream(tempFile), 32 * 1024).use { out ->
                    var encoder: MinimalGif89aEncoder? = null
                    for (i in 0 until totalFrames) {
                        val timeUs = i * frameStepUs
                        val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                            ?: continue
                        val scaled = scaleToWidth(raw, maxWidthPx)
                        if (scaled !== raw) raw.recycle()
                        try {
                            if (encoder == null) {
                                encoder = MinimalGif89aEncoder(out, scaled.width, scaled.height)
                                encoder.start()
                            }
                            encoder.addFrame(scaled, delayCs)
                            onProgress(i + 1, totalFrames)
                        } finally {
                            scaled.recycle()
                        }
                    }
                    val active = encoder ?: error("Tidak dapat membaca frame dari video ini")
                    active.finish()
                    out.flush()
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
                runCatching { retriever.release() }
            }
        }
    }

    private fun scaleToWidth(src: Bitmap, maxWidth: Int): Bitmap {
        if (src.width <= maxWidth) return src
        val ratio = maxWidth.toFloat() / src.width.toFloat()
        val h = max(2, (src.height * ratio).roundToInt())
        return Bitmap.createScaledBitmap(src, maxWidth, h, true)
    }
}

/**
 * Compact GIF89a encoder using a uniform 6x6x6 web-safe 216-color + 40-gray
 * global palette (256 entries) and standard 8-bit LZW compression.
 */
private class MinimalGif89aEncoder(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
) {
    private val palette = ByteArray(256 * 3)

    init {
        var idx = 0
        // 6x6x6 RGB color cube (216 colors)
        for (r in 0 until 6) {
            for (g in 0 until 6) {
                for (b in 0 until 6) {
                    palette[idx++] = (r * 51).toByte()
                    palette[idx++] = (g * 51).toByte()
                    palette[idx++] = (b * 51).toByte()
                }
            }
        }
        // Remaining 40 grayscale steps for smoother monochrome/document videos
        for (i in 0 until 40) {
            val v = (i * 255 / 39).toByte()
            palette[idx++] = v
            palette[idx++] = v
            palette[idx++] = v
        }
    }

    fun start() {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width)
        writeShort(height)
        // Global color table flag (1) + color res (7) + sort (0) + size (7 => 256)
        out.write(0xF7)
        out.write(0) // background color index
        out.write(0) // pixel aspect ratio
        out.write(palette)

        // NETSCAPE2.0 looping extension (infinite loop)
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShort(0) // repeat forever
        out.write(0)
    }

    fun addFrame(bitmap: Bitmap, delayCs: Int) {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val indexed = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val ri = (r * 5 + 127) / 255
            val gi = (g * 5 + 127) / 255
            val bi = (b * 5 + 127) / 255
            indexed[i] = (ri * 36 + gi * 6 + bi).toByte()
        }

        // Graphic Control Extension
        out.write(0x21)
        out.write(0xF9)
        out.write(4)
        out.write(0x04) // disposal: do not dispose
        writeShort(delayCs)
        out.write(0) // transparent color index (unused)
        out.write(0)

        // Image Descriptor
        out.write(0x2C)
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
        out.write(0) // no local color table

        writeLzw(indexed)
    }

    fun finish() {
        out.write(0x3B) // GIF Trailer
    }

    private fun writeLzw(indices: ByteArray) {
        val minCodeSize = 8
        out.write(minCodeSize)
        val clearCode = 1 shl minCodeSize
        val eofCode = clearCode + 1

        val bitBuf = BitSubBlockWriter(out)
        val table = IntArray(4096)
        val keys = IntArray(4096)
        keys.fill(-1)

        var codeSize = minCodeSize + 1
        var nextCode = eofCode + 1
        bitBuf.writeBits(clearCode, codeSize)

        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val combined = (prefix shl 8) or k
            var slot = ((combined * 31) and 0xFFF)
            var found = -1
            while (keys[slot] != -1) {
                if (keys[slot] == combined) {
                    found = table[slot]
                    break
                }
                slot = (slot + 1) and 0xFFF
            }
            if (found != -1) {
                prefix = found
            } else {
                bitBuf.writeBits(prefix, codeSize)
                if (nextCode < 4096) {
                    keys[slot] = combined
                    table[slot] = nextCode++
                    if (nextCode > (1 shl codeSize) && codeSize < 12) {
                        codeSize++
                    }
                } else {
                    bitBuf.writeBits(clearCode, codeSize)
                    keys.fill(-1)
                    codeSize = minCodeSize + 1
                    nextCode = eofCode + 1
                }
                prefix = k
            }
        }
        bitBuf.writeBits(prefix, codeSize)
        bitBuf.writeBits(eofCode, codeSize)
        bitBuf.finish()
        out.write(0) // block terminator
    }

    private fun writeShort(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    private class BitSubBlockWriter(private val out: OutputStream) {
        private val block = ByteArray(255)
        private var blockLen = 0
        private var acc = 0
        private var bits = 0

        fun writeBits(code: Int, width: Int) {
            acc = acc or (code shl bits)
            bits += width
            while (bits >= 8) {
                pushByte(acc and 0xFF)
                acc = acc ushr 8
                bits -= 8
            }
        }

        fun finish() {
            if (bits > 0) {
                pushByte(acc and 0xFF)
                acc = 0
                bits = 0
            }
            flushBlock()
        }

        private fun pushByte(b: Int) {
            block[blockLen++] = b.toByte()
            if (blockLen == 255) flushBlock()
        }

        private fun flushBlock() {
            if (blockLen > 0) {
                out.write(blockLen)
                out.write(block, 0, blockLen)
                blockLen = 0
            }
        }
    }
}
