package id.obscura.plugin.convert

import android.content.Context
import android.net.Uri
import android.view.View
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

class ConvertDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        var selectedUri: Uri? = host.inputUris.firstOrNull()?.let { Uri.parse(it) }
        var paper = ConvertPaper.A4
        var lastPdf: File? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Konversi ke PDF",
            subtitle = "TXT, Markdown, HTML, & DOCX ke PDF offline",
            onBack = host::close,
        ) {
            lateinit var fileInfo: android.widget.TextView
            lateinit var noteInput: android.widget.EditText
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button

            card {
                label("PILIH FILE (TXT / MD / HTML / DOCX)", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    selectedUri?.let { ConvertEngine.readDisplayName(ctx, it) } ?: "Belum ada file dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih Dokumen") {
                    host.pickFiles(
                        arrayOf(
                            "text/*",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "*/*",
                        ),
                        false,
                    ) { uris ->
                        selectedUri = uris.firstOrNull()?.let { Uri.parse(it) }
                        fileInfo.text = selectedUri?.let { ConvertEngine.readDisplayName(ctx, it) }
                            ?: "Belum ada file dipilih"
                    }
                }
            }

            card {
                label("ATAU KETIK CATATAN / MARKDOWN", DarkroomUi.DIM, 11f, bold = true)
                noteInput = inputField("# Judul Dokumen\nTulis isi catatan di sini...", multiline = true)
                label("UKURAN KERTAS", DarkroomUi.DIM, 11f, bold = true)
                chipRow(listOf("A4", "F4", "Letter"), 0) { paper = ConvertPaper.entries[it] }
            }

            statusText = label("100% offline • Disimpan langsung ke perpustakaan Obscura", DarkroomUi.MUTED, 12f)

            primaryButton("Konversi ke PDF") {
                val uri = selectedUri
                val md = noteInput.text.toString().trim()
                if (uri == null && md.isEmpty()) {
                    host.showMessage("Pilih file atau ketik catatan dulu")
                    return@primaryButton
                }
                statusText.text = "Mengonversi ke PDF..."
                scope.launch {
                    val outFile = File(ctx.cacheDir, "convert_out/Obscura_Convert_${System.currentTimeMillis() % 10000}.pdf")
                    outFile.parentFile?.mkdirs()
                    val res = if (uri != null) {
                        ConvertEngine.convertUriToPdf(ctx, uri, paper, outFile)
                    } else {
                        ConvertEngine.convertMarkdownTextToPdf(md, paper, outFile)
                    }
                    res.fold(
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
