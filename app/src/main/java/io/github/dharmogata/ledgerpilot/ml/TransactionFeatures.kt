package io.github.dharmogata.ledgerpilot.ml

import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The model's input vector. This must match ml/features.py number for number;
 * TransactionFeaturesTest checks it against feature_golden.json, which the
 * training script writes.
 */
object TransactionFeatures {
    const val BUCKETS = 512
    const val SIZE = BUCKETS + 2

    private const val FNV_OFFSET = 0x811C9DC5u
    private const val FNV_PRIME = 0x01000193u

    /** Lower-case letters only; digits, '*', '#' and punctuation become spaces. */
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        // Python's str.lower() and isalpha() work per code point, so do the same here.
        text.lowercase(Locale.ROOT).codePoints().forEach { cp ->
            if (Character.isLetter(cp)) sb.appendCodePoint(cp) else sb.append(' ')
        }
        return sb.toString().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun fnv1a(token: String): UInt {
        var h = FNV_OFFSET
        for (b in token.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toUInt() and 0xFFu)
            h *= FNV_PRIME
        }
        return h
    }

    fun tokens(merchant: String): List<String> {
        val norm = normalize(merchant)
        if (norm.isEmpty()) return emptyList()
        val padded = " $norm "
        // Trigrams by code point, as Python slices strings by code point.
        val cps = padded.codePoints().toArray()
        val grams = (0..cps.size - 3).map { String(cps, it, 3) }
        val words = norm.split(' ').map { "w:$it" }
        return grams + words
    }

    fun vector(merchant: String, amountWon: Long): FloatArray {
        val v = DoubleArray(SIZE)
        for (t in tokens(merchant)) v[(fnv1a(t) % BUCKETS.toUInt()).toInt()] += 1.0
        val norm = sqrt((0 until BUCKETS).sumOf { v[it] * v[it] })
        if (norm > 0) for (i in 0 until BUCKETS) v[i] /= norm
        v[BUCKETS] = log10(1.0 + abs(amountWon).toDouble()) / 7.0
        v[BUCKETS + 1] = if (amountWon > 0) 1.0 else 0.0
        return FloatArray(SIZE) { v[it].toFloat() }
    }
}
