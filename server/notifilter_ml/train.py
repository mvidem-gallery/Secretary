"""Logistic regression on text embeddings, calibration and the removal threshold (spec 4.3-4.6)."""

import dataclasses
import math

import numpy as np
import pandas as pd
from sklearn.calibration import CalibratedClassifierCV
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score
from sklearn.model_selection import StratifiedKFold

from .data import split_by_time
from .embed import Embedder
from .evaluate import evaluate_scores, not_worse_than_rules, rules_baseline, top_errors
from .features import build_text

C_GRID = (0.1, 0.3, 1, 3, 10)
CALIBRATION_MIN_RECORDS = 300
MIN_MANUAL_VALIDATION = 50
FOLDS = 5
MIN_THRESHOLD = 0.02
MAX_THRESHOLD = 0.30
TARGET_RECALL = 0.98
SEED = 0


class TrainingError(ValueError):
    """The dataset cannot be trained on. The message never contains notification texts."""


@dataclasses.dataclass
class TrainResult:
    model: object  # has predict_proba; column 1 is p_important
    threshold: float
    quality_ok: bool
    metrics: dict
    errors: list[dict]  # contain texts: report.md only
    n_train: int
    n_val: int
    n_manual: int
    val_labels: np.ndarray
    val_embeddings: np.ndarray  # to measure the active model on the same records

    def replace(self, **changes) -> "TrainResult":
        return dataclasses.replace(self, **changes)


def choose_threshold(y: np.ndarray, p: np.ndarray) -> tuple[float, bool]:
    """
    The largest threshold in [0.02, 0.30] that keeps recall of important at 0.98 or more, where a notification
    is removed when p <= threshold. Returns (0.02, False) when even 0.02 cannot keep it.
    """
    important = np.sort(np.asarray(p, dtype=float)[np.asarray(y) == 1])
    may_remove = math.floor((1 - TARGET_RECALL) * len(important) + 1e-9)
    if not len(important) or important[may_remove] <= MIN_THRESHOLD:
        return MIN_THRESHOLD, False
    just_below = math.floor((important[may_remove] - 1e-9) * 10_000) / 10_000
    return float(max(MIN_THRESHOLD, min(MAX_THRESHOLD, just_below))), True


def _folds(y: np.ndarray) -> StratifiedKFold | None:
    splits = min(FOLDS, int(np.bincount(y, minlength=2).min()))
    return StratifiedKFold(n_splits=splits, shuffle=True, random_state=SEED) if splits >= 2 else None


def _regression(c: float) -> LogisticRegression:
    # scikit-learn 1.10 replaces C with alpha = 1 / C and removes C in 1.14.
    strength = {"alpha": 1 / c} if "alpha" in LogisticRegression().get_params() else {"C": c}
    return LogisticRegression(**strength, class_weight="balanced", max_iter=2000)


def _best_c(x: np.ndarray, y: np.ndarray, weights: np.ndarray) -> float:
    folds = _folds(y)
    if folds is None:
        return 1
    scores = {}
    for c in C_GRID:
        fold_scores = []
        for fit, held_out in folds.split(x, y):
            model = _regression(c).fit(x[fit], y[fit], sample_weight=weights[fit])
            fold_scores.append(average_precision_score(y[held_out], model.predict_proba(x[held_out])[:, 1]))
        scores[c] = np.mean(fold_scores)
    return max(C_GRID, key=scores.get)  # ties go to the stronger regularisation


def _fit(x: np.ndarray, y: np.ndarray, weights: np.ndarray, calibrate: bool):
    """Returns (model, C, calibrated)."""
    if len(np.unique(y)) < 2:
        raise TrainingError("training needs both important and noise records")
    c = _best_c(x, y, weights)
    folds = _folds(y)
    calibrated = calibrate and folds is not None
    if calibrated:
        model = CalibratedClassifierCV(_regression(c), method="sigmoid", cv=folds, ensemble=False)
    else:
        model = _regression(c)
    return model.fit(x, y, sample_weight=weights), c, calibrated


def train(rows: pd.DataFrame, embedder: Embedder, invalid: int = 0) -> TrainResult:
    """`rows` come from `data.clean`. Validation is always on manual labels only."""
    manual = (rows["label_source"] == "manual").to_numpy()
    if not manual.any():
        raise TrainingError("no manual labels: label some notifications first")
    records = rows.to_dict("records")
    x = np.asarray(embedder.encode([build_text(r) for r in records]), dtype=np.float32)
    y = rows["label"].to_numpy(dtype=int)
    weights = rows["weight"].to_numpy(dtype=float)
    calibrate = len(rows) >= CALIBRATION_MIN_RECORDS

    train_rows, validation_rows = split_by_time(rows)
    if len(validation_rows) >= MIN_MANUAL_VALIDATION:
        validation = "time_split"
        fit_index = train_rows.index.to_numpy()
        val_index = validation_rows.index.to_numpy()
        model, c, calibrated = _fit(x[fit_index], y[fit_index], weights[fit_index], calibrate)
        p = model.predict_proba(x[val_index])[:, 1]
    else:
        # Too few recent manual labels: every manual record is scored by a model that did not see it.
        validation = "cross_validation"
        fit_index = np.arange(len(rows))
        val_index = np.flatnonzero(manual)
        folds = _folds(y[val_index])
        if folds is None:
            raise TrainingError("cross-validation needs at least 2 manual labels of each class")
        p = np.zeros(len(val_index))
        for _, held_out in folds.split(val_index, y[val_index]):
            others = np.setdiff1d(fit_index, val_index[held_out])
            fold_model, _, _ = _fit(x[others], y[others], weights[others], calibrate)
            p[held_out] = fold_model.predict_proba(x[val_index[held_out]])[:, 1]
        model, c, calibrated = _fit(x, y, weights, calibrate)

    val_labels = y[val_index]
    val_records = [records[i] for i in val_index]
    threshold, quality_ok = choose_threshold(val_labels, p)
    model_metrics = evaluate_scores(val_labels, p, threshold)
    rules = rules_baseline(val_labels, [r["rule_decision"] for r in val_records])
    errors = top_errors(val_records, p, threshold)
    metrics = {
        "validation": validation,
        "C": c,
        "calibrated": calibrated,
        "threshold": threshold,
        "quality_ok": quality_ok,
        "model": model_metrics,
        "rules": rules,
        "not_worse_than_rules": not_worse_than_rules(model_metrics, rules),
        "counts": {
            "total": len(rows),
            "train": len(fit_index),
            "validation": len(val_index),
            "invalid": invalid,
            "label_sources": {k: int(v) for k, v in rows["label_source"].value_counts().items()},
            "classes": {"important": int((y == 1).sum()), "noise": int((y == 0).sum())},
        },
    }
    return TrainResult(
        model=model,
        threshold=threshold,
        quality_ok=quality_ok,
        metrics=metrics,
        errors=errors,
        n_train=len(fit_index),
        n_val=len(val_index),
        n_manual=int(manual.sum()),
        val_labels=val_labels,
        val_embeddings=x[val_index],
    )
