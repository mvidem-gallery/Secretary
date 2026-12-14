import json
from datetime import datetime, timezone

import numpy as np
import pytest
from conftest import make_record, synthetic_records, write_jsonl

from notifilter_ml import cli, registry
from notifilter_ml.data import clean, load
from notifilter_ml.evaluate import evaluate_scores, render_report, rules_baseline, top_errors
from notifilter_ml.train import TrainingError, choose_threshold, train

NOW = datetime(2026, 12, 6, 3, 0, 12, tzinfo=timezone.utc)


def rows_of(tmp_path, records):
    return clean(load(write_jsonl(tmp_path / "train.jsonl", records)).rows)


@pytest.fixture(scope="module")
def result(tmp_path_factory):
    from conftest import FakeEmbedder

    return train(rows_of(tmp_path_factory.mktemp("data"), synthetic_records(100)), FakeEmbedder())


def test_model_learns_on_synthetic_data(result):
    assert result.metrics["model"]["pr_auc"] > 0.9
    assert result.metrics["model"]["roc_auc"] > 0.9


def test_few_manual_validation_rows_use_cross_validation(result):
    assert result.metrics["validation"] == "cross_validation"
    assert (result.n_train, result.n_val, result.n_manual) == (100, 100, 100)
    assert result.metrics["calibrated"] is False
    assert result.metrics["C"] in (0.1, 0.3, 1, 3, 10)


def test_threshold_and_quality(result):
    assert 0.02 <= result.threshold <= 0.30
    assert result.quality_ok == (result.metrics["model"]["recall_important"] >= 0.98)


def test_large_dataset_uses_time_split_and_calibration(tmp_path, embedder):
    result = train(rows_of(tmp_path, synthetic_records(320)), embedder)
    assert result.metrics["validation"] == "time_split"
    assert (result.n_train, result.n_val, result.n_manual) == (256, 64, 320)
    assert result.metrics["calibrated"] is True
    probabilities = result.model.predict_proba(embedder.encode(["query: sale coupon", "query: meeting doctor"]))[:, 1]
    assert probabilities[0] < probabilities[1]


def test_no_manual_labels_is_an_error(tmp_path, embedder):
    records = [dict(r, label_source="rule") for r in synthetic_records(40)]
    with pytest.raises(TrainingError):
        train(rows_of(tmp_path, records), embedder)


def test_one_class_is_an_error(tmp_path, embedder):
    with pytest.raises(TrainingError):
        train(rows_of(tmp_path, [make_record(i) for i in range(20)]), embedder)


def test_threshold_is_the_largest_that_keeps_recall():
    y = np.array([1] * 100 + [0] * 3)
    p = np.array([0.05, 0.08, 0.11] + [0.9] * 97 + [0.01, 0.2, 0.5])
    # Two important notifications of 100 may be removed, so the threshold stays just under the third one.
    threshold, ok = choose_threshold(y, p)
    assert ok and 0.1099 <= threshold < 0.11


def test_threshold_is_capped_at_030():
    assert choose_threshold(np.array([1, 0]), np.array([0.99, 0.01])) == (0.30, True)


def test_threshold_quality_fails_when_recall_is_unreachable():
    assert choose_threshold(np.array([1, 1, 0]), np.array([0.01, 0.9, 0.001])) == (0.02, False)
    assert choose_threshold(np.array([0, 0]), np.array([0.5, 0.1])) == (0.02, False)


def test_metrics_at_threshold():
    y = np.array([1, 1, 0, 0, 0])
    p = np.array([0.9, 0.1, 0.05, 0.1, 0.8])
    m = evaluate_scores(y, p, threshold=0.1)
    assert m["recall_important"] == 0.5
    assert m["precision_noise"] == pytest.approx(2 / 3)
    assert m["noise_removed_share"] == pytest.approx(2 / 3)
    assert m["confusion_matrix"] == {"important_kept": 1, "important_removed": 1, "noise_kept": 1, "noise_removed": 2}
    assert 0 <= m["pr_auc"] <= 1 and 0 <= m["roc_auc"] <= 1


def test_rules_baseline_removes_only_remove_decisions():
    m = rules_baseline(np.array([1, 1, 0, 0]), ["KEEP", "REMOVE", "REMOVE", "SNOOZE"])
    assert m["recall_important"] == 0.5
    assert m["precision_noise"] == 0.5
    assert m["noise_removed_share"] == 0.5


def test_top_errors_are_the_worst_mistakes_first():
    rows = [make_record(i, label=label) for i, label in enumerate([1, 0, 0, 1])]
    errors = top_errors(rows, np.array([0.02, 0.6, 0.9, 0.8]), threshold=0.1)
    assert [e["id"] for e in errors] == ["rec-0", "rec-2", "rec-1"]
    assert len(top_errors(rows * 20, np.tile([0.02, 0.6, 0.9, 0.8], 20), threshold=0.1)) == 20


def test_saved_artifacts(tmp_path, result, embedder):
    version = registry.save(result, tmp_path, embedder, now=NOW)
    assert version == "2026-12-06T03-00Z"
    directory = tmp_path / version
    meta = json.loads((directory / "meta.json").read_text(encoding="utf-8"))
    assert set(meta) == {
        "model_version", "embedding_model", "embedding_dim", "text_builder", "threshold", "trained_at",
        "n_train", "n_val", "n_manual", "quality_ok", "sklearn_version",
    }
    assert meta["trained_at"] == "2026-12-06T03:00:12Z"
    assert meta["text_builder"] == "v1" and meta["embedding_dim"] == embedder.dim
    assert meta["threshold"] == result.threshold
    metrics = (directory / "metrics.json").read_text(encoding="utf-8")
    assert "recall_important" in json.loads(metrics)["model"]
    assert "number" not in metrics, "notification texts belong only in report.md"
    assert (directory / "report.md").read_text(encoding="utf-8") == render_report(version, result.metrics, result.errors)
    model, loaded_meta = registry.load_model(directory)
    assert loaded_meta == meta
    probe = embedder.encode(["query: meeting"])
    assert model.predict_proba(probe) == pytest.approx(result.model.predict_proba(probe))


def test_second_model_in_the_same_minute_gets_its_own_directory(tmp_path, result, embedder):
    first = registry.save(result, tmp_path, embedder, now=NOW)
    assert registry.save(result, tmp_path, embedder, now=NOW) == f"{first}-2"


def test_report_compares_with_rules_and_lists_errors(result):
    errors = [{"id": "x", "label": 1, "p_important": 0.01, "app": "Example Shop", "title": "a|b", "text": "line\nbreak"}]
    report = render_report("v", result.metrics, errors)
    assert "recall_important" in report and "Rules" in report
    assert "a\\|b" in report and "line break" in report


def publishable(result, **changes):
    values = {"quality_ok": True, "n_manual": 250}
    values.update(changes)
    model_metrics = dict(result.metrics["model"], recall_important=values.pop("recall", 1.0))
    return result.replace(metrics=dict(result.metrics, model=model_metrics), **values)


def test_publication_criteria(tmp_path, result, embedder):
    assert registry.rejection_reasons(publishable(result), tmp_path, embedder) == []
    assert registry.rejection_reasons(publishable(result, recall=0.9), tmp_path, embedder)
    assert registry.rejection_reasons(publishable(result, n_manual=199), tmp_path, embedder)
    assert registry.rejection_reasons(publishable(result, quality_ok=False), tmp_path, embedder)


class Constant:
    def __init__(self, p):
        self.p = p

    def predict_proba(self, x):
        return np.tile([1 - self.p, self.p], (len(x), 1))


def test_new_model_must_not_be_worse_than_the_active_one(tmp_path, result, embedder):
    keeps_everything = publishable(result, model=Constant(0.99), threshold=0.3)
    version = registry.save(keeps_everything, tmp_path, embedder, now=NOW)
    registry.activate(tmp_path, version)
    assert registry.active_version(tmp_path) == version

    assert registry.rejection_reasons(publishable(result, recall=0.99), tmp_path, embedder)
    assert registry.rejection_reasons(publishable(result, recall=1.0), tmp_path, embedder) == []


def cli_args(tmp_path, n=320, *extra):
    data = write_jsonl(tmp_path / "data.jsonl", synthetic_records(n))
    return ["train", "--input", str(data), "--out", str(tmp_path / "models"), *extra]


def test_cli_train_publishes_a_good_model(tmp_path, embedder, capsys):
    assert cli.main(cli_args(tmp_path), embedder=embedder) == 0
    out = capsys.readouterr().out
    version = registry.active_version(tmp_path / "models")
    assert version and version in out
    assert "number1" not in out, "the CLI never prints notification texts"
    assert (tmp_path / "data" / "embeddings_cache.sqlite").exists()

    model_dir = tmp_path / "models" / version
    data = str(tmp_path / "data.jsonl")
    assert cli.main(["evaluate", "--model", str(model_dir), "--input", data], embedder=embedder) == 0
    out = capsys.readouterr().out
    assert "recall_important" in out and "number1" not in out


def test_cli_no_publish_keeps_a_candidate(tmp_path, embedder):
    assert cli.main(cli_args(tmp_path, 320, "--no-publish"), embedder=embedder) == 0
    assert registry.active_version(tmp_path / "models") is None
    assert len(list((tmp_path / "models").iterdir())) == 1


def test_cli_too_few_manual_labels_is_not_published(tmp_path, embedder, capsys):
    assert cli.main(cli_args(tmp_path, 100, "--manual-only"), embedder=embedder) == 0
    assert registry.active_version(tmp_path / "models") is None
    assert "200" in capsys.readouterr().out


def test_cli_inspect(tmp_path, capsys):
    data = write_jsonl(tmp_path / "data.jsonl", synthetic_records(30))
    assert cli.main(["inspect", "--input", str(data)]) == 0
    stats = json.loads(capsys.readouterr().out)
    assert stats["records"] == 30 and stats["invalid"] == 0
    assert stats["labels"] == {"important": 10, "noise": 20}
    assert stats["label_sources"] == {"manual": 30}
    assert stats["top_apps"] == {"com.example.shop": 30}


def test_cli_reports_bad_input_without_a_traceback(tmp_path, embedder, capsys):
    assert cli.main(["train", "--input", str(tmp_path / "no.jsonl"), "--out", str(tmp_path)], embedder=embedder) == 1
    assert "no.jsonl" in capsys.readouterr().err
