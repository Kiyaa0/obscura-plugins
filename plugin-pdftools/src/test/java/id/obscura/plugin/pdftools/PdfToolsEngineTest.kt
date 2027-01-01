package id.obscura.plugin.pdftools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfToolsEngineTest {

    @Test
    fun parsePageRange_handlesSinglePagesAndRanges() {
        assertEquals(listOf(1, 2, 3, 5, 7, 8), PdfToolsEngine.parsePageRange("1-3, 5, 7-8", 10))
        assertEquals(listOf(4), PdfToolsEngine.parsePageRange("4", 4))
    }

    @Test
    fun parsePageRange_rejectsOutOfBoundsAndMalformedInput() {
        assertNull(PdfToolsEngine.parsePageRange("", 10))
        assertNull(PdfToolsEngine.parsePageRange("0-2", 10))
        assertNull(PdfToolsEngine.parsePageRange("1-11", 10))
        assertNull(PdfToolsEngine.parsePageRange("5-2", 10))
        assertNull(PdfToolsEngine.parsePageRange("abc", 10))
    }

    @Test
    fun sanitizeFileName_enforcesPdfExtension() {
        assertEquals("Gabungan_2026.pdf", PdfToolsEngine.sanitizeFileName("Gabungan_2026.PDF", "Obscura"))
        assertEquals("Laporan_01.pdf", PdfToolsEngine.sanitizeFileName("Laporan/01", "Obscura"))
    }
}
