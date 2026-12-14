import sqlite3
from contextlib import closing
from pathlib import Path

import pytest
from conftest import make_record, write_jsonl

from notifilter_ml.data import clean, load, split_by_time
from notifilter_ml.features import build_text
from notifilter_ml.schema import DatasetRow

SAMPLE = Path(__file__).parent / "fixtures" / "sample.jsonl"


def frame(tmp_path, records):
    return load(write_jsonl(tmp_path / "data.jsonl", records)).rows


def test_sample_fixture_skips_and_counts_invalid_rows():
    loaded = load(SAMPLE)
    # Invalid lines: broken JSON, label 2, schema_version 2, missing text, unknown label_source.
    assert loaded.invalid == 5
    assert len(loaded.rows) == 7
    assert set(loaded.rows["label"]) <= {0, 1}


def test_schema_requires_the_contract_fields():
    record = make_record(1)
    DatasetRow.model_validate(record)
    for field in record:
        broken = {k: v for k, v in record.items() if k != field}
        with pytest.raises(ValueError):
            DatasetRow.model_validate(broken)


def test_missing_category_and_channel_stay_none(tmp_path):
    rows = frame(tmp_path, [make_record(1, category=None, channel=None), make_record(2)])
    first = rows.to_dict("records")[0]
    assert first["category"] is None and first["channel"] is None
    assert "[cat: none] [channel: none]" in build_text(first)


def test_sqlite_gives_the_same_frame_as_jsonl(tmp_path):
    records = [make_record(1, category=None), make_record(2, label=1)]
    db = tmp_path / "notifilter.db"
    columns = list(records[0])
    with closing(sqlite3.connect(db)) as con, con:
        con.execute(f"CREATE TABLE labels ({', '.join(columns)}, received_at INTEGER)")
        for r in records + [make_record(3, label=5)]:
            con.execute(
                f"INSERT INTO labels VALUES ({', '.join('?' * len(columns))}, 0)", [r[c] for c in columns]
            )
    from_db = load(db)
    assert from_db.invalid == 1
    assert from_db.rows.to_dict("records") == frame(tmp_path, records).to_dict("records")


def test_dedup_prefers_manual_then_rule_then_behaviour(tmp_path):
    same = {"title": "t", "text": "same"}
    rows = clean(
        frame(
            tmp_path,
            [
                make_record(1, label=1, label_source="behavior_click", weight=0.4, **same),
                make_record(2, label=0, label_source="rule", weight=0.6, **same),
                make_record(3, label=1, label_source="manual", **same),
                make_record(4, label=0, label_source="behavior_swipe", weight=0.4, **same),
                make_record(5, label=1, label_source="behavior_click", weight=0.4, title="t", text="other"),
                make_record(6, label=0, label_source="rule", weight=0.6, title="t", text="other"),
            ],
        )
    )
    assert sorted(rows["id"]) == ["rec-3", "rec-6"]


def test_dedup_newer_manual_label_wins(tmp_path):
    same = {"title": "t", "text": "same"}
    rows = clean(frame(tmp_path, [make_record(9, label=1, **same), make_record(2, label=0, **same)]))
    assert list(rows["id"]) == ["rec-9"]


def test_dedup_key_includes_the_app(tmp_path):
    same = {"title": "t", "text": "same"}
    rows = clean(frame(tmp_path, [make_record(1, **same), make_record(2, app="com.example.other", **same)]))
    assert len(rows) == 2


def test_duplicates_raise_weight_at_most_twice(tmp_path):
    rows = clean(
        frame(
            tmp_path,
            [
                make_record(1, weight=1.0, duplicates=1),
                make_record(2, weight=0.6, duplicates=2),
                make_record(3, weight=1.0, duplicates=50),
            ],
        )
    )
    assert list(rows["weight"]) == pytest.approx([1.0, 1.2, 2.0])


def test_manual_only(tmp_path):
    rows = frame(tmp_path, [make_record(1), make_record(2, label_source="rule", weight=0.6)])
    assert list(clean(rows, manual_only=True)["id"]) == ["rec-1"]


def test_split_by_time_takes_the_newest_fifth_for_validation(tmp_path):
    records = [make_record(i) for i in (5, 1, 9, 3, 7, 0, 8, 2, 6, 4)]
    records[2]["label_source"] = "rule"  # rec-9 is in the newest fifth but not manual
    train, validation = split_by_time(clean(frame(tmp_path, records)))
    assert list(train["id"]) == [f"rec-{i}" for i in range(8)]
    assert list(validation["id"]) == ["rec-8"]


def test_empty_file(tmp_path):
    loaded = load(write_jsonl(tmp_path / "empty.jsonl", []))
    assert len(loaded.rows) == 0 and loaded.invalid == 0
    assert len(clean(loaded.rows)) == 0


def test_missing_input_is_an_error(tmp_path):
    with pytest.raises(FileNotFoundError):
        load(tmp_path / "nope.db")
