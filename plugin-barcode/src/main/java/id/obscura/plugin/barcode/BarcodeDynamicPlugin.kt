package id.obscura.plugin.barcode

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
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
import java.io.FileOutputStream

class BarcodeDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        var lastDecoded = ""
        var lastQrFile: File? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "QR & Barcode",
            subtitle = "Pindai dari gambar/PDF & buat QR Code offline",
            onBack = host::close,
        ) {
            lateinit var scanCard: LinearLayout
            lateinit var genCard: LinearLayout
            lateinit var scanResult: android.widget.TextView
            lateinit var copyBtn: android.widget.Button
            lateinit var qrInput: android.widget.EditText
            lateinit var qrImage: ImageView
            lateinit var shareQrBtn: android.widget.Button

            chipRow(listOf("Pindai QR/Barcode", "Buat QR Code"), 0) { idx ->
                scanCard.visibility = if (idx == 0) View.VISIBLE else View.GONE
                genCard.visibility = if (idx == 1) View.VISIBLE else View.GONE
            }

            scanCard = card {
                label("PINDAI DARI GAMBAR ATAU PDF", DarkroomUi.DIM, 11f, bold = true)
                secondaryButton("Pilih Gambar") {
                    host.pickFiles(arrayOf("image/*"), false) { uris ->
                        val uri = uris.firstOrNull()?.let { Uri.parse(it) } ?: return@pickFiles
                        scanResult.text = "Memindai gambar..."
                        scope.launch {
                            val decoded = BarcodeEngine.decodeFromImage(ctx, uri)
                            if (decoded != null) {
                                lastDecoded = decoded.text
                                scanResult.setTextColor(DarkroomUi.SUCCESS)
                                scanResult.text = "[${decoded.format}]\n${decoded.text}"
                                copyBtn.visibility = View.VISIBLE
                            } else {
                                scanResult.setTextColor(DarkroomUi.DANGER)
                                scanResult.text = "Tidak ada QR/Barcode ditemukan."
                            }
                        }
                    }
                }
                secondaryButton("Pilih PDF") {
                    host.pickFiles(arrayOf("application/pdf"), false) { uris ->
                        val uri = uris.firstOrNull()?.let { Uri.parse(it) } ?: return@pickFiles
                        scanResult.text = "Memindai halaman PDF..."
                        scope.launch {
                            val list = BarcodeEngine.decodeFromPdf(ctx, uri)
                            if (list.isNotEmpty()) {
                                lastDecoded = list.joinToString("\n") { it.text }
                                scanResult.setTextColor(DarkroomUi.SUCCESS)
                                scanResult.text = list.joinToString("\n\n") { "[${it.format}] ${it.text}" }
                                copyBtn.visibility = View.VISIBLE
                            } else {
                                scanResult.setTextColor(DarkroomUi.DANGER)
                                scanResult.text = "Tidak ada QR/Barcode ditemukan di PDF."
                            }
                        }
                    }
                }
                scanResult = label("Hasil pindaian akan muncul di sini.", DarkroomUi.MUTED, 13f)
                copyBtn = primaryButton("Salin Teks") {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Obscura QR", lastDecoded))
                    host.showMessage("Disalin ke clipboard")
                }.apply { visibility = View.GONE }
            }

            genCard = card {
                label("TEKS / URL / WIFI UNTUK QR", DarkroomUi.DIM, 11f, bold = true)
                qrInput = inputField("Masukkan teks atau tautan...", multiline = true)
                secondaryButton("Isi Format QR Wi-Fi (WPA)") {
                    if (!qrInput.text.toString().startsWith("WIFI:")) {
                        qrInput.setText("WIFI:T:WPA;S:NamaWiFi;P:KataSandi;;")
                    }
                }
                primaryButton("Buat QR Code") {
                    val content = qrInput.text.toString().trim()
                    if (content.isEmpty()) {
                        host.showMessage("Masukkan teks dulu")
                        return@primaryButton
                    }
                    val bmp = BarcodeEngine.generateQrBitmap(content, 720)
                    if (bmp != null) {
                        qrImage.setImageBitmap(bmp)
                        qrImage.visibility = View.VISIBLE
                        val out = File(ctx.cacheDir, "qr_out/Obscura_QR_${System.currentTimeMillis() % 10000}.png")
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        lastQrFile = out
                        host.saveToLibrary(out.absolutePath, out.name, "image/png")
                        shareQrBtn.visibility = View.VISIBLE
                        host.showMessage("QR Code dibuat & disimpan")
                    }
                }
                qrImage = ImageView(ctx).apply {
                    visibility = View.GONE
                    adjustViewBounds = true
                    layoutParams = LinearLayout.LayoutParams(
                        DarkroomUi.dp(ctx, 220),
                        DarkroomUi.dp(ctx, 220),
                    ).apply {
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                        topMargin = DarkroomUi.dp(ctx, 8)
                        bottomMargin = DarkroomUi.dp(ctx, 10)
                    }
                }
                addView(qrImage)
                shareQrBtn = secondaryButton("Bagikan QR PNG") {
                    lastQrFile?.let { host.shareFile(it.absolutePath, "image/png") }
                }.apply { visibility = View.GONE }
            }.apply { visibility = View.GONE }
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
