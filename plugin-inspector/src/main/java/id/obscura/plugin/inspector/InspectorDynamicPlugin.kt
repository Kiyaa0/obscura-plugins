package id.obscura.plugin.inspector

import android.content.ClipData
import android.content.ClipboardManager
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

class InspectorDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        var currentReport: InspectionReport? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Inspektor Metadata & Hash",
            subtitle = "Cek EXIF/GPS, metadata PDF, & verifikasi SHA-256 / MD5 offline",
            onBack = host::close,
        ) {
            lateinit var warningBanner: android.widget.TextView
            lateinit var reportText: android.widget.TextView
            lateinit var copyShaBtn: android.widget.Button
            lateinit var copyAllBtn: android.widget.Button
            lateinit var expectedHashInput: android.widget.EditText
            lateinit var verifyResult: android.widget.TextView

            fun inspectUri(uri: Uri) {
                reportText.setTextColor(DarkroomUi.ACCENT)
                reportText.text = "Membaca metadata & menghitung SHA-256 / MD5…"
                warningBanner.visibility = View.GONE
                scope.launch {
                    InspectorEngine.inspect(ctx, uri).fold(
                        onSuccess = { report ->
                            currentReport = report
                            reportText.setTextColor(DarkroomUi.PAPER)
                            reportText.text = report.toReadableText()
                            copyShaBtn.visibility = View.VISIBLE
                            copyAllBtn.visibility = View.VISIBLE
                            if (report.hasGpsWarning) {
                                warningBanner.visibility = View.VISIBLE
                            }
                        },
                        onFailure = { err ->
                            reportText.setTextColor(DarkroomUi.DANGER)
                            reportText.text = "Gagal memeriksa berkas: ${err.message}"
                        },
                    )
                }
            }

            card {
                label("BERKAS UNTUK DIAUDIT", DarkroomUi.DIM, 11f, bold = true)
                primaryButton("Pilih Berkas (PDF / Foto / APK / ZIP)") {
                    host.pickFiles(arrayOf("*/*"), false) { uris ->
                        val uri = uris.firstOrNull()?.let { Uri.parse(it) } ?: return@pickFiles
                        inspectUri(uri)
                    }
                }
                warningBanner = label(
                    "⚠ PERINGATAN: File ini menyimpan koordinat GPS! Gunakan plugin Media & EXIF untuk menghapusnya sebelum dibagikan.",
                    DarkroomUi.DANGER,
                    12f,
                    bold = true,
                ).apply { visibility = View.GONE }
            }

            card {
                label("HASIL INSPEKSI", DarkroomUi.DIM, 11f, bold = true)
                reportText = label("Pilih berkas di atas untuk melihat EXIF, metadata PDF, dan hash SHA-256.", DarkroomUi.MUTED, 12f)
                copyShaBtn = secondaryButton("Salin SHA-256") {
                    val sha = currentReport?.sha256 ?: return@secondaryButton
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Obscura SHA-256", sha))
                    host.showMessage("SHA-256 disalin ke clipboard")
                }.apply { visibility = View.GONE }
                copyAllBtn = secondaryButton("Salin Seluruh Laporan") {
                    val text = currentReport?.toReadableText() ?: return@secondaryButton
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Obscura Report", text))
                    host.showMessage("Laporan disalin ke clipboard")
                }.apply { visibility = View.GONE }
            }

            card {
                label("VERIFIKASI CHECKSUM (SHA-256 / SHA-1 / MD5)", DarkroomUi.DIM, 11f, bold = true)
                expectedHashInput = inputField("Tempel hash referensi di sini…")
                secondaryButton("Cocokkan Hash") {
                    val report = currentReport
                    val expected = expectedHashInput.text.toString().trim().lowercase()
                    if (report == null) {
                        host.showMessage("Pilih berkas terlebih dulu")
                        return@secondaryButton
                    }
                    if (expected.isEmpty()) {
                        host.showMessage("Tempel hash referensi dulu")
                        return@secondaryButton
                    }
                    val matchedAlgo = when (expected) {
                        report.sha256 -> "SHA-256"
                        report.sha1 -> "SHA-1"
                        report.md5 -> "MD5"
                        else -> null
                    }
                    if (matchedAlgo != null) {
                        verifyResult.setTextColor(DarkroomUi.SUCCESS)
                        verifyResult.text = "✓ COCOK ($matchedAlgo valid — file identik & utuh)"
                    } else {
                        verifyResult.setTextColor(DarkroomUi.DANGER)
                        verifyResult.text = "✗ TIDAK COCOK — hash berbeda dari berkas ini!"
                    }
                }
                verifyResult = label("Tempel SHA-256/MD5 untuk memastikan keaslian berkas.", DarkroomUi.MUTED, 12f)
            }

            host.inputUris.firstOrNull()?.let { inspectUri(Uri.parse(it)) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
