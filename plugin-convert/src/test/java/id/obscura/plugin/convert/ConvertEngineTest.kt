package id.obscura.plugin.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertEngineTest {

    @Test
    fun parseMarkdownOrPlain_extractsHeadingsBulletsDividersAndParagraphs() {
        val sample = """
            # Obscura
            
            Dari **gelap**, jadi jelas.
            
            ---
            
            ## Prinsip
            - Tertutup
            * Sedikit
        """.trimIndent()

        val blocks = ConvertEngine.parseMarkdownOrPlain(sample)
        assertEquals(6, blocks.size)
        assertEquals(DocBlock.Heading(1, "Obscura"), blocks[0])
        assertEquals(DocBlock.Paragraph("Dari gelap, jadi jelas."), blocks[1])
        assertTrue(blocks[2] is DocBlock.Divider)
        assertEquals(DocBlock.Heading(2, "Prinsip"), blocks[3])
        assertEquals(DocBlock.Bullet("Tertutup"), blocks[4])
        assertEquals(DocBlock.Bullet("Sedikit"), blocks[5])
    }

    @Test
    fun sanitizeFileName_enforcesPdfExtension() {
        assertEquals("Catatan_Rapat.pdf", ConvertEngine.sanitizeFileName("Catatan/Rapat", "Doc"))
    }
}
