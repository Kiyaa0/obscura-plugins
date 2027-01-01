package id.obscura.contract

/**
 * Pure contract callback interface for returning picked content:// URI strings
 * across a DexClassLoader boundary without relying on kotlin.jvm.functions.Function1
 * (which R8 can rename/obfuscate independently in Core and plugin APKs).
 */
fun interface ObscuraFilePickerCallback {
    fun onFilesPicked(uris: List<String>)
}

/**
 * Host bridge passed from Obscura Core's PluginHostActivity into a dynamically
 * loaded in-app plugin (via DexClassLoader). Uses only JDK and contract types so
 * :core-contract stays R8-safe across independently minified APKs.
 */
interface ObscuraPluginHost {
    /** Android ComponentActivity hosting the plugin UI. */
    val activity: Any

    /** Context whose AssetManager/Resources point to the plugin APK (for PDFBox/assets). */
    val pluginContext: Any

    /** Action requested by the user (e.g., ObscuraContract.Actions.MERGE_PDF). */
    val action: String

    /** Optional initial content:// URI strings passed by Obscura Core. */
    val inputUris: List<String>

    /** Opens Android's system document picker and returns selected content:// URI strings. */
    fun pickFiles(
        mimeTypes: Array<String>,
        multiple: Boolean,
        callback: ObscuraFilePickerCallback,
    )

    /** Copies a generated file into Obscura's Darkroom document library. */
    fun saveToLibrary(
        sourcePath: String,
        displayName: String,
        mimeType: String,
    ): Boolean

    /** Shares a generated file via Obscura Core's FileProvider. */
    fun shareFile(
        sourcePath: String,
        mimeType: String,
    )

    /** Displays a short status message to the user. */
    fun showMessage(message: String)

    /** Closes the plugin screen and returns to Obscura. */
    fun close()
}

/**
 * Entry point implemented by every dynamically loaded Obscura plugin.
 * Must have a public no-arg constructor and be kept in ProGuard/R8 rules.
 */
interface ObscuraDynamicPlugin {
    /** Creates and returns the root android.view.View for the plugin UI. */
    fun createView(host: ObscuraPluginHost): Any

    /** Called when the host activity is destroyed to release resources/coroutines. */
    fun onDestroy() {}
}
