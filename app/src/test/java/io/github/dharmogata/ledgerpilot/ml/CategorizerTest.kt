package io.github.dharmogata.ledgerpilot.ml

import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.CategorySource
import org.junit.Assert.assertEquals
import org.junit.Test

class CategorizerTest {

    /** A model that always says the same thing with the given confidence. */
    private class FixedModel(private val answer: Category, private val confidence: Float) : CategoryModel {
        override val labels = Category.entries.filter { it != Category.OTHER }
        override val threshold = 0.37f
        var calls = 0
        override fun probabilities(features: FloatArray): FloatArray {
            calls++
            val rest = (1f - confidence) / (labels.size - 1)
            return FloatArray(labels.size) { if (labels[it] == answer) confidence else rest }
        }
    }

    @Test
    fun `the user's choice beats everything`() {
        val c = Categorizer(FixedModel(Category.TRAVEL, 0.99f)).categorize("Starbucks", -5_000, userChoice = Category.TRANSPORT)
        assertEquals(Categorization(Category.TRANSPORT, CategorySource.USER, 1f), c)
    }

    @Test
    fun `known brands are matched as whole words without asking the model`() {
        val model = FixedModel(Category.TRAVEL, 0.99f)
        val cat = Categorizer(model)
        assertEquals(Category.TRANSPORT, cat.categorize("Kakao T*55120", -14_000).category)
        assertEquals(Category.SHOPPING, cat.categorize("쿠팡 (88213)", -38_900).category)
        assertEquals(Category.DINING, cat.categorize("COUPANG EATS 강남", -18_000).category) // longest match wins
        assertEquals(0, model.calls)
        // "cu" is a known store, but not inside another word.
        assertEquals(CategorySource.MODEL, cat.categorize("CUBE STUDIO", -9_000).source)
    }

    @Test
    fun `the model is used only above its threshold`() {
        assertEquals(
            Categorization(Category.HEALTH, CategorySource.MODEL, 0.8f),
            Categorizer(FixedModel(Category.HEALTH, 0.8f)).categorize("햇살약국", -6_000),
        )
        assertEquals(
            Categorization(Category.OTHER, CategorySource.NONE, 0f),
            Categorizer(FixedModel(Category.HEALTH, 0.2f)).categorize("MO JIN TRADING", -54_000),
        )
    }

    @Test
    fun `no model, or a line with no letters, falls back to OTHER`() {
        assertEquals(Category.OTHER, Categorizer(null).categorize("MO JIN TRADING", -54_000).category)
        assertEquals(Category.OTHER, Categorizer(FixedModel(Category.HEALTH, 0.9f)).categorize("0042-1", -1_000).category)
    }
}
