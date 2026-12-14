"""Model directories, the active model pointer and the publication criteria (spec 4.8 and 5)."""

import json
import os
from datetime import datetime, timezone
from pathlib import Path

import joblib
import sklearn

from .embed import Embedder
from .evaluate import evaluate_scores, render_report
from .features import TEXT_BUILDER_VERSION
from .train import TARGET_RECALL, TrainResult

ACTIVE_FILE = "active.txt"  # a file, not a symlink: symlinks need extra rights on Windows
MIN_MANUAL_LABELS = 200


def save(result: TrainResult, models_dir: str | Path, embedder: Embedder, now: datetime | None = None) -> str:
    """Writes `models/<version>/` and returns the version. Publishing is a separate step (`activate`)."""
    now = (now or datetime.now(timezone.utc)).astimezone(timezone.utc)
    base = now.strftime("%Y-%m-%dT%H-%MZ")
    models_dir = Path(models_dir)
    models_dir.mkdir(parents=True, exist_ok=True)
    version, attempt = base, 1
    while True:
        try:
            (models_dir / version).mkdir()
            break
        except FileExistsError:
            attempt += 1
            version = f"{base}-{attempt}"
    directory = models_dir / version

    meta = {
        "model_version": version,
        "embedding_model": embedder.model_name,
        "embedding_dim": int(result.val_embeddings.shape[1]),
        "text_builder": TEXT_BUILDER_VERSION,
        "threshold": result.threshold,
        "trained_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "n_train": result.n_train,
        "n_val": result.n_val,
        "n_manual": result.n_manual,
        "quality_ok": result.quality_ok,
        "sklearn_version": sklearn.__version__,
    }
    joblib.dump(result.model, directory / "classifier.joblib")
    without_texts = [{k: e[k] for k in ("id", "label", "p_important")} for e in result.errors]
    _write_json(directory / "metrics.json", {**result.metrics, "top_errors": without_texts})
    (directory / "report.md").write_text(render_report(version, result.metrics, result.errors), encoding="utf-8")
    # Last, so a directory with meta.json is complete.
    _write_json(directory / "meta.json", meta)
    return version


def _write_json(path: Path, value: dict) -> None:
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def load_model(directory: str | Path) -> tuple[object, dict]:
    """joblib runs code from the file: load only models this package saved."""
    directory = Path(directory)
    meta = json.loads((directory / "meta.json").read_text(encoding="utf-8"))
    return joblib.load(directory / "classifier.joblib"), meta


def active_version(models_dir: str | Path) -> str | None:
    """None means no model has been published: the server reports `trained: false`."""
    try:
        return (Path(models_dir) / ACTIVE_FILE).read_text(encoding="utf-8").strip() or None
    except FileNotFoundError:
        return None


def activate(models_dir: str | Path, version: str) -> None:
    temporary = Path(models_dir) / f"{ACTIVE_FILE}.tmp"
    temporary.write_text(version + "\n", encoding="utf-8")
    os.replace(temporary, Path(models_dir) / ACTIVE_FILE)


def rejection_reasons(result: TrainResult, models_dir: str | Path, embedder: Embedder) -> list[str]:
    """Empty when the new model may become active."""
    reasons = []
    recall = result.metrics["model"]["recall_important"]
    if not result.quality_ok or recall is None or recall < TARGET_RECALL:
        shown = "n/a" if recall is None else f"{recall:.3f}"
        reasons.append(f"recall_important {shown} does not reach {TARGET_RECALL}")
    if result.n_manual < MIN_MANUAL_LABELS:
        reasons.append(f"{result.n_manual} manual labels, at least {MIN_MANUAL_LABELS} needed")
    active = _active_recall(result, models_dir, embedder)
    if active is not None and (recall is None or recall < active):
        reasons.append(f"the active model has a higher recall_important ({active:.3f}) on the same validation records")
    return reasons


def _active_recall(result: TrainResult, models_dir: str | Path, embedder: Embedder) -> float | None:
    """None when there is no active model that can run on these embeddings."""
    version = active_version(models_dir)
    if version is None:
        return None
    try:
        model, meta = load_model(Path(models_dir) / version)
    except FileNotFoundError:
        return None
    comparable = (
        meta["embedding_model"] == embedder.model_name
        and meta["text_builder"] == TEXT_BUILDER_VERSION
        and meta["embedding_dim"] == result.val_embeddings.shape[1]
    )
    if not comparable:
        return None
    p = model.predict_proba(result.val_embeddings)[:, 1]
    return evaluate_scores(result.val_labels, p, meta["threshold"])["recall_important"]
