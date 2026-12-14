"""Shared helpers: a deterministic fake embedder and synthetic records. Nothing here downloads anything."""

import hashlib
import json
import random

import numpy as np
import pytest


class FakeEmbedder:
    """Hashed bag of words, L2-normalised. Deterministic across runs and machines."""

    model_name = "fake/bag-of-words"
    dim = 64

    def __init__(self):
        self.calls = []

    def encode(self, texts):
        self.calls.append(list(texts))
        out = np.zeros((len(texts), self.dim), dtype=np.float32)
        for row, text in enumerate(texts):
            for word in text.lower().split():
                digest = hashlib.sha256(word.encode("utf-8")).digest()
                out[row, int.from_bytes(digest[:4], "big") % self.dim] += 1.0
            norm = np.linalg.norm(out[row])
            if norm:
                out[row] /= norm
        return out


def make_record(i, **overrides):
    record = {
        "id": f"rec-{i}",
        "app": "com.example.shop",
        "app_label": "Example Shop",
        "category": "promo",
        "channel": "marketing",
        "title": f"title {i}",
        "text": f"text {i}",
        "posted_at": 1_700_000_000_000 + i * 1000,
        "label": 0,
        "label_source": "manual",
        "weight": 1.0,
        "duplicates": 1,
        "rule_decision": "KEEP",
        "schema_version": 1,
    }
    record.update(overrides)
    return record


IMPORTANT_WORDS = ["meeting", "delivery", "password", "doctor", "invoice", "flight", "exam", "payment"]
NOISE_WORDS = ["sale", "discount", "coupon", "bonus", "offer", "deal", "promo", "gift"]


def synthetic_records(n, seed=7):
    """Every third record is important; the texts of the two classes use different words."""
    rng = random.Random(seed)
    records = []
    for i in range(n):
        important = int(i % 3 == 0)
        words = IMPORTANT_WORDS if important else NOISE_WORDS
        text = " ".join(rng.sample(words, 4)) + f" number{i}"
        records.append(
            make_record(
                i,
                label=important,
                title="note",
                text=text,
                rule_decision="REMOVE" if i % 2 else "KEEP",
            )
        )
    return records


def write_jsonl(path, records):
    path.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in records), encoding="utf-8")
    return path


@pytest.fixture
def embedder():
    return FakeEmbedder()
