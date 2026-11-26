"""Turns a card-statement line into the model's input vector.

This file is the contract with the app: `TransactionFeatures.kt` must produce the
same numbers for the same input, and `app/src/test/resources/feature_golden.json`
(written by train_categorizer.py) is the test that holds the two together.

Layout (514 floats):
  [0, 512)  hashed character trigrams and whole words of the merchant text, L2-normalised
  512       log10(1 + |amount|) / 7      (7 ~ ten million won, the top of the range)
  513       1.0 when money came in (amount > 0), else 0.0
"""

from __future__ import annotations

import math

BUCKETS = 512
SIZE = BUCKETS + 2

FNV_OFFSET = 0x811C9DC5
FNV_PRIME = 0x01000193


def normalize(text: str) -> str:
    """Lower-case letters only; everything else (digits, '*', '#', punctuation) becomes a space."""
    chars = [c if c.isalpha() else " " for c in text.lower()]
    return " ".join("".join(chars).split())


def fnv1a(token: str) -> int:
    h = FNV_OFFSET
    for b in token.encode("utf-8"):
        h ^= b
        h = (h * FNV_PRIME) & 0xFFFFFFFF
    return h


def tokens(merchant: str) -> list[str]:
    norm = normalize(merchant)
    if not norm:
        return []
    padded = f" {norm} "
    grams = [padded[i : i + 3] for i in range(len(padded) - 2)]
    words = ["w:" + w for w in norm.split(" ")]
    return grams + words


def features(merchant: str, amount: int) -> list[float]:
    vec = [0.0] * SIZE
    for t in tokens(merchant):
        vec[fnv1a(t) % BUCKETS] += 1.0
    norm = math.sqrt(sum(v * v for v in vec[:BUCKETS]))
    if norm > 0:
        for i in range(BUCKETS):
            vec[i] /= norm
    vec[BUCKETS] = math.log10(1 + abs(amount)) / 7.0
    vec[BUCKETS + 1] = 1.0 if amount > 0 else 0.0
    return vec
