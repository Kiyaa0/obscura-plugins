package id.obscura.plugin.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class AiEngineTest {
    @Test
    fun buildPrompt_includesTaskInstructionAndDocumentText() {
        val prompt = AiEngine.buildPrompt(AiTask.QA, "Total tagihan Rp 250.000", "Berapa total?")
        assertTrue(prompt.contains("Berapa total?"))
        assertTrue(prompt.contains("Rp 250.000"))
    }
}
