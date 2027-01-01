package id.obscura.plugin.security

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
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
import org.json.JSONArray
import java.io.File

class SecurityDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        SecurityEngine.ensureInit(host.pluginContext as Context)

        // 0 = Kunci, 1 = Buka, 2 = Watermark, 3 = Metadata, 4 = Tanda Tangan, 5 = Sensor Permanen
        var mode = when (host.action) {
            ObscuraContract.Actions.UNLOCK_PDF -> 1
            ObscuraContract.Actions.WATERMARK_PDF -> 2
            ObscuraContract.Actions.STRIP_METADATA -> 3
            ObscuraContract.Actions.SIGN_PDF -> 4
            ObscuraContract.Actions.REDACT_PDF -> 5
            else -> 0
        }
        var selectedUri: Uri? = host.inputUris.firstOrNull()?.let { Uri.parse(it) }
        var placement = SignaturePlacement.BOTTOM_RIGHT
        var redactArea = 0 // 0 = Atas, 1 = Tengah, 2 = Bawah
        var lastPdf: File? = null

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Keamanan & TTD PDF",
            subtitle = "Enkripsi AES-256, Buka Kunci, Watermark, Metadata, & TTD Tersimpan",
            onBack = host::close,
        ) {
            lateinit var fileInfo: android.widget.TextView
            lateinit var textInput: android.widget.EditText
            lateinit var signCard: LinearLayout
            lateinit var redactCard: LinearLayout
            lateinit var sigPad: SignaturePadView
            lateinit var statusText: android.widget.TextView
            lateinit var shareBtn: android.widget.Button

            fun updateModeUi() {
                signCard.visibility = if (mode == 4) View.VISIBLE else View.GONE
                redactCard.visibility = if (mode == 5) View.VISIBLE else View.GONE
                when (mode) {
                    0 -> {
                        textInput.visibility = View.VISIBLE
                        textInput.hint = "Masukkan kata sandi baru (AES-256)..."
                    }
                    1 -> {
                        textInput.visibility = View.VISIBLE
                        textInput.hint = "Masukkan kata sandi PDF saat ini..."
                    }
                    2 -> {
                        textInput.visibility = View.VISIBLE
                        textInput.hint = "Teks watermark (contoh: RAHASIA)"
                        if (textInput.text.isBlank()) textInput.setText("CONFIDENTIAL")
                    }
                    else -> {
                        textInput.visibility = View.GONE
                    }
                }
            }

            chipRow(listOf("Kunci", "Buka", "Watermark", "Metadata", "TTD", "Sensor"), mode) { idx ->
                mode = idx
                updateModeUi()
            }

            card {
                label("DOKUMEN PDF", DarkroomUi.DIM, 11f, bold = true)
                fileInfo = label(
                    selectedUri?.let { SecurityEngine.readDisplayName(ctx, it) } ?: "Belum ada PDF dipilih",
                    DarkroomUi.PAPER,
                    14f,
                )
                secondaryButton("Pilih PDF") {
                    host.pickFiles(arrayOf("application/pdf"), false) { uris ->
                        selectedUri = uris.firstOrNull()?.let { Uri.parse(it) }
                        fileInfo.text = selectedUri?.let { SecurityEngine.readDisplayName(ctx, it) }
                            ?: "Belum ada PDF dipilih"
                    }
                }
                textInput = inputField("Kata sandi / teks...")
            }

            signCard = card {
                label("TANDA TANGAN (OTOMATIS TERSIMPAN LOKAL)", DarkroomUi.DIM, 11f, bold = true)
                sigPad = SignaturePadView(ctx).apply {
                    loadSavedStrokes(ctx)?.let { setStrokes(it) }
                    val density = ctx.resources.displayMetrics.density
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (160 * density).toInt(),
                    )
                    background = GradientDrawable().apply {
                        setColor(Color.WHITE)
                        cornerRadius = 8 * density
                    }
                }
                addView(sigPad)

                label("POSISI DI HALAMAN", DarkroomUi.DIM, 11f, bold = true)
                chipRow(listOf("Kanan Bawah", "Tengah Bawah", "Kiri Bawah"), 0) { idx ->
                    placement = when (idx) {
                        1 -> SignaturePlacement.BOTTOM_CENTER
                        2 -> SignaturePlacement.BOTTOM_LEFT
                        else -> SignaturePlacement.BOTTOM_RIGHT
                    }
                }

                secondaryButton("Simpan TTD untuk Dipakai Ulang") {
                    val strokes = sigPad.exportNormalizedStrokes()
                    if (strokes.isEmpty()) {
                        host.showMessage("Gambar tanda tangan terlebih dulu")
                    } else {
                        saveStrokes(ctx, strokes)
                        host.showMessage("Tanda tangan tersimpan lokal!")
                    }
                }
                secondaryButton("Bersihkan Kanvas") {
                    sigPad.clear()
                    clearSavedStrokes(ctx)
                }
            }

            redactCard = card {
                label("AREA SENSOR PERMANEN (HALAMAN 1, RASTERIZED)", DarkroomUi.DIM, 11f, bold = true)
                chipRow(listOf("Bagian Atas", "Bagian Tengah", "Bagian Bawah"), 0) { idx ->
                    redactArea = idx
                }
                label(
                    "Area yang dipilih ditutup hitam pekat & dirasterisasi agar teks asli tidak dapat disalin lagi.",
                    DarkroomUi.MUTED,
                    12f,
                )
            }

            updateModeUi()
            statusText = label("Enkripsi & tanda tangan berjalan 100% offline.", DarkroomUi.MUTED, 12f)

            primaryButton("Terapkan ke PDF") {
                val uri = selectedUri
                if (uri == null) {
                    host.showMessage("Pilih file PDF dulu")
                    return@primaryButton
                }
                val value = textInput.text.toString().trim()
                if (mode in 0..2 && value.isEmpty()) {
                    host.showMessage("Isi kolom input terlebih dulu")
                    return@primaryButton
                }
                val strokes = if (mode == 4) sigPad.exportNormalizedStrokes() else emptyList()
                if (mode == 4 && strokes.isEmpty()) {
                    host.showMessage("Gambar tanda tangan dulu di kanvas")
                    return@primaryButton
                }
                if (mode == 4) saveStrokes(ctx, strokes)

                statusText.setTextColor(DarkroomUi.ACCENT)
                statusText.text = "Memproses PDF..."
                scope.launch {
                    val stamp = System.currentTimeMillis() % 10000
                    val res = when (mode) {
                        0 -> SecurityEngine.protectPdf(ctx, uri, value, File(ctx.cacheDir, "sec/Obscura_Kunci_$stamp.pdf"))
                        1 -> SecurityEngine.unlockPdf(ctx, uri, value, File(ctx.cacheDir, "sec/Obscura_Terbuka_$stamp.pdf"))
                        2 -> SecurityEngine.watermarkPdf(ctx, uri, value, File(ctx.cacheDir, "sec/Obscura_Watermark_$stamp.pdf"))
                        3 -> SecurityEngine.stripMetadata(ctx, uri, File(ctx.cacheDir, "sec/Obscura_Bersih_$stamp.pdf"))
                        4 -> SecurityEngine.signPdf(ctx, uri, strokes, placement, File(ctx.cacheDir, "sec/Obscura_TTD_$stamp.pdf"))
                        else -> {
                            val box = when (redactArea) {
                                1 -> RedactionBox(0.08f, 0.40f, 0.92f, 0.58f)
                                2 -> RedactionBox(0.08f, 0.74f, 0.92f, 0.92f)
                                else -> RedactionBox(0.08f, 0.08f, 0.92f, 0.24f)
                            }
                            SecurityEngine.redactPdf(ctx, uri, mapOf(0 to listOf(box)), File(ctx.cacheDir, "sec/Obscura_Sensor_$stamp.pdf"))
                        }
                    }
                    res.fold(
                        onSuccess = { out ->
                            lastPdf = out
                            host.saveToLibrary(out.absolutePath, out.name, "application/pdf")
                            statusText.setTextColor(DarkroomUi.SUCCESS)
                            statusText.text = "Berhasil! ${out.name} disimpan ke Obscura."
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

    private fun signatureFile(context: Context): File =
        File(context.filesDir, "obscura_saved_signature.json")

    private fun saveStrokes(context: Context, strokes: List<List<StrokePoint>>) {
        runCatching {
            val root = JSONArray()
            strokes.forEach { stroke ->
                val arr = JSONArray()
                stroke.forEach { pt ->
                    arr.put(JSONArray().put(pt.x.toDouble()).put(pt.y.toDouble()))
                }
                root.put(arr)
            }
            signatureFile(context).writeText(root.toString(), Charsets.UTF_8)
        }
    }

    private fun loadSavedStrokes(context: Context): List<List<StrokePoint>>? = runCatching {
        val f = signatureFile(context)
        if (!f.isFile) return null
        val root = JSONArray(f.readText(Charsets.UTF_8))
        val out = mutableListOf<List<StrokePoint>>()
        for (i in 0 until root.length()) {
            val sArr = root.optJSONArray(i) ?: continue
            val pts = mutableListOf<StrokePoint>()
            for (j in 0 until sArr.length()) {
                val p = sArr.optJSONArray(j) ?: continue
                pts.add(StrokePoint(p.optDouble(0).toFloat(), p.optDouble(1).toFloat()))
            }
            if (pts.isNotEmpty()) out.add(pts)
        }
        out.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun clearSavedStrokes(context: Context) {
        runCatching { signatureFile(context).delete() }
    }

    private class SignaturePadView(context: Context) : View(context) {
        private val strokes = mutableListOf<MutableList<StrokePoint>>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111317")
            style = Paint.Style.STROKE
            strokeWidth = 6f * context.resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun setStrokes(normalized: List<List<StrokePoint>>) {
            strokes.clear()
            normalized.forEach { s -> strokes.add(s.toMutableList()) }
            invalidate()
        }

        fun clear() {
            strokes.clear()
            invalidate()
        }

        fun exportNormalizedStrokes(): List<List<StrokePoint>> =
            strokes.filter { it.isNotEmpty() }.map { it.toList() }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val w = width.coerceAtLeast(1).toFloat()
            val h = height.coerceAtLeast(1).toFloat()
            val nx = (event.x / w).coerceIn(0f, 1f)
            val ny = (event.y / h).coerceIn(0f, 1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    strokes.add(mutableListOf(StrokePoint(nx, ny)))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    strokes.lastOrNull()?.add(StrokePoint(nx, ny))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val path = Path()
            for (stroke in strokes) {
                if (stroke.isEmpty()) continue
                path.reset()
                path.moveTo(stroke[0].x * w, stroke[0].y * h)
                for (i in 1 until stroke.size) {
                    path.lineTo(stroke[i].x * w, stroke[i].y * h)
                }
                canvas.drawPath(path, paint)
            }
        }
    }
}
