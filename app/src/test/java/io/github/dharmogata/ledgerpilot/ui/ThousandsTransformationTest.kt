package io.github.dharmogata.ledgerpilot.ui

import androidx.compose.ui.text.AnnotatedString
import io.github.dharmogata.ledgerpilot.ui.components.ThousandsTransformation
import org.junit.Assert.assertEquals
import org.junit.Test

class ThousandsTransformationTest {
    private fun t(s: String) = ThousandsTransformation.filter(AnnotatedString(s))

    @Test
    fun `groups digits in threes`() {
        assertEquals("", t("").text.text)
        assertEquals("850", t("850").text.text)
        assertEquals("850,000", t("850000").text.text)
        assertEquals("1,234,567", t("1234567").text.text)
    }

    @Test
    fun `the cursor stays after the digit just typed`() {
        val m = t("1234567").offsetMapping
        assertEquals(listOf(0, 1, 3, 4, 5, 7, 8, 9), (0..7).map { m.originalToTransformed(it) })
        // Every transformed position maps back to a valid original one, and round-trips.
        for (o in 0..7) assertEquals(o, m.transformedToOriginal(m.originalToTransformed(o)))
        assertEquals(1, m.transformedToOriginal(2)) // just after the first comma
    }
}
