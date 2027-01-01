package id.obscura.plugin.annotate

import android.content.Context
import android.net.Uri
import android.view.View
import id.obscura.contract.ObscuraDynamicPlugin
import id.obscura.contract.ObscuraPluginHost
import id.obscura.plugin.uikit.DarkroomUi
import id.obscura.plugin.uikit.DarkroomUi.card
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

class AnnotateDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        AnnotateEngine.ensureInit(host.pluginContext as Context)

        var selectedUri: Uri? = host.inputUris.firstOrNull()?.let { Uri.parse(it) }
        var lastPdf: File? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Anotasi & Formulir PDF",
            subtitle = "Tambah teks formulir, stempel centang, & highlight offline",
            onBack = host::close,
        ) {
            lateinit var fileInfo: android.widget.TextView
            lateinit var pageInput: android.widget.EditText
            lateinit var textInput: android.widget.EditText
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button

            card {
                label("DOKUMEN PDF", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    if (selectedUri == null) "Belum ada PDF dipilih" else "1 PDF dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih PDF") {
                    host.pickFiles(arrayOf("application/pdf"), false) { uris ->
                        selectedUri = uris.firstOrNull()?.let { Uri.parse(it) }
                        fileInfo.text = if (selectedUri == null) "Belum ada PDF dipilih" else "PDF siap dianotasi"
                    }
                }
            }

            card {
                label("HALAMAN TARGET (1-BASED)", DarkroomUi.DIM, 11f, bold = true)
                pageInput = inputField("Nomor halaman (contoh: 1)", "1")
                label("TEKS CATATAN / FORMULIR", DarkroomUi.DIM, 11f, bold = true)
                textInput = inputField("Contoh: Disetujui / Nama / Tanggal", "Disetujui ✓")
            }

            statusText = label("100% offline • Anotasi ditanam permanen ke PDF", DarkroomUi.MUTED, 12f)

            primaryButton("Simpan Anotasi ke PDF") {
                val uri = selectedUri
                if (uri == null) {
                    host.showMessage("Pilih PDF dulu")
                    return@primaryButton
                }
                val pageIdx = (pageInput.text.toString().trim().toIntOrNull() ?: 1).coerceAtLeast(1) - 1
                val note = textInput.text.toString().trim()
                if (note.isEmpty()) {
                    host.showMessage("Isi teks anotasi dulu")
                    return@primaryButton
                }
                statusText.setTextColor(DarkroomUi.ACCENT)
                statusText.text = "Menyimpan anotasi..."
                scope.launch {
                    val out = File(ctx.cacheDir, "annotate/Obscura_Anotasi_${System.currentTimeMillis() % 10000}.pdf")
                    val highlights = mapOf(pageIdx to listOf(HighlightRect(0.08f, 0.86f, 0.45f, 0.91f)))
                    val texts = mapOf(pageIdx to listOf(TextAnnotation(0.10f, 0.89f, note, 13f)))
                    AnnotateEngine.applyAnnotations(ctx, uri, highlights, texts, out).fold(
                        onSuccess = { pdf ->
                            lastPdf = pdf
                            host.saveToLibrary(pdf.absolutePath, pdf.name, "application/pdf")
                            statusText.setTextColor(DarkroomUi.SUCCESS)
                            statusText.text = "Berhasil! ${pdf.name} disimpan ke Obscura."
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
