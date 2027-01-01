package id.obscura.plugin.archive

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

class ArchiveDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        var modeExtract = false
        var selectedUris = host.inputUris.map { Uri.parse(it) }
        var lastZip: File? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Arsip ZIP",
            subtitle = "Gabung berkas jadi ZIP & ekstrak aman (anti Zip Slip)",
            onBack = host::close,
        ) {
            lateinit var fileInfo: android.widget.TextView
            lateinit var nameInput: android.widget.EditText
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button

            chipRow(listOf("Buat ZIP", "Ekstrak ZIP"), 0) { idx ->
                modeExtract = idx == 1
                selectedUris = emptyList()
                fileInfo.text = "Belum ada berkas dipilih"
                nameInput.visibility = if (modeExtract) View.GONE else View.VISIBLE
            }

            card {
                label("BERKAS", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    if (selectedUris.isEmpty()) "Belum ada berkas dipilih" else "${selectedUris.size} berkas dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih Berkas") {
                    if (modeExtract) {
                        host.pickFiles(arrayOf("application/zip", "*/*"), false) { uris ->
                            selectedUris = uris.map { Uri.parse(it) }
                            fileInfo.text = selectedUris.firstOrNull()?.let { ArchiveEngine.readDisplayName(ctx, it, 1) }
                                ?: "Belum ada berkas dipilih"
                        }
                    } else {
                        host.pickFiles(arrayOf("*/*"), true) { uris ->
                            selectedUris = uris.map { Uri.parse(it) }
                            fileInfo.text = if (selectedUris.isEmpty()) "Belum ada berkas dipilih" else "${selectedUris.size} berkas dipilih"
                        }
                    }
                }
                nameInput = inputField("Nama arsip ZIP", "Obscura_Arsip")
            }

            statusText = label("100% offline • Proteksi Zip Slip aktif", DarkroomUi.MUTED, 12f)

            primaryButton("Proses Arsip") {
                if (selectedUris.isEmpty()) {
                    host.showMessage("Pilih berkas dulu")
                    return@primaryButton
                }
                statusText.text = "Memproses..."
                scope.launch {
                    if (!modeExtract) {
                        val baseName = nameInput.text.toString().trim().ifEmpty { "Obscura_Arsip" }.removeSuffix(".zip")
                        val outFile = File(ctx.cacheDir, "zip_out/${baseName}.zip")
                        ArchiveEngine.createZip(ctx, selectedUris, outFile).fold(
                            onSuccess = { zip ->
                                lastZip = zip
                                host.saveToLibrary(zip.absolutePath, zip.name, "application/zip")
                                statusText.setTextColor(DarkroomUi.SUCCESS)
                                statusText.text = "ZIP dibuat: ${zip.name} (${zip.length() / 1024} KB)"
                                shareBtn.visibility = View.VISIBLE
                            },
                            onFailure = { err ->
                                statusText.setTextColor(DarkroomUi.DANGER)
                                statusText.text = "Gagal: ${err.message}"
                            },
                        )
                    } else {
                        val outDir = File(ctx.cacheDir, "zip_extract_${System.currentTimeMillis()}")
                        ArchiveEngine.extractZipSafely(ctx, selectedUris.first(), outDir).fold(
                            onSuccess = { entries ->
                                entries.forEach { e ->
                                    host.saveToLibrary(e.file.absolutePath, e.name, "*/*")
                                }
                                statusText.setTextColor(DarkroomUi.SUCCESS)
                                statusText.text = "Berhasil ekstrak ${entries.size} berkas ke Obscura."
                                shareBtn.visibility = View.GONE
                            },
                            onFailure = { err ->
                                statusText.setTextColor(DarkroomUi.DANGER)
                                statusText.text = "Gagal ekstrak: ${err.message}"
                            },
                        )
                    }
                }
            }

            shareBtn = secondaryButton("Bagikan ZIP") {
                lastZip?.let { host.shareFile(it.absolutePath, "application/zip") }
            }.apply { visibility = View.GONE }
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
