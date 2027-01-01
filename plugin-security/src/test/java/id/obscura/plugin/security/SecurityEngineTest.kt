package id.obscura.plugin.security

import org.junit.Assert.assertEquals
import org.junit.Test

class SecurityEngineTest {

    @Test
    fun sanitizeAsciiWatermark_stripsNonAsciiSafely() {
        assertEquals("RAHASIA 2026", SecurityEngine.sanitizeAsciiWatermark("  RAHASIA 2026  "))
        assertEquals("VERIFIKASI", SecurityEngine.sanitizeAsciiWatermark("VERIFIKASI\u2022"))
    }

    @Test
    fun sanitizeFileName_enforcesPdfExtension() {
        assertEquals("Kontrak_Final.pdf", SecurityEngine.sanitizeFileName("Kontrak_Final.pdf", "Sec"))
        assertEquals("KTP_Aman.pdf", SecurityEngine.sanitizeFileName("KTP/Aman", "Sec"))
    }
}
