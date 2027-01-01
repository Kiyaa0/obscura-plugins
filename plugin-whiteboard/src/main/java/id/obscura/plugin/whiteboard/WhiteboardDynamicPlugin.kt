package id.obscura.plugin.whiteboard

import android.content.Context
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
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

class WhiteboardDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        var selectedUris = host.inputUris.map { Uri.parse(it) }
        var preset = WhiteboardPreset.WHITEBOARD_COLOR
        var exportAsPdf = true
        var lastOutput: File? = null
        var lastMime = "application/pdf"

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Penjernih Papan Tulis",
            subtitle = "Hapus bayangan lampu & pertajam tinta catatan offline",
            onBack = host::close,
        ) {
            lateinit var fileInfo: android.widget.TextView
            lateinit var previewImage: ImageView
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button

            fun refreshPreview() {
                val first = selectedUris.firstOrNull() ?: return
                statusText.setTextColor(DarkroomUi.ACCENT)
                statusText.text = "Menyiapkan pratinjau…"
                scope.launch {
                    val bmp = WhiteboardEngine.previewFirst(ctx, first, preset)
                    if (bmp != null) {
                        previewImage.setImageBitmap(bmp)
                        previewImage.visibility = View.VISIBLE
                        statusText.setTextColor(DarkroomUi.MUTED)
                        statusText.text = "Pratinjau diperbarui (${preset.label})."
                    }
                }
            }

            card {
                label("FOTO PAPAN TULIS / CATATAN", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    if (selectedUris.isEmpty()) "Belum ada foto dipilih" else "${selectedUris.size} foto dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih Foto (Bisa Banyak)") {
                    host.pickFiles(arrayOf("image/*"), true) { uris ->
                        selectedUris = uris.map { Uri.parse(it) }
                        fileInfo.text = if (selectedUris.isEmpty()) {
                            "Belum ada foto dipilih"
                        } else {
                            "${selectedUris.size} foto dipilih"
                        }
                        refreshPreview()
                    }
                }
                previewImage = ImageView(ctx).apply {
                    visibility = View.GONE
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        DarkroomUi.dp(ctx, 200),
                    ).apply {
                        topMargin = DarkroomUi.dp(ctx, 8)
                    }
                }
                addView(previewImage)
            }

            card {
                label("MODE PENJERNIHAN", DarkroomUi.DIM, 11f, bold = true)
                chipRow(WhiteboardPreset.entries.map { it.label }, 0) { idx ->
                    preset = WhiteboardPreset.entries[idx]
                    refreshPreview()
                }

                label("FORMAT KELUARAN", DarkroomUi.DIM, 11f, bold = true)
                chipRow(listOf("PDF (ke Obscura)", "JPG (ke Galeri)"), 0) { idx ->
                    exportAsPdf = idx == 0
                }
            }

            statusText = label("100% offline · Menghilangkan bayangan & memutihkan latar.", DarkroomUi.MUTED, 12f)

            primaryButton("Jernihkan & Simpan") {
                if (selectedUris.isEmpty()) {
                    host.showMessage("Pilih minimal 1 foto dulu")
                    return@primaryButton
                }
                statusText.setTextColor(DarkroomUi.ACCENT)
                statusText.text = "Menjernihkan ${selectedUris.size} foto…"
                scope.launch {
                    val stamp = System.currentTimeMillis() % 10000
                    if (exportAsPdf) {
                        val outFile = File(ctx.cacheDir, "whiteboard/Obscura_Papan_$stamp.pdf")
                        WhiteboardEngine.processToPdf(ctx, selectedUris, preset, outFile).fold(
                            onSuccess = { pdf ->
                                lastOutput = pdf
                                lastMime = "application/pdf"
                                host.saveToLibrary(pdf.absolutePath, pdf.name, "application/pdf")
                                statusText.setTextColor(DarkroomUi.SUCCESS)
                                statusText.text = "Selesai! ${pdf.name} disimpan ke Ruang Gelap."
                                shareBtn.visibility = View.VISIBLE
                            },
                            onFailure = { err ->
                                statusText.setTextColor(DarkroomUi.DANGER)
                                statusText.text = "Gagal: ${err.message}"
                            },
                        )
                    } else {
                        val outDir = File(ctx.cacheDir, "whiteboard_jpg_$stamp")
                        WhiteboardEngine.processToJpgs(ctx, selectedUris, preset, outDir).fold(
                            onSuccess = { files ->
                                lastOutput = files.firstOrNull()
                                lastMime = "image/jpeg"
                                val saved = WhiteboardEngine.saveJpgsToGallery(ctx, files)
                                statusText.setTextColor(DarkroomUi.SUCCESS)
                                statusText.text = "Selesai! $saved foto jernih tersimpan di Pictures/Obscura."
                                shareBtn.visibility = View.VISIBLE
                            },
                            onFailure = { err ->
                                statusText.setTextColor(DarkroomUi.DANGER)
                                statusText.text = "Gagal: ${err.message}"
                            },
                        )
                    }
                }
            }

            shareBtn = secondaryButton("Bagikan Hasil") {
                lastOutput?.let { host.shareFile(it.absolutePath, lastMime) }
            }.apply { visibility = View.GONE }

            if (selectedUris.isNotEmpty()) refreshPreview()
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
