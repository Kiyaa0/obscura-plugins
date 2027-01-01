package id.obscura.plugin.archive

import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveEngineTest {
    @Test
    fun makeUniqueEntryName_deduplicatesCollisions() {
        val used = HashSet<String>()
        assertEquals("ktp.pdf", ArchiveEngine.makeUniqueEntryName("ktp.pdf", used))
        assertEquals("ktp_1.pdf", ArchiveEngine.makeUniqueEntryName("ktp.pdf", used))
        assertEquals("ktp_2.pdf", ArchiveEngine.makeUniqueEntryName("ktp.pdf", used))
    }
}
