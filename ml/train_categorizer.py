"""Trains the on-device transaction categoriser and exports it to TensorFlow Lite.

    python ml/train_categorizer.py

The training data is synthetic: merchant names per category, dressed up the way
card statements print them (branch names, terminal numbers, payment-gateway
prefixes). The report therefore measures how well the model generalises to
merchant names it never saw, not real-world accuracy. See ml/REPORT.md.
"""

from __future__ import annotations

import json
import random
from pathlib import Path

import numpy as np
import tensorflow as tf

from features import SIZE, features, normalize, tokens

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
TEST_RES = ROOT / "app" / "src" / "test" / "resources"

# Order matters: it is the model's output order and must match Category.kt.
LABELS = [
    "GROCERIES", "DINING", "TRANSPORT", "SHOPPING", "UTILITIES", "INSURANCE",
    "HEALTH", "TRAVEL", "ENTERTAINMENT", "INCOME", "TRANSFER",
]

MERCHANTS: dict[str, list[str]] = {
    "GROCERIES": ["emart", "homeplus", "lotte mart", "gs25", "cu", "7 eleven", "costco", "nonghyup hanaro mart",
                  "market kurly", "ssg fresh", "이마트", "홈플러스", "롯데마트", "농협하나로마트", "마켓컬리", "편의점",
                  "wholesale club", "fresh market", "green grocer", "중앙시장", "trader joes", "whole foods"],
    "DINING": ["starbucks", "mcdonalds", "burger king", "paris baguette", "baemin", "coupang eats", "yogiyo",
               "twosome place", "mega coffee", "bbq chicken", "kyochon", "스타벅스", "배달의민족", "요기요", "맘스터치",
               "김밥천국", "투썸플레이스", "subway", "dominos pizza", "noodle house", "sushi bar", "bistro"],
    "TRANSPORT": ["kakao t", "tmoney", "korail", "srt", "seoul metro", "gs caltex", "sk energy", "s oil",
                  "uber", "grab", "카카오택시", "티머니", "코레일", "주유소", "하이패스", "parking", "bolt ride",
                  "city bus", "toll road", "공영주차장"],
    "SHOPPING": ["coupang", "11st", "gmarket", "auction", "musinsa", "olive young", "daiso", "amazon",
                 "aliexpress", "zara", "uniqlo", "쿠팡", "무신사", "올리브영", "다이소", "네이버쇼핑", "ikea",
                 "electronics land", "hi mart", "shein"],
    "UTILITIES": ["kepco", "korea gas", "seoul water", "sk telecom", "kt", "lg uplus", "sk broadband",
                  "한국전력", "도시가스", "수도요금", "관리비", "kt 통신요금", "electricity bill", "internet service",
                  "mobile bill", "apartment fee"],
    "INSURANCE": ["samsung fire", "hyundai marine", "db insurance", "kb insurance", "meritz fire", "hanwha life",
                  "samsung life", "kyobo life", "삼성화재", "현대해상", "db손해보험", "kb손해보험", "메리츠화재",
                  "한화생명", "교보생명", "car insurance", "health insurance premium", "travel insurance", "allianz",
                  "aia life"],
    "HEALTH": ["seoul national hospital", "severance", "pharmacy", "dental clinic", "약국", "치과", "한의원",
               "내과의원", "eye clinic", "fitness", "gym membership", "pilates", "dermatology", "pediatrics",
               "병원", "hospital"],
    "TRAVEL": ["korean air", "asiana", "jeju air", "agoda", "booking com", "airbnb", "expedia", "hotels com",
               "yanolja", "goodchoice", "대한항공", "아시아나", "제주항공", "야놀자", "여기어때", "hotel", "resort",
               "duty free", "incheon airport"],
    "ENTERTAINMENT": ["netflix", "youtube premium", "spotify", "melon", "cgv", "megabox", "lotte cinema",
                      "steam", "playstation", "nintendo", "disney plus", "tving", "wavve", "넷플릭스", "멜론",
                      "cgv 영화", "interpark ticket", "bowling", "karaoke"],
    "INCOME": ["salary", "payroll", "급여", "월급", "interest", "이자", "dividend", "배당", "refund",
               "환급", "bonus", "상여금", "cashback"],
    "TRANSFER": ["transfer to", "transfer from", "이체", "송금", "kakaopay transfer", "toss transfer",
                 "atm withdrawal", "현금인출", "savings account", "적금", "open banking"],
}

# Words that say what a shop is. Small local merchants ("햇살약국", "Blue Door Cafe") are
# recognisable by these even though the model has never seen the shop.
DESCRIPTORS: dict[str, list[str]] = {
    "GROCERIES": ["mart", "market", "grocery", "supermarket", "마트", "편의점", "슈퍼", "식자재", "정육점", "청과"],
    "DINING": ["coffee", "cafe", "pizza", "chicken", "restaurant", "kitchen", "bakery", "카페", "커피", "식당",
               "치킨", "분식", "베이커리", "국밥", "burger"],
    "TRANSPORT": ["taxi", "parking", "gas station", "fuel", "주유소", "택시", "주차장", "충전소", "car wash", "세차"],
    "SHOPPING": ["shop", "mall", "fashion", "outlet", "쇼핑", "아울렛", "백화점", "boutique", "잡화", "의류"],
    "UTILITIES": ["electric", "gas bill", "water bill", "telecom", "전기요금", "가스요금", "통신요금", "관리비",
                  "broadband"],
    "INSURANCE": ["insurance", "life insurance", "fire marine", "보험", "화재보험", "생명보험", "손해보험",
                  "보험료", "assurance"],
    "HEALTH": ["clinic", "hospital", "pharmacy", "병원", "의원", "약국", "치과", "한의원", "dental", "medical"],
    "TRAVEL": ["air", "airlines", "hotel", "resort", "항공", "호텔", "리조트", "펜션", "travel", "여행사", "hostel"],
    "ENTERTAINMENT": ["cinema", "movie", "music", "games", "영화", "게임", "노래방", "ticket", "pc방", "theater"],
    "INCOME": ["salary", "급여", "interest", "이자", "dividend", "배당금", "refund", "환급금"],
    "TRANSFER": ["transfer", "이체", "송금", "withdrawal", "인출"],
}

LATIN = ["sun", "blue", "hana", "mi", "ra", "jin", "so", "dal", "bom", "star", "green", "noble", "joy", "bit",
         "nara", "han", "seo", "won", "da", "ul", "top", "one", "best", "happy", "new", "true", "rich", "mo"]
HANGUL = ["햇살", "푸른", "하나", "미래", "온누리", "새봄", "다온", "우리", "행복", "참", "늘", "솔", "별", "한빛",
          "청솔", "가온", "누리", "보람", "새", "큰", "명", "제일", "중앙", "동네"]


def random_brand(rng: random.Random) -> str:
    if rng.random() < 0.5:
        return "".join(rng.choice(LATIN) for _ in range(rng.randint(1, 2)))
    return "".join(rng.choice(HANGUL) for _ in range(rng.randint(1, 2)))


def local_merchants(rng: random.Random, descriptors: dict[str, list[str]], per_category: int) -> dict[str, list[str]]:
    """Unknown shops that carry a descriptive word: '햇살 약국', 'bluestar cafe'."""
    out: dict[str, list[str]] = {}
    for label, words in descriptors.items():
        names = []
        for _ in range(per_category):
            brand, word = random_brand(rng), rng.choice(words)
            names.append(f"{brand} {word}" if rng.random() < 0.7 else f"{word} {brand}")
        out[label] = names
    return out


# Amount ranges in won; INCOME and TRANSFER can be either sign.
AMOUNTS = {
    "GROCERIES": (3_000, 250_000), "DINING": (3_500, 120_000), "TRANSPORT": (1_250, 150_000),
    "SHOPPING": (5_000, 900_000), "UTILITIES": (8_000, 400_000), "INSURANCE": (20_000, 1_500_000),
    "HEALTH": (4_000, 800_000), "TRAVEL": (40_000, 3_000_000), "ENTERTAINMENT": (5_000, 90_000),
    "INCOME": (10_000, 8_000_000), "TRANSFER": (10_000, 5_000_000),
}

DECORATIONS = [
    "{m}", "{m}", "{M}", "{m} {branch}", "{M} {num}", "{m}*{num}", "paypal *{m}", "kcp*{m}", "naverpay {m}",
    "{m} {branch}점", "{m} store #{num}", "{m} online", "{m} ({num})", "pos {num} {m}",
]
BRANCHES = ["gangnam", "jamsil", "hongdae", "busan", "강남", "잠실", "역삼", "판교", "seomyeon", "daejeon"]


def decorate(rng: random.Random, name: str) -> str:
    tpl = rng.choice(DECORATIONS)
    return tpl.format(m=name, M=name.upper(), branch=rng.choice(BRANCHES), num=rng.randint(1, 99999))


def amount_for(rng: random.Random, label: str) -> int:
    lo, hi = AMOUNTS[label]
    value = int(np.exp(rng.uniform(np.log(lo), np.log(hi))))
    if label == "INCOME":
        return value
    if label == "TRANSFER":
        return value if rng.random() < 0.35 else -value
    return -value


def dataset(rng: random.Random, names: dict[str, list[str]], per_name: int):
    xs, ys, raw = [], [], []
    for label, merchants in names.items():
        for name in merchants:
            for _ in range(per_name):
                text = decorate(rng, name)
                amount = amount_for(rng, label)
                xs.append(features(text, amount))
                ys.append(LABELS.index(label))
                raw.append((text, amount, label))
    return np.array(xs, dtype=np.float32), np.array(ys, dtype=np.int64), raw


def split_by_merchant(rng: random.Random):
    """Hold out whole merchant names so the test set measures unseen merchants."""
    train, test = {}, {}
    for label, merchants in MERCHANTS.items():
        names = merchants[:]
        rng.shuffle(names)
        k = max(2, len(names) // 5)
        test[label], train[label] = names[:k], names[k:]
    return train, test


TARGET_PRECISION = 0.90


def build_model() -> tf.keras.Model:
    """Outputs logits; softmax (with the fitted temperature) is added at export."""
    model = tf.keras.Sequential([
        tf.keras.layers.Input(shape=(SIZE,), name="features"),
        tf.keras.layers.Dense(64, activation="relu"),
        tf.keras.layers.Dropout(0.3),
        tf.keras.layers.Dense(len(LABELS), name="logits"),
    ])
    model.compile(
        optimizer=tf.keras.optimizers.Adam(1e-3),
        loss=tf.keras.losses.SparseCategoricalCrossentropy(from_logits=True),
        metrics=["accuracy"],
    )
    return model


def softmax(z: np.ndarray, t: float) -> np.ndarray:
    z = z / t
    z = z - z.max(axis=1, keepdims=True)
    e = np.exp(z)
    return e / e.sum(axis=1, keepdims=True)


def fit_temperature(logits: np.ndarray, y: np.ndarray) -> float:
    """Temperature scaling: the T that minimises held-out negative log-likelihood."""
    best_t, best_nll = 1.0, float("inf")
    for t in np.arange(0.5, 6.01, 0.05):
        p = softmax(logits, t)[np.arange(len(y)), y]
        nll = float(-np.log(np.clip(p, 1e-9, 1)).mean())
        if nll < best_nll:
            best_t, best_nll = float(t), nll
    return best_t


def pick_threshold(probs: np.ndarray, y: np.ndarray) -> float:
    """Lowest confidence at which the answers given are at least TARGET_PRECISION right."""
    conf, pred = probs.max(axis=1), probs.argmax(axis=1)
    for th in np.arange(0.30, 0.96, 0.01):
        m = conf >= th
        if m.sum() >= 20 and (pred[m] == y[m]).mean() >= TARGET_PRECISION:
            return float(round(th, 2))
    return 0.95


def evaluate(name: str, probs: np.ndarray, y: np.ndarray, threshold: float) -> dict:
    conf, pred = probs.max(axis=1), probs.argmax(axis=1)
    m = conf >= threshold
    return {
        "name": name,
        "lines": len(y),
        "accuracy": float((pred == y).mean()),
        "answered": float(m.mean()),
        "answered_accuracy": float((pred[m] == y[m]).mean()) if m.any() else float("nan"),
    }


def main() -> None:
    rng = random.Random(7)
    tf.keras.utils.set_random_seed(7)

    # Training mixes known brands with generated local shops; three held-out sets measure
    # (a) unseen local shops with a descriptive word, (b) unseen brand names, (c) a validation
    # set for calibration drawn from the same mix as training.
    train_brands, test_brands = split_by_merchant(rng)
    # A further slice of brands the model does not train on, for calibration: the threshold
    # has to be chosen on names the model has not seen, or it comes out meaninglessly low.
    val_brands = {k: v[: max(1, len(v) // 6)] for k, v in train_brands.items()}
    train_brands = {k: v[len(val_brands[k]):] for k, v in train_brands.items()}
    train_desc = {k: v[: max(2, len(v) * 4 // 5)] for k, v in DESCRIPTORS.items()}
    train_local = local_merchants(rng, train_desc, per_category=120)
    mix = {k: train_brands[k] + train_local[k] for k in LABELS}
    x_tr, y_tr, _ = dataset(rng, mix, per_name=12)
    x_va, y_va, _ = dataset(rng, {k: val_brands[k] + local_merchants(rng, DESCRIPTORS, 20)[k] for k in LABELS}, per_name=4)
    x_local, y_local, raw_local = dataset(rng, local_merchants(rng, DESCRIPTORS, per_category=40), per_name=2)
    x_brand, y_brand, raw_brand = dataset(rng, test_brands, per_name=10)

    model = build_model()
    model.fit(x_tr, y_tr, epochs=20, batch_size=64, verbose=2)
    t = fit_temperature(model.predict(x_va, verbose=0), y_va)
    threshold = pick_threshold(softmax(model.predict(x_va, verbose=0), t), y_va)
    p_local = softmax(model.predict(x_local, verbose=0), t)
    p_brand = softmax(model.predict(x_brand, verbose=0), t)
    results = [
        evaluate("Unseen local shops (descriptive word)", p_local, y_local, threshold),
        evaluate("Unseen brand names (no descriptive word)", p_brand, y_brand, threshold),
    ]

    per_class = []
    pred_local = p_local.argmax(axis=1)
    for i, label in enumerate(LABELS):
        mask = y_local == i
        per_class.append((label, int(mask.sum()), float((pred_local[mask] == i).mean()) if mask.any() else 0.0))

    # Final model: every brand, every descriptor; same temperature and threshold.
    full = {k: MERCHANTS[k] + local_merchants(rng, DESCRIPTORS, per_category=120)[k] for k in LABELS}
    x_all, y_all, _ = dataset(rng, full, per_name=12)
    final = build_model()
    final.fit(x_all, y_all, epochs=20, batch_size=64, verbose=0)

    inp = tf.keras.Input(shape=(SIZE,), name="features")
    out = tf.keras.layers.Softmax(name="probabilities")(final(inp, training=False) / t)
    export = tf.keras.Model(inp, out)
    converter = tf.lite.TFLiteConverter.from_keras_model(export)
    tflite = converter.convert()
    ASSETS.mkdir(parents=True, exist_ok=True)
    (ASSETS / "categorizer.tflite").write_bytes(tflite)
    (ASSETS / "categorizer_labels.txt").write_text("\n".join(LABELS) + "\n", encoding="utf-8")
    meta = {"version": 1, "features": SIZE, "labels": LABELS, "threshold": threshold, "temperature": round(t, 2)}
    (ASSETS / "categorizer_meta.json").write_text(json.dumps(meta, indent=1), encoding="utf-8")

    # Golden vectors: the Kotlin feature code must reproduce these exactly.
    samples = [("STARBUCKS GANGNAM #1021", -6_300), ("쿠팡 (12345)", -38_900), ("Kakao T*55120", -14_200),
               ("삼성화재 자동차보험", -712_000), ("급여 11월", 4_200_000), ("", -1_000), ("PAYPAL *Netflix", -17_000),
               ("이마트 역삼점", -84_500)]
    interp = tf.lite.Interpreter(model_content=tflite)
    interp.allocate_tensors()
    inp, out = interp.get_input_details()[0], interp.get_output_details()[0]
    golden = []
    for text, amount in samples:
        vec = features(text, amount)
        interp.set_tensor(inp["index"], np.array([vec], dtype=np.float32))
        interp.invoke()
        p = interp.get_tensor(out["index"])[0]
        golden.append({
            "merchant": text, "amount": amount, "normalized": normalize(text), "tokens": tokens(text),
            "nonzero": {str(i): v for i, v in enumerate(vec) if v != 0.0},
            "expected_label": LABELS[int(p.argmax())],
        })
    TEST_RES.mkdir(parents=True, exist_ok=True)
    (TEST_RES / "feature_golden.json").write_text(json.dumps(golden, ensure_ascii=False, indent=1), encoding="utf-8")

    lines = [
        "# Categoriser report",
        "",
        "Generated by `ml/train_categorizer.py`. The training data is **synthetic** (see the script), so these numbers",
        "describe behaviour on merchant names the model never saw, not accuracy on real card statements.",
        "",
        f"- Model: {SIZE} hashed features -> Dense(64, relu) -> Dense({len(LABELS)}) -> softmax(logits / {t:.2f}); "
        f"TFLite {len(tflite) / 1024:.1f} KB",
        f"- Temperature {t:.2f} fitted on a validation set; confidence threshold **{threshold:.2f}**, the lowest at which",
        f"  validation answers were at least {TARGET_PRECISION:.0%} right. Below it the app uses keyword rules or asks.",
        "",
        "| Held-out set | Lines | Top-1 accuracy | Answered (conf >= threshold) | Accuracy when answered |",
        "|---|---:|---:|---:|---:|",
        *[
            f"| {r['name']} | {r['lines']} | {r['accuracy']:.1%} | {r['answered']:.1%} | {r['answered_accuracy']:.1%} |"
            for r in results
        ],
        "",
        "The second row is the limit of the approach: a bare brand name (\"Coupang\", \"Musinsa\") says nothing about",
        "what the shop sells, so a character model cannot know it, and calibration only partly stops it from",
        "guessing. That is why the app does not trust the model first. Its order is: the user's own choice for that",
        "merchant, then a list of known brands, then the model above the threshold, then \"Uncategorised\". Model",
        "answers are shown as suggestions with a one-tap fix, and a fix is remembered per merchant.",
        "",
        "Per category, unseen local shops:",
        "",
        "| Category | Lines | Accuracy |",
        "|---|---:|---:|",
        *[f"| {label} | {n} | {acc:.1%} |" for label, n, acc in per_class],
        "",
        "Confident mistakes on unseen local shops (the ones that would reach the user unasked):",
        "",
    ]
    conf_local = p_local.max(axis=1)
    bad = [i for i in range(len(y_local)) if pred_local[i] != y_local[i] and conf_local[i] >= threshold]
    for i in bad[:8]:
        text, amount, label = raw_local[i]
        lines.append(f"- `{text}` ({amount:,} won): true {label}, predicted {LABELS[pred_local[i]]} ({conf_local[i]:.2f})")
    if not bad:
        lines.append("- none")
    (ROOT / "ml" / "REPORT.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps({"temperature": t, "threshold": threshold, "results": results}, indent=1))


if __name__ == "__main__":
    main()
