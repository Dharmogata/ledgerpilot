package io.github.dharmogata.ledgerpilot.ml

import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.CategorySource

data class Categorization(val category: Category, val source: CategorySource, val confidence: Float)

/** A model that maps a statement line to probabilities over [labels]. */
interface CategoryModel {
    val labels: List<Category>
    val threshold: Float
    fun probabilities(features: FloatArray): FloatArray
}

/**
 * Decides a transaction's category, trusting sources in this order:
 * 1. what the user chose before for this merchant,
 * 2. a list of well-known merchants (a brand name alone says nothing a model can read),
 * 3. the on-device model, only when its calibrated confidence clears the threshold,
 * 4. otherwise OTHER, which the agent surfaces as "needs a category".
 */
class Categorizer(
    private val model: CategoryModel?,
    private val known: Map<String, Category> = KnownMerchants.map,
) {
    fun categorize(merchant: String, amountWon: Long, userChoice: Category? = null): Categorization {
        if (userChoice != null) return Categorization(userChoice, CategorySource.USER, 1f)
        knownMatch(merchant)?.let { return Categorization(it, CategorySource.KNOWN_MERCHANT, 1f) }
        val m = model
        if (m != null && TransactionFeatures.normalize(merchant).isNotEmpty()) {
            val p = runCatching { m.probabilities(TransactionFeatures.vector(merchant, amountWon)) }.getOrNull()
            if (p != null && p.size == m.labels.size) {
                val best = p.indices.maxBy { p[it] }
                if (p[best] >= m.threshold) return Categorization(m.labels[best], CategorySource.MODEL, p[best])
            }
        }
        return Categorization(Category.OTHER, CategorySource.NONE, 0f)
    }

    private fun knownMatch(merchant: String): Category? {
        val words = TransactionFeatures.normalize(merchant)
        if (words.isEmpty()) return null
        // Longest known name contained as whole words wins: "kakao t" before "kakao".
        return known.entries
            .filter { (name, _) -> " $words ".contains(" $name ") }
            .maxByOrNull { it.key.length }
            ?.value
    }

    companion object {
        /** The key under which a user's choice is remembered: the merchant without numbers or branch noise. */
        fun merchantKey(merchant: String): String = TransactionFeatures.normalize(merchant)
    }
}

object KnownMerchants {
    val map: Map<String, Category> = buildMap {
        fun put(c: Category, vararg names: String) = names.forEach { put(TransactionFeatures.normalize(it), c) }
        put(Category.GROCERIES, "emart", "homeplus", "lotte mart", "gs25", "cu", "costco", "이마트", "홈플러스", "롯데마트", "마켓컬리")
        put(Category.DINING, "starbucks", "mcdonalds", "paris baguette", "baemin", "coupang eats", "yogiyo", "스타벅스", "배달의민족", "mega coffee")
        put(Category.TRANSPORT, "kakao t", "tmoney", "korail", "srt", "카카오택시", "티머니", "코레일")
        put(Category.SHOPPING, "coupang", "11st", "gmarket", "musinsa", "olive young", "daiso", "쿠팡", "무신사", "올리브영", "다이소")
        put(Category.UTILITIES, "kepco", "sk telecom", "lg uplus", "한국전력")
        put(Category.ENTERTAINMENT, "netflix", "spotify", "melon", "cgv", "megabox", "youtube premium", "넷플릭스")
        put(Category.TRAVEL, "korean air", "asiana", "agoda", "airbnb", "yanolja", "대한항공", "야놀자")
        put(Category.INCOME, "salary", "payroll", "급여")
    }
}
