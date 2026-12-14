"""Frozen multilingual-e5-small embeddings on ONNX Runtime, with a disk cache (spec 4.4)."""

import hashlib
import sqlite3
from contextlib import closing
from pathlib import Path
from typing import Protocol

import numpy as np

MODEL_NAME = "intfloat/multilingual-e5-small"
EMBEDDING_DIM = 384
BATCH_SIZE = 32
MAX_TOKENS = 512
DEFAULT_ASSETS = Path(__file__).resolve().parent.parent / "assets" / "e5-small"


class Embedder(Protocol):
    model_name: str

    def encode(self, texts: list[str]) -> np.ndarray:
        """One L2-normalised float32 row per text."""


class OnnxEmbedder:
    """Mean pooling over the token states, then L2 normalisation. Training and the server share this class."""

    model_name = MODEL_NAME

    def __init__(self, assets_dir: str | Path = DEFAULT_ASSETS, *, session=None, tokenizer=None, threads: int = 2):
        assets_dir = Path(assets_dir)
        model_path = assets_dir / "model.onnx"
        self.cache_name = self.model_name
        if session is None or tokenizer is None:
            tokenizer_path = assets_dir / "tokenizer.json"
            missing = [p.name for p in (model_path, tokenizer_path) if not p.is_file()]
            if missing:
                raise FileNotFoundError(
                    f"{', '.join(missing)} not found in {assets_dir}; run scripts/export_onnx.py once"
                )
            import onnxruntime
            from tokenizers import Tokenizer

            options = onnxruntime.SessionOptions()
            options.intra_op_num_threads = threads
            session = onnxruntime.InferenceSession(str(model_path), options, providers=["CPUExecutionProvider"])
            tokenizer = Tokenizer.from_file(str(tokenizer_path))
            # A quantized model gives slightly different vectors, so it must not share cache entries.
            self.cache_name = f"{self.model_name}#{model_path.stat().st_size}"
        self._session = session
        self._inputs = {i.name for i in session.get_inputs()}
        self._tokenizer = tokenizer
        pad_id = tokenizer.token_to_id("<pad>") or 0
        tokenizer.enable_truncation(max_length=MAX_TOKENS)
        tokenizer.enable_padding(pad_id=pad_id, pad_token="<pad>")

    def encode(self, texts: list[str]) -> np.ndarray:
        batches = [self._encode_batch(texts[i : i + BATCH_SIZE]) for i in range(0, len(texts), BATCH_SIZE)]
        if not batches:
            return np.zeros((0, EMBEDDING_DIM), dtype=np.float32)
        return np.concatenate(batches)

    def _encode_batch(self, texts: list[str]) -> np.ndarray:
        encodings = self._tokenizer.encode_batch(list(texts))
        ids = np.array([e.ids for e in encodings], dtype=np.int64)
        mask = np.array([e.attention_mask for e in encodings], dtype=np.int64)
        feeds = {"input_ids": ids, "attention_mask": mask, "token_type_ids": np.zeros_like(ids)}
        states = self._session.run(None, {name: v for name, v in feeds.items() if name in self._inputs})[0]
        weights = mask[..., None].astype(np.float32)
        pooled = (states * weights).sum(axis=1) / np.clip(weights.sum(axis=1), 1e-9, None)
        norms = np.clip(np.linalg.norm(pooled, axis=1, keepdims=True), 1e-12, None)
        return (pooled / norms).astype(np.float32)


class CachedEmbedder:
    """Keeps vectors in SQLite under sha256(text) + model name; the texts themselves are not stored."""

    def __init__(self, inner: Embedder, path: str | Path):
        self.inner = inner
        self.model_name = inner.model_name
        self._cache_name = getattr(inner, "cache_name", inner.model_name)
        self._path = Path(path)

    def encode(self, texts: list[str]) -> np.ndarray:
        if not texts:
            return self.inner.encode([])
        keys = [hashlib.sha256(t.encode("utf-8")).hexdigest() for t in texts]
        self._path.parent.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(self._path)) as connection:
            with connection:
                connection.execute(
                    "CREATE TABLE IF NOT EXISTS embeddings "
                    "(key TEXT, model TEXT, vector BLOB NOT NULL, PRIMARY KEY (key, model))"
                )
            found = {}
            for key in set(keys):
                row = connection.execute(
                    "SELECT vector FROM embeddings WHERE key = ? AND model = ?", (key, self._cache_name)
                ).fetchone()
                if row:
                    found[key] = np.frombuffer(row[0], dtype=np.float32)
            missing = {key: text for key, text in zip(keys, texts) if key not in found}
            pending = list(missing.items())
            # Committed batch by batch, so an interrupted run does not start over.
            for start in range(0, len(pending), BATCH_SIZE):
                batch = pending[start : start + BATCH_SIZE]
                vectors = np.asarray(self.inner.encode([text for _, text in batch]), dtype=np.float32)
                with connection:
                    connection.executemany(
                        "INSERT OR REPLACE INTO embeddings VALUES (?, ?, ?)",
                        [(key, self._cache_name, v.tobytes()) for (key, _), v in zip(batch, vectors)],
                    )
                found.update((key, v) for (key, _), v in zip(batch, vectors))
        return np.stack([found[key] for key in keys])
