package id.obscura.plugin.annotate

import org.junit.Assert.assertEquals
import org.junit.Test

class AnnotateEngineTest {
    @Test
    fun highlightRect_normalizesInvertedCoordinates() {
        val norm = HighlightRect(0.8f, 0.7f, 0.2f, 0.1f).normalized()
        assertEquals(0.2f, norm.left, 0.0001f)
        assertEquals(0.1f, norm.top, 0.0001f)
        assertEquals(0.8f, norm.right, 0.0001f)
        assertEquals(0.7f, norm.bottom, 0.0001f)
    }
}
