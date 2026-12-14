"""
The ids the Python `tokenizers` library gives, which the app's XlmRobertaTokenizer test must reproduce.

    python scripts/tokenizer_cases.py

Rewrites tests/fixtures/tokenizer/cases.json for the small committed tokenizer. When scripts/export_onnx.py has
downloaded the tokenizer of e5-small, it also writes assets/e5-small/tokenizer_cases.json (git-ignored, like the
tokenizer), and the Kotlin test stops skipping the real file.
"""

import json
import sys
from pathlib import Path

SERVER = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SERVER))

from tokenizers import Tokenizer  # noqa: E402

from notifilter_ml.embed import DEFAULT_ASSETS, MAX_TOKENS  # noqa: E402
from notifilter_ml.features import build_text  # noqa: E402
from notifilter_ml.mobile import GOLDEN_ITEMS  # noqa: E402

FIXTURES = SERVER / "tests" / "fixtures"

# What notification texts rarely contain but the normalizer and the word splitting have to get right.
EDGES = [
    "",
    "query:   many   spaces \t and\nnew lines \r\n ",
    "привіт доставка код оплата",
    "query: ПЕРЕВІРКА ґєії’ ʼ «лапки» — … № ₴ € $ % &",
    "query: ＡＢＣ１２３ ① ﬁ ² ½ é é Å й й ї",
    "query: 🔥🎉👨‍👩‍👧 🇺🇦 ❤️ 👍🏽",
    "query: 日本語 中文 한글 العربية עברית ไทย",
    "query: a​b c d­e f﻿g h　i j k",
    "sale▁promo ▁shop ▁",
    "a <s> b </s> c <mask> d<unk><pad>",
    "full width ＜mask＞ is not the token",
    "control \x01 \x00 \x7f chars \x1c \x85 x",
    "query: " + "довгий текст long text " * 100,
]


def texts() -> list[str]:
    shared = json.loads((FIXTURES / "build_text_cases.json").read_text(encoding="utf-8"))
    golden = [build_text(item) for item in GOLDEN_ITEMS]
    return list(dict.fromkeys([*EDGES, *(case["expected"] for case in shared), *golden]))


def write(tokenizer_path: Path, out: Path) -> int:
    tokenizer = Tokenizer.from_file(str(tokenizer_path))
    tokenizer.no_padding()
    tokenizer.enable_truncation(max_length=MAX_TOKENS)
    cases = [{"text": text, "ids": tokenizer.encode(text).ids} for text in texts()]
    lines = ",\n".join(json.dumps(case) for case in cases)
    out.write_text(f"[{lines}]\n", encoding="ascii", newline="\n")
    return len(cases)


def main() -> int:
    fixture = FIXTURES / "tokenizer"
    print(f"{write(fixture / 'tokenizer.json', fixture / 'cases.json')} cases for the committed tokenizer")
    real = DEFAULT_ASSETS / "tokenizer.json"
    if real.is_file():
        print(f"{write(real, DEFAULT_ASSETS / 'tokenizer_cases.json')} cases for {real}")
    else:
        print(f"{real} is not there; run scripts/export_onnx.py to check the real tokenizer too")
    return 0


if __name__ == "__main__":
    sys.exit(main())
