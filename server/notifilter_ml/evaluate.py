"""Metrics, the rules baseline, the worst mistakes and the human-readable report (spec 4.7)."""

import numpy as np
from sklearn.metrics import average_precision_score, roc_auc_score

TOP_ERRORS = 20


def removal_metrics(y: np.ndarray, removed: np.ndarray) -> dict:
    """y: 1 = important, 0 = noise. removed: what would be taken off the screen."""
    y = np.asarray(y) == 1
    removed = np.asarray(removed, dtype=bool)
    important_kept = int(np.sum(y & ~removed))
    important_removed = int(np.sum(y & removed))
    noise_kept = int(np.sum(~y & ~removed))
    noise_removed = int(np.sum(~y & removed))
    important = important_kept + important_removed
    noise = noise_kept + noise_removed
    total_removed = important_removed + noise_removed
    return {
        "recall_important": important_kept / important if important else None,
        # The contract wants numbers here, so "nothing removed" and "no noise" count as 0.
        "precision_noise": noise_removed / total_removed if total_removed else 0.0,
        "noise_removed_share": noise_removed / noise if noise else 0.0,
        "confusion_matrix": {
            "important_kept": important_kept,
            "important_removed": important_removed,
            "noise_kept": noise_kept,
            "noise_removed": noise_removed,
        },
    }


def evaluate_scores(y: np.ndarray, p: np.ndarray, threshold: float) -> dict:
    y, p = np.asarray(y), np.asarray(p)
    metrics = removal_metrics(y, p <= threshold)
    metrics["pr_auc"] = float(average_precision_score(y, p)) if (y == 1).any() else None
    metrics["roc_auc"] = float(roc_auc_score(y, p)) if len(np.unique(y)) == 2 else None
    return metrics


def rules_baseline(y: np.ndarray, rule_decisions: list[str]) -> dict:
    """What the phone's rules did with the same notifications. A snooze is not a removal."""
    return removal_metrics(y, np.array([d.upper() == "REMOVE" for d in rule_decisions]))


def not_worse_than_rules(model: dict, rules: dict) -> bool:
    if model["recall_important"] is None or rules["recall_important"] is None:
        return False
    return (
        model["recall_important"] >= rules["recall_important"]
        and model["noise_removed_share"] > rules["noise_removed_share"]
    )


def top_errors(rows: list[dict], p: np.ndarray, threshold: float) -> list[dict]:
    """Wrong decisions at the threshold, furthest from the label first. Contains texts: report.md only."""
    errors = [
        {
            "id": row["id"],
            "label": int(row["label"]),
            "p_important": float(probability),
            "app": row["app_label"] or row["app"],
            "title": row["title"],
            "text": row["text"],
        }
        for row, probability in zip(rows, p)
        if (probability <= threshold) == (row["label"] == 1)
    ]
    errors.sort(key=lambda e: abs(e["label"] - e["p_important"]), reverse=True)
    return errors[:TOP_ERRORS]


def _number(value) -> str:
    return "n/a" if value is None else f"{value:.3f}"


def _cell(value: str, limit: int = 200) -> str:
    return " ".join(value.split())[:limit].replace("|", "\\|")


def render_report(version: str, metrics: dict, errors: list[dict]) -> str:
    model, rules, counts = metrics["model"], metrics["rules"], metrics["counts"]
    lines = [
        f"# Model {version}",
        "",
        f"- threshold: {metrics['threshold']} (quality_ok: {str(metrics['quality_ok']).lower()})",
        f"- validation: {metrics['validation']}, C: {metrics['C']}, calibrated: {str(metrics['calibrated']).lower()}",
        f"- records: {counts['total']} (train {counts['train']}, validation {counts['validation']}, "
        f"invalid rows skipped {counts['invalid']})",
        f"- label sources: {', '.join(f'{k} {v}' for k, v in counts['label_sources'].items())}",
        f"- classes: important {counts['classes']['important']}, noise {counts['classes']['noise']}",
        "",
        "## Model and rules on the same validation records",
        "",
        "| metric | Model | Rules |",
        "| :-- | --: | --: |",
    ]
    for name in ("recall_important", "precision_noise", "noise_removed_share"):
        lines.append(f"| {name} | {_number(model[name])} | {_number(rules[name])} |")
    lines += [
        f"| pr_auc | {_number(model['pr_auc'])} | |",
        f"| roc_auc | {_number(model['roc_auc'])} | |",
        "",
        f"Model not worse than rules: {'yes' if metrics['not_worse_than_rules'] else 'NO'}",
        "",
        "## Confusion matrix",
        "",
        "| actual | kept | removed |",
        "| :-- | --: | --: |",
    ]
    matrix = model["confusion_matrix"]
    lines += [
        f"| important | {matrix['important_kept']} | {matrix['important_removed']} |",
        f"| noise | {matrix['noise_kept']} | {matrix['noise_removed']} |",
        "",
        f"## Top errors ({len(errors)})",
        "",
    ]
    if errors:
        lines += ["| label | p_important | app | title | text |", "| --: | --: | :-- | :-- | :-- |"]
        lines += [
            f"| {e['label']} | {e['p_important']:.3f} | {_cell(e['app'])} | {_cell(e['title'])} | {_cell(e['text'])} |"
            for e in errors
        ]
    else:
        lines.append("None.")
    return "\n".join(lines) + "\n"
