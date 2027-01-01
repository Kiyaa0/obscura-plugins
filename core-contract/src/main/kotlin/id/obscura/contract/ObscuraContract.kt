package id.obscura.contract

/**
 * Shared IPC contract constants between Obscura Core and modular plugin APKs.
 * All plugin communication requires signature-level permission verification.
 */
object ObscuraContract {
    const val CONTRACT_VERSION = 2

    const val PERMISSION_PLUGIN = "id.obscura.permission.PLUGIN_IPC"

    /**
     * Public plugin catalog endpoint used only when the user manually
     * triggers refresh/download inside Plugin Hub.
     */
    const val DEFAULT_CATALOG_URL =
        "https://raw.githubusercontent.com/Kiyaa0/obscura-plugins/main/index.json"

    object PluginPackages {
        const val PDF_TOOLS = "id.obscura.plugin.pdftools"
        const val SECURITY = "id.obscura.plugin.security"
        const val OCR = "id.obscura.plugin.ocr"
        const val CONVERT = "id.obscura.plugin.convert"
        const val ANNOTATE = "id.obscura.plugin.annotate"
        const val MEDIA = "id.obscura.plugin.media"
        const val BARCODE = "id.obscura.plugin.barcode"
        const val ARCHIVE = "id.obscura.plugin.archive"
        const val AI = "id.obscura.plugin.ai"
    }

    /**
     * AndroidManifest <meta-data> keys declared by plugin APKs so Core can
     * inspect compatibility via PackageManager without waking the plugin process.
     */
    object ManifestMeta {
        const val CONTRACT_VERSION = "id.obscura.meta.CONTRACT_VERSION"
        const val SUPPORTED_ACTIONS = "id.obscura.meta.SUPPORTED_ACTIONS"
    }

    object Actions {
        const val MERGE_PDF = "id.obscura.action.MERGE_PDF"
        const val SPLIT_PDF = "id.obscura.action.SPLIT_PDF"
        const val ORGANIZE_PDF = "id.obscura.action.ORGANIZE_PDF"
        const val COMPRESS_PDF = "id.obscura.action.COMPRESS_PDF"
        const val CROP_PDF = "id.obscura.action.CROP_PDF"
        const val PAGE_NUMBERS = "id.obscura.action.PAGE_NUMBERS"
        const val REPAIR_PDF = "id.obscura.action.REPAIR_PDF"

        const val PROTECT_PDF = "id.obscura.action.PROTECT_PDF"
        const val UNLOCK_PDF = "id.obscura.action.UNLOCK_PDF"
        const val SIGN_PDF = "id.obscura.action.SIGN_PDF"
        const val WATERMARK_PDF = "id.obscura.action.WATERMARK_PDF"
        const val REDACT_PDF = "id.obscura.action.REDACT_PDF"
        const val STRIP_METADATA = "id.obscura.action.STRIP_METADATA"

        const val EXTRACT_TEXT = "id.obscura.action.EXTRACT_TEXT"
        const val SEARCHABLE_PDF = "id.obscura.action.SEARCHABLE_PDF"

        const val CONVERT_TO_PDF = "id.obscura.action.CONVERT_TO_PDF"
        const val CONVERT_PDFA = "id.obscura.action.CONVERT_PDFA"

        const val ANNOTATE_PDF = "id.obscura.action.ANNOTATE_PDF"
        const val PROCESS_MEDIA = "id.obscura.action.PROCESS_MEDIA"
        const val SCAN_BARCODE = "id.obscura.action.SCAN_BARCODE"
        const val GENERATE_QR = "id.obscura.action.GENERATE_QR"
        const val ARCHIVE_FILES = "id.obscura.action.ARCHIVE_FILES"
        const val AI_ASSIST = "id.obscura.action.AI_ASSIST"
    }

    object Extras {
        const val CONTRACT_VERSION = "id.obscura.extra.CONTRACT_VERSION"
        const val INPUT_URIS = "id.obscura.extra.INPUT_URIS"
        const val OUTPUT_URI = "id.obscura.extra.OUTPUT_URI"
        const val OUTPUT_NAME = "id.obscura.extra.OUTPUT_NAME"
        const val OPTIONS_JSON = "id.obscura.extra.OPTIONS_JSON"
        const val RESULT_URI = "id.obscura.result.URI"
        const val RESULT_TEXT = "id.obscura.result.TEXT"
        const val RESULT_ERROR = "id.obscura.result.ERROR"
    }
}
