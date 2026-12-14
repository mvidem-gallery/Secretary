from types import SimpleNamespace

import numpy as np
import pytest
from tokenizers import Tokenizer
from tokenizers.models import WordLevel
from tokenizers.pre_tokenizers import Whitespace

from notifilter_ml.embed import MODEL_NAME, CachedEmbedder, OnnxEmbedder


def tiny_tokenizer():
    vocab = {"<unk>": 0, "<pad>": 1, "a": 2, "b": 3, "c": 4}
    tokenizer = Tokenizer(WordLevel(vocab, unk_token="<unk>"))
    tokenizer.pre_tokenizer = Whitespace()
    return tokenizer


class FakeSession:
    """Hidden state of token id k is (k, 1). Padding tokens would change the mean if they were not masked."""

    def __init__(self):
        self.batches = []

    def get_inputs(self):
        return [SimpleNamespace(name=n) for n in ("input_ids", "attention_mask", "token_type_ids")]

    def run(self, outputs, feeds):
        ids = feeds["input_ids"]
        assert ids.dtype == np.int64 and feeds["token_type_ids"].shape == ids.shape
        self.batches.append(len(ids))
        return [np.stack([ids, np.ones_like(ids)], axis=-1).astype(np.float32)]


def test_mean_pooling_ignores_padding_and_normalises(tmp_path):
    embedder = OnnxEmbedder(tmp_path, session=FakeSession(), tokenizer=tiny_tokenizer())
    vectors = embedder.encode(["a", "a b c"])
    expected = np.array([[2.0, 1.0], [3.0, 1.0]])
    expected /= np.linalg.norm(expected, axis=1, keepdims=True)
    assert vectors == pytest.approx(expected)
    assert embedder.model_name == MODEL_NAME == "intfloat/multilingual-e5-small"


def test_encodes_in_batches_of_32(tmp_path):
    session = FakeSession()
    embedder = OnnxEmbedder(tmp_path, session=session, tokenizer=tiny_tokenizer())
    assert embedder.encode(["a"] * 70).shape == (70, 2)
    assert session.batches == [32, 32, 6]


def test_missing_model_files_name_the_export_script(tmp_path):
    with pytest.raises(FileNotFoundError, match="export_onnx.py"):
        OnnxEmbedder(tmp_path)


def test_cache_encodes_each_text_once(tmp_path, embedder):
    path = tmp_path / "cache" / "embeddings_cache.sqlite"
    first = CachedEmbedder(embedder, path).encode(["one two", "three", "one two"])
    assert embedder.calls == [["one two", "three"]]
    assert first[0] == pytest.approx(first[2])

    second = CachedEmbedder(embedder, path).encode(["three", "four"])
    assert embedder.calls[1] == ["four"]
    assert second[0] == pytest.approx(first[1])
    assert second.dtype == np.float32


def test_cache_is_separate_for_each_model(tmp_path, embedder):
    path = tmp_path / "embeddings_cache.sqlite"
    CachedEmbedder(embedder, path).encode(["one"])
    embedder.model_name = "fake/other"
    CachedEmbedder(embedder, path).encode(["one"])
    assert embedder.calls == [["one"], ["one"]]


def test_cache_holds_no_texts(tmp_path, embedder):
    path = tmp_path / "embeddings_cache.sqlite"
    CachedEmbedder(embedder, path).encode(["very private words"])
    assert b"private" not in path.read_bytes()
