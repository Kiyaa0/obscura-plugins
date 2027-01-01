package id.obscura.plugin.barcode

import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeEngineTest {
    @Test
    fun generateQrBitmap_returnsNullForBlankInput() {
        assertNull(BarcodeEngine.generateQrBitmap("   "))
    }
}
