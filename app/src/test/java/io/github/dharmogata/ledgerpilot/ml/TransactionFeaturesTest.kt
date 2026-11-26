package io.github.dharmogata.ledgerpilot.ml

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** The app and the training script must compute the same features, or the model sees garbage. */
class TransactionFeaturesTest {

    @Serializable
    data class Golden(
        val merchant: String,
        val amount: Long,
        val normalized: String,
        val tokens: List<String>,
        val nonzero: Map<String, Double>,
        val expected_label: String,
    )

    private val golden: List<Golden> = Json.decodeFromString(
        javaClass.classLoader!!.getResource("feature_golden.json")!!.readText(Charsets.UTF_8),
    )

    @Test
    fun `normalisation and tokens match the training script`() {
        for (g in golden) {
            assertEquals(g.merchant, g.normalized, TransactionFeatures.normalize(g.merchant))
            assertEquals(g.merchant, g.tokens, TransactionFeatures.tokens(g.merchant))
        }
    }

    @Test
    fun `feature vectors match the training script`() {
        for (g in golden) {
            val v = TransactionFeatures.vector(g.merchant, g.amount)
            assertEquals(TransactionFeatures.SIZE, v.size)
            val nonzero = v.withIndex().filter { it.value != 0f }.associate { it.index.toString() to it.value.toDouble() }
            assertEquals(g.merchant, g.nonzero.keys, nonzero.keys)
            for ((k, expected) in g.nonzero) assertEquals("${g.merchant}[$k]", expected, nonzero.getValue(k), 1e-6)
        }
    }

    @Test
    fun `korean merchants keep their letters and lose branch numbers`() {
        assertEquals("쿠팡", TransactionFeatures.normalize("쿠팡 (88213)"))
        assertEquals("이마트 역삼점", TransactionFeatures.normalize("이마트 역삼점 #12"))
        assertEquals("", TransactionFeatures.normalize("1234-5678"))
    }
}
