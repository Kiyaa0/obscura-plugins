package id.obscura.plugin.ocr

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import id.obscura.contract.ObscuraContract
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgColor = Color(0xFF14161A)
private val SurfaceColor = Color(0xFF1C1F26)
private val WellColor = Color(0xFF232730)
private val AccentColor = Color(0xFFFFD27A)
private val AccentDimColor = Color(0x21FFD27A)
private val PaperColor = Color(0xFFF5F1E8)
private val MutedColor = Color(0xFFC9C2B0)
private val DimColor = Color(0xFF9A958A)
private val OutlineColor = Color(0x1AF5F1E8)
private val OutlineStrongColor = Color(0x2CF5F1E8)
private val SuccessColor = Color(0xFF81C784)

private enum class OcrMode {
    EXTRACT_TEXT,
    SEARCHABLE_PDF,
}

class OcrActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )

        val initialMode = if (intent?.action == ObscuraContract.Actions.SEARCHABLE_PDF) {
            OcrMode.SEARCHABLE_PDF
        } else {
            OcrMode.EXTRACT_TEXT
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AccentColor,
                    onPrimary = BgColor,
                    background = BgColor,
                    onBackground = PaperColor,
                    surface = SurfaceColor,
                    onSurface = PaperColor,
                ),
            ) {
                OcrScreen(
                    initialMode = initialMode,
                    onClose = { finish() },
                    onShareText = ::sharePlainText,
                    onSharePdf = ::sharePdfFile,
                )
            }
        }
    }

    private fun sharePlainText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.action_share_text)))
    }

    private fun sharePdfFile(file: File) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.action_share_pdf)))
    }
}

@Composable
private fun OcrScreen(
    initialMode: OcrMode,
    onClose: () -> Unit,
    onShareText: (String) -> Unit,
    onSharePdf: (File) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var mode by remember { mutableStateOf(initialMode) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var inputKind by remember { mutableStateOf(OcrInputKind.IMAGE) }
    var outputName by remember { mutableStateOf(defaultOutputName(initialMode)) }
    var isProcessing by remember { mutableStateOf(false) }
    var extractedText by remember { mutableStateOf<String?>(null) }
    var searchablePdf by remember { mutableStateOf<File?>(null) }

    val errorMsg = stringResource(R.string.error_generic)
    val copiedMsg = stringResource(R.string.copied_notice)
    val savedTxtMsg = stringResource(R.string.saved_txt_notice)
    val savedPdfMsg = stringResource(R.string.saved_pdf_notice)

    fun showSnack(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            inputKind = OcrInputKind.IMAGE
            extractedText = null
            searchablePdf = null
        }
    }

    val pdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            inputKind = OcrInputKind.PDF
            extractedText = null
            searchablePdf = null
        }
    }

    Scaffold(
        containerColor = BgColor,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(snackbarData = data, containerColor = SurfaceColor, contentColor = PaperColor)
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.plugin_app_name),
                        color = PaperColor,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.plugin_badge_offline),
                        color = AccentColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
                TextButton(onClick = onClose, enabled = !isProcessing) {
                    Text(text = stringResource(R.string.action_close), color = MutedColor)
                }
            }
            HorizontalDivider(color = OutlineColor)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OcrMode.entries.forEach { entry ->
                    val selected = entry == mode
                    val labelRes = if (entry == OcrMode.EXTRACT_TEXT) R.string.mode_extract else R.string.mode_searchable
                    val shape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .background(if (selected) AccentDimColor else SurfaceColor)
                            .border(1.dp, if (selected) AccentColor.copy(alpha = 0.7f) else OutlineColor, shape)
                            .clickable(enabled = !isProcessing) {
                                mode = entry
                                outputName = defaultOutputName(entry)
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            color = if (selected) AccentColor else MutedColor,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        text = stringResource(
                            if (mode == OcrMode.EXTRACT_TEXT) R.string.extract_desc else R.string.searchable_desc,
                        ),
                        color = MutedColor,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OcrSecondaryButton(
                            text = stringResource(R.string.pick_image_button),
                            enabled = !isProcessing,
                            onClick = {
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                        OcrSecondaryButton(
                            text = stringResource(R.string.pick_pdf_button),
                            enabled = !isProcessing,
                            onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                selectedUri?.let { uri ->
                    item {
                        val name = remember(uri) { OcrEngine.readDisplayName(context, uri) }
                        val tag = if (inputKind == OcrInputKind.PDF) "PDF" else "GAMBAR"
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = WellColor,
                            border = BorderStroke(1.dp, OutlineStrongColor),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = tag,
                                    color = AccentColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                )
                                Text(
                                    text = name,
                                    color = PaperColor,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                extractedText?.let { text ->
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SurfaceColor,
                            border = BorderStroke(1.dp, SuccessColor.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.result_text_title),
                                    color = SuccessColor,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                SelectionContainer {
                                    Text(
                                        text = text.ifEmpty { stringResource(R.string.result_empty_text) },
                                        color = PaperColor,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                    )
                                }
                                if (text.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OcrPrimaryButton(
                                            text = stringResource(R.string.action_copy_text),
                                            enabled = true,
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("Obscura OCR", text))
                                                showSnack(copiedMsg)
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                        OcrSecondaryButton(
                                            text = stringResource(R.string.action_share_text),
                                            enabled = true,
                                            onClick = { onShareText(text) },
                                        )
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        OcrSecondaryButton(
                                            text = stringResource(R.string.action_save_txt),
                                            enabled = true,
                                            onClick = {
                                                scope.launch {
                                                    val ok = OcrEngine.saveTextToPublicDocuments(context, outputName, text).isSuccess
                                                    showSnack(if (ok) savedTxtMsg else errorMsg)
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                searchablePdf?.let { pdf ->
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = SurfaceColor,
                            border = BorderStroke(1.dp, SuccessColor.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.result_pdf_title),
                                    color = SuccessColor,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = pdf.name,
                                    color = PaperColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        OcrPrimaryButton(
                                            text = stringResource(R.string.action_save_pdf),
                                            enabled = !isProcessing,
                                            onClick = {
                                                scope.launch {
                                                    val ok = OcrEngine.savePdfToPublicDocuments(context, pdf).isSuccess
                                                    showSnack(if (ok) savedPdfMsg else errorMsg)
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    OcrSecondaryButton(
                                        text = stringResource(R.string.action_share_pdf),
                                        enabled = !isProcessing,
                                        onClick = { onSharePdf(pdf) },
                                        modifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Modifier else Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceColor)
                    .border(1.dp, OutlineColor)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val ext = if (mode == OcrMode.EXTRACT_TEXT) ".txt" else ".pdf"
                val shape = RoundedCornerShape(11.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(BgColor)
                        .border(1.dp, OutlineStrongColor, shape)
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (outputName.isEmpty()) {
                            Text(text = stringResource(R.string.output_name_label), color = DimColor, fontSize = 13.5.sp)
                        }
                        BasicTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            enabled = !isProcessing,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = PaperColor),
                            cursorBrush = SolidColor(AccentColor),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(text = ext, color = DimColor, fontSize = 13.sp)
                }

                if (isProcessing) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            color = AccentColor,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(text = stringResource(R.string.processing_label), color = PaperColor, fontSize = 13.5.sp)
                    }
                } else {
                    OcrPrimaryButton(
                        text = stringResource(
                            if (mode == OcrMode.EXTRACT_TEXT) R.string.action_run_ocr else R.string.action_build_searchable,
                        ),
                        enabled = selectedUri != null,
                        onClick = {
                            val src = selectedUri ?: return@OcrPrimaryButton
                            isProcessing = true
                            scope.launch {
                                if (mode == OcrMode.EXTRACT_TEXT) {
                                    val res = OcrEngine.extractText(context, src, inputKind)
                                    isProcessing = false
                                    res.fold(
                                        onSuccess = { extractedText = it },
                                        onFailure = { showSnack(errorMsg) },
                                    )
                                } else {
                                    val outDir = File(context.cacheDir, "outputs").apply { mkdirs() }
                                    val outFile = File(outDir, OcrEngine.sanitizeFileName(outputName, "Searchable", "pdf"))
                                    val res = OcrEngine.createSearchablePdf(context, src, inputKind, outFile)
                                    isProcessing = false
                                    res.fold(
                                        onSuccess = { searchablePdf = it },
                                        onFailure = { showSnack(errorMsg) },
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun OcrPrimaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(13.dp)
    Surface(
        modifier = modifier.clip(shape).clickable(enabled = enabled, onClick = onClick),
        shape = shape,
        color = if (enabled) AccentColor else WellColor,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = if (enabled) BgColor else DimColor,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun OcrSecondaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = modifier.clip(shape).clickable(enabled = enabled, onClick = onClick),
        shape = shape,
        color = WellColor,
        border = BorderStroke(1.dp, OutlineStrongColor),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = if (enabled) PaperColor else DimColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

private fun defaultOutputName(mode: OcrMode): String {
    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
    return if (mode == OcrMode.EXTRACT_TEXT) "OCR_$stamp" else "Searchable_$stamp"
}
