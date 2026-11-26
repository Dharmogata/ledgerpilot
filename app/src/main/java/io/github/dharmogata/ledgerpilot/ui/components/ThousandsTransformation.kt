package io.github.dharmogata.ledgerpilot.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Shows "850000" as "850,000" while the field's value stays plain digits. Formatting the value
 * itself would move the cursor every time a comma appears; mapping offsets keeps it where the user typed.
 */
object ThousandsTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val digits = text.text
        val out = StringBuilder()
        digits.forEachIndexed { i, ch ->
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(ch)
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val commasBefore = if (offset == 0) 0 else (digits.length - 1) / 3 - (digits.length - offset) / 3
                return offset + commasBefore.coerceAtLeast(0)
            }

            override fun transformedToOriginal(offset: Int): Int {
                val shown = out.toString()
                return shown.take(offset.coerceAtMost(shown.length)).count { it != ',' }
            }
        }
        return TransformedText(AnnotatedString(out.toString()), mapping)
    }
}
