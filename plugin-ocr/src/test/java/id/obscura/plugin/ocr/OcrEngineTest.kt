package id.obscura.plugin.ocr

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrEngineTest {

    @Test
    fun sanitizeFileName_handlesTxtAndPdfExtensions() {
        assertEquals("Catatan_OCR.txt", OcrEngine.sanitizeFileName("Catatan_OCR.TXT", "OCR", "txt"))
        assertEquals("Arsip_01.pdf", OcrEngine.sanitizeFileName("Arsip/01", "Searchable", "pdf"))
    }

    @Test
    fun sanitizeAsciiForPdfFont_cleansUnsupportedGlyphs() {
        assertEquals("Nomor 12345", OcrEngine.sanitizeAsciiForPdfFont("Nomor 12345\u200B"))
    }
}
