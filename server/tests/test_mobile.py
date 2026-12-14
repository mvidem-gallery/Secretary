import json
import shutil
import zipfile
from pathlib import Path

import numpy as np
import pytest
from conftest import FakeEmbedder, synthetic_records, write_jsonl

from notifilter_ml import cli, mobile, registry
from notifilter_ml.data import clean, load
from notifilter_ml.embed import DEFAULT_ASSETS, MAX_TOKENS
from notifilter_ml.features import build_text
from notifilter_ml.train import train


TOKENIZER_FIXTURE = Path(__file__).parent / "fixtures" / "tokenizer"


class WideEmbedder(FakeEmbedder):
    """The size of e5-small, which the phone requires."""

    dim = 384


class FakeEncoderBuilder:
    """Writes a placeholder encoder.onnx; embeddings come from the fake embedder, or none at all."""

    def __init__(self, embed=True):
        self.embed = embed

    def build(self, directory, texts):
        (directory / "encoder.onnx").write_bytes(b"not a real model")
        tokenizer = directory / "source-tokenizer.json"
        tokenizer.write_text("{}", encoding="utf-8")
        if not self.embed:
            return mobile.Encoder(None, None, tokenizer)
        return mobile.Encoder(WideEmbedder().encode(texts), [[0, len(t), 2] for t in texts], tokenizer)


def saved_model(tmp_path, records):
    embedder = WideEmbedder()
    result = train(clean(load(write_jsonl(tmp_path / "train.jsonl", records)).rows), embedder)
    version = registry.save(result, tmp_path / "models", embedder)
    return tmp_path / "models" / version, result


def read_zip(path):
    with zipfile.ZipFile(path) as archive:
        return archive.namelist(), {
            name: json.loads(archive.read(name)) for name in archive.namelist() if name.endswith(".json")
        }


@pytest.mark.parametrize("records, calibrated", [(100, False), (320, True)])
def test_exported_formula_equals_predict_proba(tmp_path, records, calibrated):
    model_dir, result = saved_model(tmp_path, synthetic_records(records))
    classifier = mobile.classifier_json(model_dir)
    assert (classifier["calibration"] is not None) == calibrated
    probe = WideEmbedder().encode(
        [build_text(r) for r in synthetic_records(60, seed=11)] + ["query: something else entirely", ""]
    )
    probe = np.vstack([probe, np.random.default_rng(0).normal(size=(20, 384)).astype(np.float32)])
    expected = result.model.predict_proba(probe)[:, 1]
    assert mobile.p_important(classifier, probe) == pytest.approx(expected, abs=1e-6)


def test_classifier_json_fields(tmp_path):
    model_dir, result = saved_model(tmp_path, synthetic_records(100))
    classifier = mobile.classifier_json(model_dir)
    assert set(classifier) == {
        "format", "model_version", "trained_at", "embedding_model", "text_builder", "encoder_input", "threshold",
        "weights", "bias", "calibration", "metrics",
    }
    assert classifier["format"] == 1 and classifier["text_builder"] == "v1"
    assert len(classifier["weights"]) == 384
    assert classifier["threshold"] == result.threshold
    assert classifier["metrics"]["recall_important"] == result.metrics["model"]["recall_important"]
    assert set(classifier["metrics"]) == {"recall_important", "precision_noise", "noise_removed_share"}


def test_export_writes_the_zip_through_the_cli(tmp_path, capsys):
    model_dir, _ = saved_model(tmp_path, synthetic_records(100))
    out = tmp_path / "out" / "model.zip"
    args = ["export-mobile", "--model", str(model_dir), "--out", str(out)]
    assert cli.main(args, embedder=WideEmbedder(), encoder=FakeEncoderBuilder()) == 0

    names, files = read_zip(out)
    assert sorted(names) == ["classifier.json", "encoder.onnx", "golden.json", "tokenizer.json"]
    items = files["golden.json"]["items"]
    assert len(items) == 20
    for entry in items:
        assert entry["built_text"] == build_text(entry["item"])
        assert len(entry["embedding"]) == 384
        expected = mobile.p_important(files["classifier.json"], np.array([entry["embedding"]]))[0]
        assert entry["p_important"] == pytest.approx(expected, abs=1e-6)
    summary = json.loads(capsys.readouterr().out)
    assert summary["dim"] == 384
    assert not list(out.parent.glob("*.part"))


def test_golden_has_no_embeddings_without_a_real_encoder(tmp_path):
    model_dir, _ = saved_model(tmp_path, synthetic_records(100))
    out = tmp_path / "model.zip"
    mobile.export_mobile(model_dir, out, encoder=FakeEncoderBuilder(embed=False), embedder=WideEmbedder())
    items = read_zip(out)[1]["golden.json"]["items"]
    assert all(e["embedding"] is None and 0 <= e["p_important"] <= 1 for e in items)


def test_a_model_of_another_embedding_is_refused_by_the_real_export(tmp_path, capsys):
    model_dir, _ = saved_model(tmp_path, synthetic_records(100))
    assert cli.main(["export-mobile", "--model", str(model_dir), "--out", str(tmp_path / "m.zip")]) == 1
    assert "error:" in capsys.readouterr().err
    with pytest.raises(ValueError, match="trained on"):
        mobile.export_mobile(model_dir, tmp_path / "m.zip")


# ---- the real builder, on a tiny model of the same shape (needs the `mobile` extra) ----

def tiny_assets(directory):
    """The tokenizer of the shared fixture and an encoder of random weights, shaped like e5-small."""
    onnx = pytest.importorskip("onnx")
    from onnx import TensorProto, helper, numpy_helper
    from tokenizers import Tokenizer

    shutil.copyfile(TOKENIZER_FIXTURE / "tokenizer.json", directory / "tokenizer.json")
    size = Tokenizer.from_file(str(directory / "tokenizer.json")).get_vocab_size()
    rng = np.random.default_rng(0)
    table = numpy_helper.from_array(rng.normal(size=(size, 16)).astype(np.float32), "table")
    weights = numpy_helper.from_array(rng.normal(size=(16, 384)).astype(np.float32), "weights")
    graph = helper.make_graph(
        [
            helper.make_node("Gather", ["table", "input_ids"], ["looked_up"]),
            helper.make_node("MatMul", ["looked_up", "weights"], ["last_hidden_state"]),
        ],
        "tiny",
        [
            helper.make_tensor_value_info(name, TensorProto.INT64, ["batch", "tokens"])
            for name in ("input_ids", "attention_mask", "token_type_ids")
        ],
        [helper.make_tensor_value_info("last_hidden_state", TensorProto.FLOAT, ["batch", "tokens", 384])],
        [table, weights],
    )
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 12)], ir_version=8)
    onnx.save(model, directory / "model.onnx")
    return directory


def test_real_builder_pools_and_normalises_like_training(tmp_path):
    from notifilter_ml.embed import OnnxEmbedder

    assets = tiny_assets(tmp_path)
    out = tmp_path / "out"
    out.mkdir()
    texts = ["query: sale promo", "query: привіт доставка 42 % 🔥", "query: " + "meeting " * 2 * MAX_TOKENS]
    built = mobile.OnnxEncoderBuilder(assets).build(out, texts)
    assert np.linalg.norm(built.embeddings, axis=1) == pytest.approx(1.0, abs=1e-5)
    assert len(built.input_ids[2]) == MAX_TOKENS
    # INT8 weights, so not exactly the same numbers.
    trained_on = OnnxEmbedder(assets).encode(texts)
    assert (built.embeddings * trained_on).sum(axis=1) == pytest.approx(1.0, abs=0.01)


def test_tokenizer_fixture_matches_tokenizers():
    """The Kotlin tokenizer is checked against these ids. When stale, run scripts/tokenizer_cases.py."""
    from tokenizers import Tokenizer

    tokenizer = Tokenizer.from_file(str(TOKENIZER_FIXTURE / "tokenizer.json"))
    tokenizer.enable_truncation(max_length=MAX_TOKENS)
    cases = json.loads((TOKENIZER_FIXTURE / "cases.json").read_text(encoding="ascii"))
    for case in cases:
        assert tokenizer.encode(case["text"]).ids == case["ids"]
    shared = json.loads((TOKENIZER_FIXTURE.parent / "build_text_cases.json").read_text(encoding="utf-8"))
    wanted = {case["expected"] for case in shared} | {build_text(item) for item in mobile.GOLDEN_ITEMS}
    assert wanted <= {case["text"] for case in cases}


@pytest.mark.skipif(
    not (DEFAULT_ASSETS / "model.onnx").is_file(), reason="e5-small is not downloaded (scripts/export_onnx.py)"
)
def test_real_encoder(tmp_path):
    pytest.importorskip("onnx")
    texts = [build_text(item) for item in mobile.GOLDEN_ITEMS]
    built = mobile.OnnxEncoderBuilder().build(tmp_path, texts)
    assert built.embeddings.shape == (len(texts), 384)


def test_score_formula_on_the_cases_shared_with_kotlin():
    cases = json.loads((Path(__file__).parent / "fixtures" / "score_cases.json").read_text(encoding="utf-8"))
    for case in cases:
        score = mobile.p_important(case["classifier"], np.array([case["embedding"]]))[0]
        assert score == pytest.approx(case["p_important"], abs=1e-12)
