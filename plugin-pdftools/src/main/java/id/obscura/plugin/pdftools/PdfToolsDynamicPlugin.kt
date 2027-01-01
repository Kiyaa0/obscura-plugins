package id.obscura.plugin.pdftools

import android.content.Context
import android.net.Uri
import android.view.View
import id.obscura.contract.ObscuraContract
import id.obscura.contract.ObscuraDynamicPlugin
import id.obscura.contract.ObscuraPluginHost
import id.obscura.plugin.uikit.DarkroomUi
import id.obscura.plugin.uikit.DarkroomUi.card
import id.obscura.plugin.uikit.DarkroomUi.chipRow
import id.obscura.plugin.uikit.DarkroomUi.inputField
import id.obscura.plugin.uikit.DarkroomUi.label
import id.obscura.plugin.uikit.DarkroomUi.primaryButton
import id.obscura.plugin.uikit.DarkroomUi.secondaryButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class PdfToolsDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        PdfToolsEngine.ensureInit(host.pluginContext as Context)

        var mode = when (host.action) {
            ObscuraContract.Actions.SPLIT_PDF -> 1
            ObscuraContract.Actions.COMPRESS_PDF -> 2
            ObscuraContract.Actions.PAGE_NUMBERS -> 3
            else -> 0
        }
        var selectedUris = host.inputUris.map { Uri.parse(it) }
        var pageCount = 0
        var preset = CompressPreset.BALANCED
        var lastPdf: File? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "PDF Tools",
            subtitle = "Gabung, Pisah, Kompres, & Nomor Halaman PDF offline",
            onBack = host::close,
        ) {
            lateinit var fileInfo: android.widget.TextView
            lateinit var rangeInput: android.widget.EditText
            lateinit var presetRow: android.widget.LinearLayout
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button

            fun updateModeUi() {
                rangeInput.visibility = if (mode == 1) View.VISIBLE else View.GONE
                presetRow.visibility = if (mode == 2) View.VISIBLE else View.GONE
            }

            chipRow(listOf("Gabung", "Pisah", "Kompres", "Nomor Hal."), mode) { idx ->
                mode = idx
                updateModeUi()
            }

            card {
                label("DOKUMEN PDF", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    if (selectedUris.isEmpty()) "Belum ada PDF dipilih" else "${selectedUris.size} PDF dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih PDF") {
                    host.pickFiles(arrayOf("application/pdf"), mode == 0) { uris ->
                        selectedUris = uris.map { Uri.parse(it) }
                        if (selectedUris.isEmpty()) {
                            fileInfo.text = "Belum ada PDF dipilih"
                        } else if (mode == 0) {
                            fileInfo.text = "${selectedUris.size} PDF dipilih:\n" +
                                selectedUris.joinToString("\n") { "• " + PdfToolsEngine.readDisplayName(ctx, it) }
                        } else {
                            val name = PdfToolsEngine.readDisplayName(ctx, selectedUris.first())
                            fileInfo.text = name
                            scope.launch {
                                pageCount = PdfToolsEngine.countPages(ctx, selectedUris.first())
                                fileInfo.text = "$name ($pageCount halaman)"
                            }
                        }
                    }
                }

                rangeInput = inputField("Rentang halaman (contoh: 1-3, 5)", "1")
                presetRow = chipRow(listOf("Ringan", "Seimbang", "Kuat"), 1) {
                    preset = CompressPreset.entries[it]
                }
            }

            updateModeUi()
            statusText = label("Semua proses PDF berlangsung lokal di perangkat.", DarkroomUi.MUTED, 12f)

            primaryButton("Proses PDF") {
                if (selectedUris.isEmpty()) {
                    host.showMessage("Pilih PDF dulu")
                    return@primaryButton
                }
                if (mode == 0 && selectedUris.size < 2) {
                    host.showMessage("Pilih minimal 2 PDF untuk digabung")
                    return@primaryButton
                }
                statusText.setTextColor(DarkroomUi.ACCENT)
                statusText.text = "Memproses PDF..."
                scope.launch {
                    val stamp = System.currentTimeMillis() % 10000
                    val res = when (mode) {
                        0 -> PdfToolsEngine.mergePdfs(ctx, selectedUris, File(ctx.cacheDir, "pdftools/Obscura_Gabung_$stamp.pdf"))
                        1 -> {
                            val maxP = if (pageCount > 0) pageCount else PdfToolsEngine.countPages(ctx, selectedUris.first())
                            val pages = PdfToolsEngine.parsePageRange(rangeInput.text.toString(), maxP)
                            if (pages == null) {
                                Result.failure(IllegalArgumentException("Format rentang halaman tidak valid (maks $maxP)"))
                            } else {
                                PdfToolsEngine.splitPdf(ctx, selectedUris.first(), pages, File(ctx.cacheDir, "pdftools/Obscura_Pisah_$stamp.pdf"))
                            }
                        }
                        2 -> PdfToolsEngine.compressPdf(ctx, selectedUris.first(), preset, File(ctx.cacheDir, "pdftools/Obscura_Kompres_$stamp.pdf"))
                        else -> PdfToolsEngine.addPageNumbers(ctx, selectedUris.first(), File(ctx.cacheDir, "pdftools/Obscura_Nomor_$stamp.pdf"))
                    }
                    res.fold(
                        onSuccess = { out ->
                            lastPdf = out
                            host.saveToLibrary(out.absolutePath, out.name, "application/pdf")
                            statusText.setTextColor(DarkroomUi.SUCCESS)
                            statusText.text = "Selesai! ${out.name} (${out.length() / 1024} KB) disimpan ke Obscura."
                            shareBtn.visibility = View.VISIBLE
                        },
                        onFailure = { err ->
                            statusText.setTextColor(DarkroomUi.DANGER)
                            statusText.text = "Gagal: ${err.message}"
                        },
                    )
                }
            }

            shareBtn = secondaryButton("Bagikan PDF") {
                lastPdf?.let { host.shareFile(it.absolutePath, "application/pdf") }
            }.apply { visibility = View.GONE }
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
