"""
`export-mobile`: one zip the phone imports to classify notifications on its own.

    classifier.json  the logistic regression and its calibration (see `p_important`)
    encoder.onnx     e5-small quantized to INT8, mean pooling and L2 normalisation included: `input_ids` and
                     `attention_mask` [1, tokens] in, `embedding` [1, 384] out, no custom ops
    tokenizer.json   the tokenizer of training; the app has its own implementation of it
    golden.json      synthetic notifications with the text, token ids, embedding and score to reproduce
"""

import json
import shutil
import tempfile
import zipfile
from contextlib import contextmanager
from dataclasses import dataclass, field
from pathlib import Path
from typing import Protocol

import numpy as np
from sklearn.calibration import CalibratedClassifierCV
from sklearn.linear_model import LogisticRegression

from . import registry
from .embed import DEFAULT_ASSETS, MAX_TOKENS, MODEL_NAME, Embedder, OnnxEmbedder
from .features import TEXT_BUILDER_VERSION, build_text

FORMAT = 1
ENCODER_FILE = "encoder.onnx"
CLASSIFIER_FILE = "classifier.json"
GOLDEN_FILE = "golden.json"
TOKENIZER_FILE = "tokenizer.json"


# ---- the classifier ----


def linear_parameters(model) -> tuple[np.ndarray, float, dict | None]:
    """
    (weights, bias, calibration) of a saved model: a LogisticRegression, or one inside
    CalibratedClassifierCV(method="sigmoid", ensemble=False).
    """
    calibration = None
    if isinstance(model, CalibratedClassifierCV):
        if model.method != "sigmoid" or len(model.calibrated_classifiers_) != 1:
            raise ValueError("only sigmoid calibration with ensemble=False can be exported")
        calibrated = model.calibrated_classifiers_[0]
        calibrator = calibrated.calibrators[0]
        calibration = {"a": float(calibrator.a_), "b": float(calibrator.b_)}
        model = calibrated.estimator
    if not isinstance(model, LogisticRegression) or list(model.classes_) != [0, 1]:
        raise ValueError("only a logistic regression on the labels 0 and 1 can be exported")
    return np.asarray(model.coef_[0], dtype=np.float64), float(model.intercept_[0]), calibration


def p_important(classifier: dict, embeddings: np.ndarray) -> np.ndarray:
    """
    The formula of `classifier.json`, equal to sklearn's `predict_proba(x)[:, 1]`:

        f = dot(weights, embedding) + bias
        p = 1 / (1 + exp(a * f + b))     with calibration (note the sign: sklearn's sigmoid calibration)
        p = 1 / (1 + exp(-f))            when calibration is null

    A notification is removed when p <= threshold.
    """
    f = np.asarray(embeddings, dtype=np.float64) @ np.asarray(classifier["weights"]) + classifier["bias"]
    calibration = classifier["calibration"]
    exponent = -f if calibration is None else calibration["a"] * f + calibration["b"]
    return 1.0 / (1.0 + np.exp(exponent))


def classifier_json(model_dir: str | Path) -> dict:
    model_dir = Path(model_dir)
    model, meta = registry.load_model(model_dir)
    if meta["text_builder"] != TEXT_BUILDER_VERSION:
        raise ValueError(f"model uses text builder {meta['text_builder']}, this code has {TEXT_BUILDER_VERSION}")
    weights, bias, calibration = linear_parameters(model)
    metrics = json.loads((model_dir / "metrics.json").read_text(encoding="utf-8")).get("model", {})
    return {
        "format": FORMAT,
        "model_version": meta["model_version"],
        "trained_at": meta["trained_at"],
        "embedding_model": meta["embedding_model"],
        "text_builder": meta["text_builder"],
        "encoder_input": "ids",
        "threshold": meta["threshold"],
        "weights": [float(w) for w in weights],
        "bias": bias,
        "calibration": calibration,
        "metrics": {k: metrics.get(k) for k in ("recall_important", "precision_noise", "noise_removed_share")},
    }


# ---- synthetic golden notifications ----


def _item(app_label, category, channel, title, text) -> dict:
    app = "com.example." + "".join(c for c in app_label.lower() if c.isascii() and c.isalnum())
    return {"app": app, "app_label": app_label, "category": category, "channel": channel, "title": title, "text": text}


GOLDEN_ITEMS = [
    _item("Shop", "promo", "marketing", "Знижки", "Знижки до 50% тільки сьогодні"),
    _item("Shop", "promo", "marketing", "Weekend sale", "Everything half price until Sunday"),
    _item("Bank", "status", "payments", "Картка", "Оплата карткою: [СУМА]"),
    _item("Bank", None, "security", "Вхід у застосунок", "Ваш код підтвердження: [КОД]"),
    _item("Messenger", "msg", "chats", "[ВІДПРАВНИК]", "Привіт! Ти сьогодні в офісі?"),
    _item("Messenger", "msg", "chats", "[КОНТАКТ]", "Call me when you are free"),
    _item("Delivery", None, None, "Посилка", "Ваше замовлення прибуло у відділення"),
    _item("Delivery", "status", "tracking", "Courier", "Your parcel arrives between 14:00 and 16:00"),
    _item("Calendar", "reminder", "events", "Нагадування", "Зустріч о 15:00"),
    _item("Video", "recommendation", "recommended", "Для вас", "Вам може сподобатися новий серіал"),
    _item("Social", "social", "likes", "Соцмережа", "[ВІДПРАВНИК] вподобав ваше фото"),
    _item("News", None, "digest", "Головне за день", "Підсумки дня: головні новини"),
    _item("Game", None, None, "Енергія відновлена 🔥", "Повертайся та забери бонус!"),
    _item("Game", "promo", "offers", "Daily reward", "Claim your free coins now"),
    _item("Mail", "email", "inbox", "Invoice", "Please see the attached invoice: [ПОСИЛАННЯ]"),
    _item("Taxi", "status", "rides", "Водій поруч", "Сірий седан чекає біля входу"),
    _item("Health", "reminder", None, "", "Час прийняти ліки"),
    _item("Store", None, "promo", "Промокод [КОД]", ""),
    _item("School", "msg", "class", "Батьківські збори", "Перенесено на четвер,\nкабінет [НОМЕР]"),
    _item("Weather", None, "alerts", "Увага", "Штормове попередження — пориви вітру"),
]

# ---- the encoder ----


@dataclass
class Encoder:
    embeddings: np.ndarray | None  # one row per golden text, from the exported file
    input_ids: list[list[int]] | None  # of the golden texts
    tokenizer: Path  # tokenizer.json to ship


class EncoderBuilder(Protocol):
    def build(self, directory: Path, texts: list[str]) -> Encoder:
        """Writes `directory/encoder.onnx` and embeds `texts` with it."""


class OnnxEncoderBuilder:
    """Quantizes the model of `assets_dir` and adds the pooling."""

    def __init__(self, assets_dir: str | Path = DEFAULT_ASSETS):
        self.assets_dir = Path(assets_dir)

    def build(self, directory: Path, texts: list[str]) -> Encoder:
        try:
            import onnx
            from onnxruntime.quantization import QuantType, quantize_dynamic
        except ImportError as error:
            raise ValueError(f"export-mobile needs `pip install -e .[mobile]` ({error})") from error
        # export_onnx.py --quantize leaves the full model in model_fp32.onnx.
        full = self.assets_dir / "model_fp32.onnx"
        if not full.is_file():
            full = self.assets_dir / "model.onnx"
        tokenizer_path = self.assets_dir / TOKENIZER_FILE
        missing = [p.name for p in (full, tokenizer_path) if not p.is_file()]
        if missing:
            raise FileNotFoundError(f"{', '.join(missing)} not found in {self.assets_dir}; run scripts/export_onnx.py")

        quantized = directory / "quantized.onnx"
        with _shape_inference_in_memory():
            quantize_dynamic(full, quantized, weight_type=QuantType.QInt8)
        model = onnx.load(quantized)
        quantized.unlink()
        target = directory / ENCODER_FILE
        onnx.save(_with_pooling(model), target)
        embeddings, ids = _run(target, tokenizer_path, texts)
        return Encoder(embeddings, ids, tokenizer_path)


@contextmanager
def _shape_inference_in_memory():
    """
    The quantizer infers shapes through files with onnx's C++ code, which on Windows cannot open a path with
    non-ASCII characters (a temp folder under such a user name). This reads and writes them in Python instead.
    """
    import onnx

    def in_memory(model_path, output_path="", *args):
        onnx.save(onnx.shape_inference.infer_shapes(onnx.load(model_path), *args), output_path or model_path)

    original = onnx.shape_inference.infer_shapes_path
    onnx.shape_inference.infer_shapes_path = in_memory
    try:
        yield
    finally:
        onnx.shape_inference.infer_shapes_path = original


def _with_pooling(model):
    """The encoder with mean pooling over the tokens and L2 normalisation after it."""
    from onnx import TensorProto, helper

    graph = model.graph
    opset = next(o.version for o in model.opset_import if o.domain in ("", "ai.onnx"))
    states = graph.output[0].name
    before, after = [], []

    def add(nodes, op, inputs, output=None, **attributes):
        number = len(before) + len(after)
        output = output or f"nf_{op.lower()}_{number}"
        nodes.append(helper.make_node(op, inputs, [output], name=f"nf_node_{number}", **attributes))
        return output

    def constant(values, dtype=TensorProto.INT64):
        return add(after, "Constant", [], value=helper.make_tensor("value", dtype, [len(values)], values))

    def with_axes(op, data, axes, **attributes):
        # The axes of these operators moved from an attribute to an input in opset 13.
        if opset >= 13:
            return add(after, op, [data, constant(axes)], **attributes)
        return add(after, op, [data], axes=axes, **attributes)

    if any(i.name == "token_type_ids" for i in graph.input):
        shape = add(before, "Shape", ["input_ids"])
        zero = helper.make_tensor("fill", TensorProto.INT64, [1], [0])
        add(before, "ConstantOfShape", [shape], "token_type_ids", value=zero)
    mask = with_axes("Unsqueeze", add(after, "Cast", ["attention_mask"], to=TensorProto.FLOAT), [2])
    total = with_axes("ReduceSum", add(after, "Mul", [states, mask]), [1], keepdims=0)
    count = with_axes("ReduceSum", mask, [1], keepdims=0)
    mean = add(after, "Div", [total, add(after, "Max", [count, constant([1e-9], TensorProto.FLOAT)])])
    squares = with_axes("ReduceSum", add(after, "Mul", [mean, mean]), [1], keepdims=1)
    norm = add(after, "Max", [add(after, "Sqrt", [squares]), constant([1e-12], TensorProto.FLOAT)])
    add(after, "Div", [mean, norm], "embedding")

    nodes = [*before, *graph.node, *after]
    inputs = [i for i in graph.input if i.name in ("input_ids", "attention_mask")]
    del graph.node[:]
    graph.node.extend(nodes)
    del graph.input[:]
    graph.input.extend(inputs)
    del graph.output[:]
    graph.output.append(helper.make_tensor_value_info("embedding", TensorProto.FLOAT, [1, None]))
    return model


def _run(path: Path, tokenizer_path: Path, texts: list[str]) -> tuple[np.ndarray, list[list[int]]]:
    import onnxruntime
    from tokenizers import Tokenizer

    session = onnxruntime.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    tokenizer = Tokenizer.from_file(str(tokenizer_path))
    tokenizer.no_padding()
    tokenizer.enable_truncation(max_length=MAX_TOKENS)
    rows, all_ids = [], []
    for text in texts:
        all_ids.append(tokenizer.encode(text).ids)
        ids = np.array([all_ids[-1]], dtype=np.int64)
        rows.append(session.run(["embedding"], {"input_ids": ids, "attention_mask": np.ones_like(ids)})[0])
    return np.concatenate(rows), all_ids


# ---- the zip ----


def export_mobile(
    model_dir: str | Path,
    out: str | Path,
    *,
    encoder: EncoderBuilder | None = None,
    embedder: Embedder | None = None,
) -> dict:
    """
    Writes the zip and returns a summary without notification texts. `embedder` is the one training used; the
    summary says how far the exported encoder's scores are from it on the golden notifications.
    """
    model_dir = Path(model_dir).resolve()
    classifier = classifier_json(model_dir)
    if encoder is None:
        if classifier["embedding_model"] != MODEL_NAME:
            raise ValueError(f"model was trained on {classifier['embedding_model']}, not {MODEL_NAME}")
        encoder = OnnxEncoderBuilder()
        embedder = embedder or OnnxEmbedder()
    texts = [build_text(item) for item in GOLDEN_ITEMS]
    out = Path(out)
    out.parent.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as temporary:
        directory = Path(temporary)
        built = encoder.build(directory, texts)
        reference = None if embedder is None else np.asarray(embedder.encode(texts))
        embeddings = built.embeddings if built.embeddings is not None else reference
        if embeddings is None or embeddings.shape[1] != len(classifier["weights"]):
            raise ValueError("the encoder and the classifier have different embedding sizes")
        scores = p_important(classifier, embeddings)
        golden = {
            "format": FORMAT,
            "model_version": classifier["model_version"],
            "items": [
                {
                    "item": item,
                    "built_text": text,
                    # Without the exported encoder there is nothing the phone could be compared with.
                    "embedding": None if built.embeddings is None else [float(v) for v in row],
                    "input_ids": ids,
                    "p_important": float(p),
                }
                for item, text, row, p, ids in zip(
                    GOLDEN_ITEMS, texts, embeddings, scores, built.input_ids or [None] * len(texts)
                )
            ],
        }
        for name, value in ((CLASSIFIER_FILE, classifier), (GOLDEN_FILE, golden)):
            (directory / name).write_text(json.dumps(value, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")

        partial = out.with_name(out.name + ".part")
        with zipfile.ZipFile(partial, "w", zipfile.ZIP_DEFLATED) as archive:
            for name in (CLASSIFIER_FILE, ENCODER_FILE, GOLDEN_FILE):
                archive.write(directory / name, name)
            archive.write(built.tokenizer, TOKENIZER_FILE)
        shutil.move(partial, out)

    summary = {
        "out": str(out),
        "model_version": classifier["model_version"],
        "dim": len(classifier["weights"]),
        "threshold": classifier["threshold"],
        "size_mb": round(out.stat().st_size / 1e6, 1),
    }
    if reference is not None and built.embeddings is not None and embedder.model_name == classifier["embedding_model"]:
        before = p_important(classifier, reference)
        summary["golden_max_score_change"] = float(np.abs(scores - before).max())
        summary["golden_decisions_changed"] = int(
            ((scores <= classifier["threshold"]) != (before <= classifier["threshold"])).sum()
        )
    return summary
