package id.obscura.plugin.media

import android.content.Context
import android.net.Uri
import android.view.View
import id.obscura.contract.ObscuraDynamicPlugin
import id.obscura.contract.ObscuraPluginHost
import id.obscura.plugin.uikit.DarkroomUi
import id.obscura.plugin.uikit.DarkroomUi.card
import id.obscura.plugin.uikit.DarkroomUi.chipRow
import id.obscura.plugin.uikit.DarkroomUi.label
import id.obscura.plugin.uikit.DarkroomUi.primaryButton
import id.obscura.plugin.uikit.DarkroomUi.secondaryButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class MediaDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        // 0 = Gambar & EXIF, 1 = Video -> GIF
        var mode = 0
        var selectedImageUris = host.inputUris.map { Uri.parse(it) }
        var selectedVideoUri: Uri? = null
        var format = MediaFormat.JPG
        var quality = MediaQuality.BALANCED
        var maxEdge = MediaMaxEdge.HD_1920
        var gifFps = 10
        var gifWidth = 420
        var gifMaxSec = 8
        var lastFiles: List<File> = emptyList()
        var lastMime = format.mime

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Media, EXIF & GIF",
            subtitle = "Hapus EXIF/GPS, konversi gambar, & Video → GIF offline",
            onBack = host::close,
        ) {
            lateinit var imageSection: android.widget.LinearLayout
            lateinit var gifSection: android.widget.LinearLayout
            lateinit var fileInfo: android.widget.TextView
            lateinit var videoInfo: android.widget.TextView
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button
            lateinit var actionBtn: android.widget.Button

            fun refreshModeUi() {
                imageSection.visibility = if (mode == 0) View.VISIBLE else View.GONE
                gifSection.visibility = if (mode == 1) View.VISIBLE else View.GONE
                actionBtn.text = if (mode == 0) "Bersihkan EXIF & Proses" else "Buat GIF Animasi"
                statusText.setTextColor(DarkroomUi.MUTED)
                statusText.text = if (mode == 0) {
                    "100% offline • Semua EXIF & GPS dihapus otomatis"
                } else {
                    "100% offline • Ekstrak frame lokal menjadi GIF animasi"
                }
            }

            chipRow(listOf("Gambar & EXIF", "Video → GIF"), 0) { idx ->
                mode = idx
                refreshModeUi()
            }

            imageSection = card {
                label("GAMBAR TERPILIH", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    if (selectedImageUris.isEmpty()) "Belum ada gambar dipilih" else "${selectedImageUris.size} gambar dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih Gambar (Bisa Banyak)") {
                    host.pickFiles(arrayOf("image/*"), true) { uris ->
                        selectedImageUris = uris.map { Uri.parse(it) }
                        fileInfo.text = if (selectedImageUris.isEmpty()) "Belum ada gambar dipilih" else "${selectedImageUris.size} gambar dipilih"
                    }
                }

                label("FORMAT KELUARAN", DarkroomUi.DIM, 11f, bold = true)
                chipRow(MediaFormat.entries.map { it.label }, 0) { format = MediaFormat.entries[it] }

                label("KUALITAS", DarkroomUi.DIM, 11f, bold = true)
                chipRow(MediaQuality.entries.map { it.label }, 1) { quality = MediaQuality.entries[it] }

                label("UKURAN MAKSIMAL", DarkroomUi.DIM, 11f, bold = true)
                chipRow(MediaMaxEdge.entries.map { it.label }, 1) { maxEdge = MediaMaxEdge.entries[it] }
            }

            gifSection = card {
                label("VIDEO SUMBER", DarkroomUi.DIM, 11f, bold = true)
                videoInfo = label("Belum ada video dipilih", DarkroomUi.PAPER, 14f)
                secondaryButton("Pilih Video (MP4 / WebM)") {
                    host.pickFiles(arrayOf("video/*"), false) { uris ->
                        selectedVideoUri = uris.firstOrNull()?.let { Uri.parse(it) }
                        videoInfo.text = if (selectedVideoUri != null) "Video siap dikonversi ke GIF" else "Belum ada video dipilih"
                    }
                }

                label("FPS ANIMASI", DarkroomUi.DIM, 11f, bold = true)
                val fpsOptions = listOf(8, 10, 12)
                chipRow(listOf("8 FPS", "10 FPS", "12 FPS"), 1) { gifFps = fpsOptions[it] }

                label("LEBAR GIF", DarkroomUi.DIM, 11f, bold = true)
                val widthOptions = listOf(320, 420, 540)
                chipRow(listOf("320 px", "420 px", "540 px"), 1) { gifWidth = widthOptions[it] }

                label("DURASI MAKSIMAL", DarkroomUi.DIM, 11f, bold = true)
                val durOptions = listOf(5, 8, 12)
                chipRow(listOf("5 detik", "8 detik", "12 detik"), 1) { gifMaxSec = durOptions[it] }
            }

            statusText = label("100% offline • Semua EXIF & GPS dihapus otomatis", DarkroomUi.MUTED, 12f)

            actionBtn = primaryButton("Bersihkan EXIF & Proses") {
                if (mode == 0) {
                    if (selectedImageUris.isEmpty()) {
                        host.showMessage("Pilih minimal 1 gambar dulu")
                        return@primaryButton
                    }
                    statusText.setTextColor(DarkroomUi.ACCENT)
                    statusText.text = "Memproses ${selectedImageUris.size} gambar..."
                    scope.launch {
                        val outDir = File(ctx.cacheDir, "media_clean").apply { mkdirs() }
                        val res = MediaEngine.processBatch(ctx, selectedImageUris, format, quality, maxEdge, outDir)
                        res.fold(
                            onSuccess = { files ->
                                lastFiles = files
                                lastMime = format.mime
                                MediaEngine.saveToPublicPictures(ctx, files, format.mime)
                                statusText.setTextColor(DarkroomUi.SUCCESS)
                                statusText.text = "Selesai! ${files.size} gambar bersih tersimpan di Galeri (Pictures/Obscura)."
                                shareBtn.visibility = View.VISIBLE
                            },
                            onFailure = { err ->
                                statusText.setTextColor(DarkroomUi.DANGER)
                                statusText.text = "Gagal: ${err.message}"
                            },
                        )
                    }
                } else {
                    val vUri = selectedVideoUri
                    if (vUri == null) {
                        host.showMessage("Pilih file video dulu")
                        return@primaryButton
                    }
                    statusText.setTextColor(DarkroomUi.ACCENT)
                    statusText.text = "Mengekstrak frame & menyusun GIF..."
                    scope.launch {
                        val stamp = System.currentTimeMillis() % 10000
                        val outFile = File(ctx.cacheDir, "media_gif/Obscura_GIF_$stamp.gif")
                        val res = VideoToGifEngine.convertVideoToGif(
                            context = ctx,
                            videoUri = vUri,
                            outputFile = outFile,
                            fps = gifFps,
                            maxWidthPx = gifWidth,
                            maxDurationSec = gifMaxSec,
                            onProgress = { done, total ->
                                statusText.post {
                                    statusText.text = "Menyusun GIF… frame $done / $total"
                                }
                            },
                        )
                        res.fold(
                            onSuccess = { gifFile ->
                                lastFiles = listOf(gifFile)
                                lastMime = "image/gif"
                                MediaEngine.saveToPublicPictures(ctx, listOf(gifFile), "image/gif")
                                val kb = (gifFile.length() / 1024L).coerceAtLeast(1L)
                                statusText.setTextColor(DarkroomUi.SUCCESS)
                                statusText.text = "Selesai! ${gifFile.name} ($kb KB) tersimpan di Galeri."
                                shareBtn.visibility = View.VISIBLE
                            },
                            onFailure = { err ->
                                statusText.setTextColor(DarkroomUi.DANGER)
                                statusText.text = "Gagal membuat GIF: ${err.message}"
                            },
                        )
                    }
                }
            }

            shareBtn = secondaryButton("Bagikan Hasil") {
                lastFiles.firstOrNull()?.let { host.shareFile(it.absolutePath, lastMime) }
            }.apply { visibility = View.GONE }

            refreshModeUi()
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
