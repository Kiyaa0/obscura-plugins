package id.obscura.plugin.ai

import android.content.ClipData
import android.content.ClipboardManager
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

class AiDynamicPlugin : ObscuraDynamicPlugin {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun createView(host: ObscuraPluginHost): View {
        val ctx = host.activity as Context
        AiEngine.ensurePdfBoxInit(host.pluginContext as Context)

        var config = AiEngine.loadConfig(ctx)
        var task = AiTask.SUMMARIZE
        var lastAnswer = ""

        return DarkroomUi.screen(
            ctx = ctx,
            title = "Asisten AI (BYOK)",
            subtitle = "Pakai API key Gemini / OpenAI-compatible milikmu sendiri",
            onBack = host::close,
        ) {
            lateinit var apiKeyInput: android.widget.EditText
            lateinit var modelInput: android.widget.EditText
            lateinit var endpointInput: android.widget.EditText
            lateinit var docInput: android.widget.EditText
            lateinit var questionInput: android.widget.EditText
            lateinit var resultText: android.widget.TextView
            lateinit var copyBtn: android.widget.Button

            card {
                label("PENGATURAN API KEY (TERSIPAN LOKAL DI HP)", DarkroomUi.DIM, 11f, bold = true)
                chipRow(
                    listOf("Google Gemini", "OpenAI-Compatible"),
                    if (config.provider == AiProvider.GEMINI) 0 else 1,
                ) { idx ->
                    val prov = if (idx == 0) AiProvider.GEMINI else AiProvider.OPENAI_COMPATIBLE
                    config = config.copy(provider = prov)
                    endpointInput.visibility = if (prov == AiProvider.OPENAI_COMPATIBLE) View.VISIBLE else View.GONE
                    if (prov == AiProvider.GEMINI && modelInput.text.toString() == AiConfig.DEFAULT_OPENAI_MODEL) {
                        modelInput.setText(AiConfig.DEFAULT_GEMINI_MODEL)
                    } else if (prov == AiProvider.OPENAI_COMPATIBLE && modelInput.text.toString() == AiConfig.DEFAULT_GEMINI_MODEL) {
                        modelInput.setText(AiConfig.DEFAULT_OPENAI_MODEL)
                    }
                }
                apiKeyInput = inputField("API Key kamu (AIza... / sk-...)", config.apiKey, password = true)
                modelInput = inputField("Nama model", config.model)
                endpointInput = inputField("Endpoint URL", config.customEndpoint).apply {
                    visibility = if (config.provider == AiProvider.OPENAI_COMPATIBLE) View.VISIBLE else View.GONE
                }
                secondaryButton("Simpan Pengaturan API Key") {
                    config = config.copy(
                        apiKey = apiKeyInput.text.toString().trim(),
                        model = modelInput.text.toString().trim(),
                        customEndpoint = endpointInput.text.toString().trim(),
                    )
                    AiEngine.saveConfig(ctx, config)
                    host.showMessage("Pengaturan API key tersimpan lokal")
                }
            }

            card {
                label("TEKS DOKUMEN", DarkroomUi.DIM, 11f, bold = true)
                secondaryButton("Ambil Teks dari PDF") {
                    host.pickFiles(arrayOf("application/pdf"), false) { uris ->
                        val uri = uris.firstOrNull()?.let { Uri.parse(it) } ?: return@pickFiles
                        resultText.text = "Membaca teks PDF..."
                        scope.launch {
                            AiEngine.extractPdfText(ctx, uri).fold(
                                onSuccess = { txt ->
                                    docInput.setText(txt)
                                    resultText.text = "Berhasil ekstrak ${txt.length} karakter dari PDF."
                                },
                                onFailure = { err ->
                                    resultText.setTextColor(DarkroomUi.DANGER)
                                    resultText.text = "Gagal baca PDF: ${err.message}"
                                },
                            )
                        }
                    }
                }
                docInput = inputField("Tempel atau muat teks dokumen di sini...", multiline = true)

                label("TUGAS AI", DarkroomUi.DIM, 11f, bold = true)
                chipRow(listOf("Ringkas", "Tanya Jawab", "Rapikan Teks"), 0) { idx ->
                    task = AiTask.entries[idx]
                    questionInput.visibility = if (task == AiTask.QA) View.VISIBLE else View.GONE
                }
                questionInput = inputField("Tulis pertanyaan tentang dokumen...").apply {
                    visibility = View.GONE
                }
            }

            primaryButton("Jalankan Asisten AI") {
                config = config.copy(
                    apiKey = apiKeyInput.text.toString().trim(),
                    model = modelInput.text.toString().trim(),
                    customEndpoint = endpointInput.text.toString().trim(),
                )
                if (config.apiKey.isEmpty()) {
                    host.showMessage("Masukkan API key kamu dulu di atas")
                    return@primaryButton
                }
                val docText = docInput.text.toString().trim()
                if (docText.isEmpty()) {
                    host.showMessage("Pilih PDF atau masukkan teks dokumen dulu")
                    return@primaryButton
                }
                AiEngine.saveConfig(ctx, config)
                resultText.setTextColor(DarkroomUi.ACCENT)
                resultText.text = "Menghubungi provider AI kamu..."
                scope.launch {
                    AiEngine.runPrompt(config, task, docText, questionInput.text.toString()).fold(
                        onSuccess = { ans ->
                            lastAnswer = ans
                            resultText.setTextColor(DarkroomUi.PAPER)
                            resultText.text = ans
                            copyBtn.visibility = View.VISIBLE
                        },
                        onFailure = { err ->
                            resultText.setTextColor(DarkroomUi.DANGER)
                            resultText.text = "Gagal: ${err.message}"
                        },
                    )
                }
            }

            card {
                label("HASIL AI", DarkroomUi.DIM, 11f, bold = true)
                resultText = label("Hasil analisis AI akan tampil di sini.", DarkroomUi.MUTED, 13f)
                copyBtn = secondaryButton("Salin Hasil") {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Obscura AI", lastAnswer))
                    host.showMessage("Hasil disalin")
                }.apply { visibility = View.GONE }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
    }
}
